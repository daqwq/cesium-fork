# R72：第六轮缺陷复核与 0.3.26 修复报告

日期：2027-01-01
范围：在 R71 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/打开守卫/导出数据流；B：压缩/LMDB/文件耐久性；C：C2ME 兼容层/生命周期/目录布局），候选逐条在源码与字节码上复核后修复，覆盖已完成转换的重跑语义、空 region 壳与不可读区块的判定、zstd 原生上下文生命周期、空单元导出、LMDB 子库缺失判定、zstd 帧校验和、写入拒绝与压实 fsync、C2ME 同步收尾；全部修复在六个仓库同步应用。
版本：七个交付号统一从 `0.3.25+<mc>` 升为 **`0.3.26+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.26+26.4` 与 `0.3.26+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【高：数据安全】已完成的转换被重跑时从过期的 Anvil 快照复活游戏内已删除的记录；`auto_convert` 对已完成世界每次启动都重跑整轮转换

- **位置**：`CesiumMod.java`（`needsFreshDatabase`、新增 `isFinishedConversion` / `committedRecordsState` / `RecordState`）、`maintenance/tasks/DatabaseConvert.java`（`convertPlayers` / `convertDimension` 两阶段、`copyAllElements`、新增 `skippedRecordsToRetry`）、`maintenance/storage/IWorldStorage.java`（`ConversionContext.fillRestriction` 及 `setFillRestriction` / `clearFillRestriction` / `isFillAllowed` / `fillRestrictedKeys`，两处 `copyRecord`，`FILL_MISSING` 注释）、`mixin/convert_server/MixinMain.java`（auto_convert 日志）、`CesiumConfig.java`（`auto_convert` 注释）。
- **成因**：Anvil 源文件按设计在转换后保留。`needsFreshDatabase` 对"库存在且已有记录"的情况落到最后一行 `return hasVanillaAnvilData(...)`，于是在 `auto_convert=true` 的专用服务器上，**每个已转换世界每次启动**都被判定"仍需转换"并以 `FILL_MISSING` 模式重读整份 Anvil 快照。`FILL_MISSING` 的语义是"目标缺什么就补什么"，但 Cesium 库在游玩后会删除记录（实体/POI 记录在其区块段清空时删除、区块卸载后重写）；这些"缺失"与"从未转换"无法区分，被从旧快照重新导入——游戏里删掉的生物/物品在每次重启后回来。手动重跑（GUI「Anvil → Cesium」或 `--cesiumConvertTo cesium`）同样如此。
- **修改**：
  1. `CesiumMod.isFinishedConversion(dbBasePath, dbName)`：无 `.converting` 标记、库文件存在、且（旁已无 Anvil 数据，或 `committedRecordsState(dbFile) == PRESENT`）即为"已完成转换"；`committedRecordsState` 是原 `databaseHasNoCommittedRecord` 的三态版本（`EMPTY` / `PRESENT` / `UNREADABLE`），打开守卫仍把不可读当作"非空"。
  2. `DatabaseConvert` 两个阶段：`TO_CESIUM` 对已完成单元不再整体导入，`skippedRecordsToRetry` 读取 `.skipped` 清单——清单为空或无法读取则跳过该单元（进度归零、不建标记）；清单非空则只重试清单里的键：`IWorldStorage.setFillRestriction(keys)` 限定可写键，`copyAllElements` 的 `FILL_MISSING` 分支只枚举源侧与清单的交集，`copyRecord` 再按 (kind, key) 复核；两个 `finally` 都 `clearFillRestriction()`。清单读取失败时保持数据库原样并告警（之后的导出会用它自己的拒绝信息报告损坏清单）。
  3. `needsFreshDatabase` 改为 `openRefusal(...)` 的推导：`IN_PROGRESS` / `EMPTY_LEFTOVER` / `ANVIL_UNCONVERTED` 才需要转换，`MISMATCH` 与守卫放行的状态都不需要——auto_convert 不再对已完成世界重复转换。
  4. 文案：`DatabaseConvert` 构造日志、`MixinMain` auto_convert 日志、`CesiumConfig.auto_convert` 注释（3 处）改为描述新语义；`USAGE.md` 4.1 / 4.2 对应两句同步更新。
- **验证**：`R72LogicProbe`（35/35）：已删记录在重跑后保持删除、未删记录保留、重跑不留标记；带 `.converting` 标记的中断转换仍完整补齐缺失记录；清单世界只重试清单里的记录并把它从清单移除，未列入清单的已删记录保持删除；空玩家库 + 已转换世界被守卫接受且 `worldNeedsConversion=false`，而未转换维度仍判定需要转换。Knot+Mixin `R72RegionGuardProbe`（真实 Mixin 类加载器，17/17）第 3 节复现同一场景。四套服务端 E2E（含 s2 auto_convert、s3 CLI 转换）32/32。

### 1.2 【中：可用性】维度目录里只剩空 `.mca` 壳时，空库被判 `EMPTY_LEFTOVER`，世界永久无法打开

- **位置**：`CesiumMod.java`（`openRefusal` 的 `EMPTY_LEFTOVER` 分支、新增 `hasVanillaChunkRecords` / `regionFileHoldsChunks`）。
- **成因**：原版在清空区块后会留下空的 region 文件，删区块工具也会留下全零文件；`hasVanillaAnvilData` 只看 `region/poi/entities` 下是否存在 `.mca` 文件，于是"空壳 + 空库"落入 `EMPTY_LEFTOVER`。再转换一次仍复制不到任何记录（空库、无跳过记录、无清单），R71 的清单豁免帮不上忙；删掉空库又落入 `ANVIL_UNCONVERTED`——用户只能手动移走这些空壳才能进世界。
- **修改**：`openRefusal` 在空库分支中，对 `"chunks"` 调用 `hasVanillaChunkRecords`：读取三个目录下每个 `.mca` 的前 4096 字节位置表，任一非零字节即视为有已分配区块；0 字节文件或全零位置表视为空壳，此时"空壳 + 空库"视为已完成的空转换，记录一条 info 后放行。头部读不出来按"有数据"处理（保持 `EMPTY_LEFTOVER` 拒绝，保守）。
- **验证**：`R72RegionGuardProbe` 第 2 节：空壳 + 空库被守卫接受、`worldNeedsConversion=false`；对照：位置表有已分配区块 + 空库仍被拒绝为 `EMPTY_LEFTOVER` 且仍需转换。

### 1.3 【中：数据安全】已分配但读不出的区块被当作"不存在"：不计数、不进清单，之后导出还会删掉唯一原始数据

- **位置**：`mixin/core/storage/RegionFileStorageMixin.java`（`cesium$getBytes`，两种签名共用锚点）。
- **成因**：原版 `RegionFileStorage.getChunkDataInputStream` 对"这里没有区块"和"区块已分配但读不出"（扇区截断、流缺失、未知压缩类型、外部区块文件缺失）都返回 `null`。Cesium 把 `null` 当作"无记录"：转换既不计入跳过数、也不写入 `.skipped` 清单，这份唯一的原始数据在后续 Cesium → Anvil 导出（MIRROR）中被当作不存在的记录清掉。
- **修改**：`dos == null` 时先看 `regionFile.hasChunk(chunkPos)`：已分配则抛出带坐标与原因的 `IOException`，使它走与其他不可读记录相同的路径——计入 skipped、写入清单、受 MIRROR 保护；未分配才返回 `null`。
- **验证**：`R72RegionGuardProbe` 第 1 节（真实 Mixin）：位置表已分配但扇区缺失的区块读取抛出含 "allocated" 的异常；转换以 1 条跳过记录正常结束，清单含 `chunk\t0,0`。（无头探针无法覆盖该路径：`rawagent` 代理会用旧实现替换 `cesium$getBytes`，因此这一项只在 Knot 上验证。）

### 1.4 【中：性能/原生内存，C2ME】zstd 原生上下文按线程 `ThreadLocal` 持有，C2ME 虚拟线程路径每条记录新建上下文

- **位置**：`common/zstd/ZSTDCompressor.java`、`common/zstd/ZSTDContext.java`（整体重写）。
- **成因**：`ZSTDCompressor` 用 `ThreadLocal<ZSTDContext>` 持有原生压缩/解压上下文。对长期存活的服务器/IO 线程没问题，但 C2ME 兼容路径每条记录的读写都在一个新的虚拟线程上执行：每条记录各自创建原生上下文（每次读 3 个解压上下文、每次写 4 个），只能等 GC 回收——原生内存随加载的记录数增长，而不是随工作线程数。
- **修改**：`ZSTDCompressor` 改为进程级空闲池：`ConcurrentLinkedDeque<ZSTDContext>`，`acquireContext()` / `releaseContext()`，上限 `MAX_IDLE_CONTEXTS = max(4, 2×核数)`，超出上限的上下文立即 `close()`；`compress` / `decompress` 用 try/finally 归还；`createdContexts()` 诊断计数。`ZSTDContext` 重写：压缩上下文与按字典 id 的解压上下文惰性创建（读不创建压缩上下文、无字典帧不创建字典上下文），创建后先登记到 `State`（清理器可达）再配置（`setLevel` / `loadDict` / `setChecksum` 失败也不泄漏），方法 `synchronized` 以串行化惰性创建与 `close()`，`close()` 通过 `cleanable.clean()` 幂等。
- **验证**：`R72LogicProbe`：16 个虚拟线程 + 4 个平台线程共 8000+ 次短生命周期线程往返全部正确，期间只创建了 20 个原生上下文（上限 `max(4, 2×16)+2`）。26.1 同装 C2ME 的服务端 E2E 32/32、C2ME raw 路径通过。

### 1.5 【低-中】Cesium → Anvil 导出：已注册但从未生成数据的维度/玩家目录使整个导出失败

- **位置**：`CesiumMod.java`（新增 `hasNothingToExport`）、`DatabaseConvert.java`（`guardAgainstEmptyCesiumSource` 的源/目标计数、两个拷贝阶段）。
- **成因**：`WorldInfo` 会把已注册但尚未生成的维度（新数据包/模组维度首次启动前）或目录已被移除的维度列入转换单元。导出时 `cStorage(path, true)` 对它抛出 "There is no Cesium database at ..."，整个任务失败，尽管两侧都没有任何数据。
- **修改**：`hasNothingToExport(dbBasePath, dbName)`：两种压缩格式的库文件、`.converting` 标记、`.skipped` 清单都不存在，且旁无原版数据。守卫的源/目标计数与两个拷贝阶段都跳过这类单元（进度归零）；**有原版数据而无库的单元不算"无可导出"**，仍按原样拒绝（导出会删掉那些数据）。
- **验证**：`R72LogicProbe`：注册了一个从未生成的维度的导出成功、区块可从 Anvil 侧读回、未生成的维度目录没有被创建；`R72RegionGuardProbe` 第 4 节在真实 Mixin 下复现。

### 1.6 【低】`KVDatabase`：只有 `KeyNotFoundException` 才是"子库缺失"；LMDB 读失败不再逃逸为原始异常

- **位置**：`common/lmdb/KVDatabase.java`（`openDbi` 的 catch、`getValueRaw`、新增 `tryStageChangeRaw` / `specName()`）。
- **成因**：`env.openDbi(name)` 的 catch 捕获全部 `LmdbException` 并统一报告为"缺少必需的子库"，而文件损坏、版本不符、子库数量超限等失败会给出误导性的"从备份恢复或重新转换"提示；`getValueRaw` 中 LMDB 层的读失败（损坏页）以原始 `LmdbException` 逃逸，IO 工作线程按硬失败处理，而不是其他损坏记录所走的"不可读、跳过"路径。
- **修改**：仅 `Dbi.KeyNotFoundException` 转成原有的"子库缺失"拒绝，其他 `LmdbException` 原样抛出（带库自己的描述）；`getValueRaw` 在读事务范围内捕获 `LmdbException`，记录 error 并抛出 `CorruptDataException`（没有原始字节可隔离，按损坏记录报告）；新增 `tryStageChangeRaw`（`stageChangeRaw` 的返回布尔版本）与 `specName()` 供存储包装层报告写入拒绝。
- **验证**：编译/静态审计与全部 ZSTD/NBT/转换探针、四套服务端 E2E、C2ME raw 回归通过。

### 1.7 【低：完整性】zstd 帧带内容校验和（格式向后兼容）

- **位置**：`common/zstd/ZSTDContext.java`（`compress()` 中 `ctx.setChecksum(true)`）。
- **成因**：LMDB 页本身没有校验和，压缩块里的一个比特翻转可以解码成另一份"合法"NBT 而没有任何征兆。
- **修改**：压缩上下文开启内容校验和，新写入的帧末尾带 4 字节 XXH64 校验值；校验和标志是帧头的一部分，R72 之前写入的无校验帧仍按原样解压。
- **验证**：`R72LogicProbe`：新帧描述符 `0x67`（含校验和位）、空/大负载往返正确；对照：旧格式（无校验和）帧仍可解压；对新帧的 64 处单字节损坏全部被检出（`detected=64 silent=0`）。

### 1.8 【低】`CesiumWorldStorage.set` 写入被暂存器拒绝时静默；`DatabaseCompact` 的 `.copy` 在原子替换前未 fsync

- **位置**：`maintenance/storage/impl/CesiumWorldStorage.java`（`CesiumBytesData.set` / `CesiumData.set`）、`maintenance/tasks/DatabaseCompact.java`（`compactUnit`）。
- **成因**：`stageChangeRaw` / `stageChange` 在目标已封闭或环境已关闭时返回 `false` 只留一行日志，转换却把该记录计为已复制；`mdb_env_copy2` 写出的副本不经过 fsync，随后的 `atomicReplace` 可能先于副本数据落盘——紧接压实后的断电会用零填充/不完整的副本替换掉好库。
- **修改**：两个 `set` 改用 `tryStageChangeRaw` / `tryStageChange`，被拒绝时抛出带键与子库名的 `IllegalStateException`；`DatabaseCompact` 在 `copyTo` 之后、`close()` 之前对 `.copy` 打开 `FileChannel` 并 `force(true)`。
- **验证**：`R72LogicProbe`："向已关闭的转换目标暂存写入抛出异常"；压实路径由 R71LogicProbe 与七版无头探针回归。

### 1.9 【低，C2ME】`cesium$synchronize` 在数据库已关闭时返回失败 future，中断 `stopServer` 清理

- **位置**：`mixin/compat/c2me/MixinC2MEStorageVanillaInterface.java`（`cesium$synchronize`）。
- **成因**：`createLevels` 失败后的关服路径会保存每一个已构造的层级，而 R71 的 `ServerLevelLifecycle` 刚刚关闭了这些数据库；原版路径（`MixinIOWorker.cesium$flush`）无事可做正常返回，C2ME 路径却返回失败的 future，异常从 `stopServer` 抛出并跳过其余清理（层级关闭、会话锁释放）。
- **修改**：`cesium$closedFlag` 仍返回失败 future（工作器确实已关闭）；数据库为 `null` 或已关闭则返回 `CompletableFuture.completedFuture(null)`；flush 阶段只在数据库仍打开时 `flushChanges()`（关闭期间排空的已接受写入已无可刷新内容，失败写入仍由后面的 `writes` 阶段浮出）。
- **验证**：C2ME 描述符矩阵 7 构建 `methods=13 missing=[]`；26.1 同装 C2ME 服务端 E2E 32/32；C2ME raw 路径通过。

### 1.10 审查后否定/未改的候选

- **"旧版目录布局转换后遗留孤儿库"**（候选 C-1）：原版 `DimensionStorageFileFix` / `PlayerStorageFileFix` 的 schema 键为 4772，而所有受支持版本的世界版本都更高（26.1 = 4786、26.2 = 4903、26.4.1 = 5141），世界在 Cesium 接手前早已是 `dimensions/minecraft/...` + `players/{data,stats,advancements}` 布局，不存在这条迁移路径——**不成立，未改**。
- **`CompoundTagSerializer.scan` 的 HALT 访问器分支**（候选 B-3）：当前调用点不会产生 HALT，属于不可达防御代码——**不改**。

## 2. 验证结果（0.3.26）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4 **142 项 0 失败**（对真实 26.4 官方服务端字节码核对全部服务端侧目标，客户端专有目标由 26.4.1 merged jar 补齐——`cesium-26.4` 线即编译于该 jar）、26.4.1 **142 项 0 失败**（`e2e/r72/logs/audit-*.log`，`R72_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r72/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r72/logs/probes-*.out`）。
- **逻辑探针**：`R69LogicProbe` 回归 **26/26**、`R70LogicProbe` **11/11**、`R71LogicProbe` **9/9**（夹具补了一个已分配的位置表项以匹配 R72 的"有原版数据"定义）、`R72LogicProbe` **35/35** `R72_LOGIC_PROBE_ALL_OK`（`e2e/r72/logs/probe-R*LogicProbe-dist.log`，`R72_LOGIC_PROBES_ALL_OK`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、`R72RegionGuardProbe` **17/17**（`e2e/r72/logs/probe-R69UpgradeLifecycle-knot.log`、`probe-R67AnvilUpgrade-knot.log`、`probe-R72RegionGuard-knot.log`，`R72_KNOT_PROBES_ALL_OK`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **10/10** `R72_RECREATE_ALL_OK`（`e2e/r72/logs/recreate-order.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r72/logs/server-*.log`，`R72_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r72/logs/c2me-raw.out`）。
- **行尾**：`e2e/r72/check_eol_vs_r71.py` 对比 R71 sources.jar：426 个 Java 文件行尾风格全部保持不变（`R72_EOL_PRESERVED_OK`）。
- **交付**：`update_delivery_0326.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.26+26.4.1` | `cesium-26.4` / `mc/26.4` | `b457d2c`（0.3.26+26.4）→ `f7c15b1`（0.3.26+26.4.1） |
| 26.4 | `0.3.26+26.4` | `cesium-26.4` / `mc/26.4` | `b457d2c` |
| 26.3 | `0.3.26+26.3` | `cesium-26.3` / `mc/26.3` | `d4c603a` |
| 26.2 | `0.3.26+26.2` | `cesium-26.2` / `mc/26.2` | `be399c5` |
| 26.1.2 | `0.3.26+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `2e636e1` |
| 26.1.1 | `0.3.26+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `4e5f831` |
| 26.1 | `0.3.26+26.1` | `cesium-26.1` / `mc/26.1` | `694a796` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.26+26.4.1` | 12,500,878 B / `fbfece50708396b620e9398b0812630bd46100fb6a38bb40a22d43dfe97e754f` | 275,654 B / `9b5f73b61e5b168c33c109fce7406136a5ed40d704dda1223b10140bc3358ddc` | `d7405d6292a57508a753f3938e758811a7a65cfb796e8a2d236b8b3fb4e8c90f` | `a0b9ec2c8ef6bd4c5fa3e079cf9ff12a690b07fb24a513d9f8cf93a9263482fe` |
| 26.4 | `0.3.26+26.4` | 12,500,877 B / `1be4c527f2e388025eab6a14b56c41706671e66edb6ce1902288e80f98a41496` | 275,654 B / `9b5f73b61e5b168c33c109fce7406136a5ed40d704dda1223b10140bc3358ddc` | `115975e4fe3862e434ca5d429001ab04c546520db235c1fd55df358645b551f8` | `6e31e29f6d26c1f46498db1ee1f391a2d6e14a58cbf9f7165d9c405068057024` |
| 26.3 | `0.3.26+26.3` | 12,500,835 B / `f465b1da7349252feff5afb24cc5962b657ac3c6abd5f3430fcee61b6a9f4002` | 275,375 B / `e3862652abd5827ae35d7a479128eab5cc40f5983724fe717a83a195f5f8c784` | `65550fdfd976c783e8a0e8bfe95d5263132c8446f86f0a85800718429eed50e1` | `8ad9fc46cd7463a88f89a1c7a24492096c454221b12cf921fcd839ce5211c0cf` |
| 26.2 | `0.3.26+26.2` | 12,500,792 B / `fe73daf13a4ee8f1ff689b254ddfe9771bdefbf04f711a065b74d95f1cd9df42` | 274,725 B / `e9a436807499d1709c5916389226da5e63d96f54ad2b515e39ff5849f3e78473` | `fb3cfcad754e12f31d1e989f5ed087c0113ee6d5495908b56db7969d6ab73e95` | `fe490276b300503de77e99949c8c28823478d1587c421b2de900f474dfeabf9a` |
| 26.1.2 | `0.3.26+26.1.2` | 12,500,862 B / `1355e6d72446c43b445b4245809a5ccdb92cd0d3c563dba5a8867b7d9ff20555` | 275,547 B / `2c5f6d7b200bbcddbf9a5b04cbdbf632864e1a890a6dd7846a8737da6b4f7a0b` | `96d7380769bd14fee7627b96d30bb26d7600fc37c14e3435bcef4d5fdc32730d` | `7bc43c396363f431d03b94f54d93af4279b549aad9d268c4a0b330f4a84a0bb2` |
| 26.1.1 | `0.3.26+26.1.1` | 12,500,860 B / `ae2f674cd3ed6df59d47215d2ca41424b8de74204824e70392c593ecc19e5b3f` | 275,547 B / `2c5f6d7b200bbcddbf9a5b04cbdbf632864e1a890a6dd7846a8737da6b4f7a0b` | `32680732782e292efc72e5ee8f4aae75d343eec83f20323741cdd470d0a851b5` | `ab47d11b7e7614f71a5089431a239d132685ac66084fea4972b2bedaa3a5af11` |
| 26.1 | `0.3.26+26.1` | 12,500,858 B / `4e6e5abebe0f68ee80fedc616c7c4e6ef8d9d2c46a5a68ef1297108a9f34331c` | 275,547 B / `2c5f6d7b200bbcddbf9a5b04cbdbf632864e1a890a6dd7846a8737da6b4f7a0b` | `c92c53b16a0992a605bf47cfcc9aeebf024ba4036faf0279610e740d099892da` | `9616fa0ef5bfd949534267ac9979e0d4f892259d5624d99ebe341f75c36bc8f0` |

- 根文档：`USAGE.md` 36,284 B `0dcce4c4713ddc870cc18a5eab77bbdf175011ffc28ba6dbf8deaa1bf6d88496`（新增 R72 说明，4.1/4.2 的重跑语义两句同步更新）；`README.md` 21,940 B `a314d9321c5f5a82aac8cbff7674a30b16e7c68f3758161560a6bb30c5dd9169`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `6ba6eb7eada11425b9da91f23f7f534a83773c5ffbba6beb0f716214806010c7`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.26 七版（`e2e/r72/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.25` 的 63 个 Release / 252 个附件全部保留，合计 **70 个 Release / 280 个附件**。`e2e/r72/verify_github.py` 复核 70/280、0.3.26 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R72-AUDIT-FIX.md`（及 R67–R71）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r72/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.26+<mc>`（8 文件），原 `0.3.25` 归档为 `<mc>/0.3.25/`；每 MC 顶层 + `0.3.17/`–`0.3.25/` 九个归档 = 10 套，合计 **70 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r72/verify_f_final.py` 逐字节核对根 USAGE + 70×8 共 **561 项 0 不一致**（`0.3.23`/`0.3.24`/`0.3.25` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r72/check_f_sha256sum.py` 70/70 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r72/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r72/logs/f-backup-sync.log`）。
- **本轮同步情况**：`tools/sync_f_backup.py` 本轮改为新目录只 `mkdir` 一次并等待目录列出后再写入，带 `(N)` 冲突副本检测/修复与严格文件集校验；本次 7 个 `0.3.25` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
