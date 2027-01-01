# R71：第五轮缺陷复核与 0.3.25 修复报告

日期：2026-12-31
范围：对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致，26.3/26.4 仅保留版本接口差异）继续复核 R70 后的实现，覆盖全跳过转换的空库打开守卫、`--recreateRegionFiles` 与转换顺序、ServerLevel 构造异常清理、守卫属性检查 fail-closed、压缩任务/Anvil 导出耐久性、ZSTD 无内容大小帧解码上限；全部修复在六个仓库同步应用。
版本：七个交付号统一从 `0.3.24+<mc>` 升为 **`0.3.25+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.25+26.4` 与 `0.3.25+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【高：数据安全/可用性】全部记录被跳过的维度转换成功后，空 `chunks.db` 被打开守卫永久判为 `EMPTY_LEFTOVER`

- **位置**：`CesiumMod.java`（`openRefusal` 的 `EMPTY_LEFTOVER` 分支、新增 `hasCompletedSkippedManifest`）。
- **成因**：`TO_CESIUM` 遇到不可读源记录时按约定跳过并在 `<db>.skipped` 写入清单，跳过不算失败。若某维度（如 Nether 的 `r.0.0.mca` 损坏/截断/未按扇区对齐）**全部** chunk/entity/poi 记录都被跳过，目标 `chunks.db` 已创建但 0 条数据；转换正常结束：`persistSkippedManifest` 写出非空清单，`finishConversion` 删除 `.converting`。之后任何打开/预检看到：无 marker、`dbFile` 存在、`hasVanillaAnvilData` 为真（Anvil 源文件按设计保留）、`databaseHasNoCommittedRecord` 为真；原豁免只写了 `"players"` 分支，维度直接返回 `EMPTY_LEFTOVER`。再转换仍全部跳过且仍为空；删空库又落入 `ANVIL_UNCONVERTED`，用户只能手动移走仍可恢复的 Anvil 数据才能进入世界。
- **修改**：`openRefusal` 在空库检查中先调用 `hasCompletedSkippedManifest(dbFile)`：先用 `readAttributes` 确认 `<db>.skipped` 是普通非空文件，再读取并确认至少存在一行非空且非 `#` 注释的记录；满足且无 `.converting`（前面已检查）时返回 `null` 允许打开。属性/读取失败仍保守返回 `EMPTY_LEFTOVER` 拒绝。
- **验证**：`R71LogicProbe`：空库无清单仍拒绝、仅空白清单仍拒绝、有效 `chunk\t0,0` 清单豁免通过；R47/R48 探针与服务端转换场景回归。

### 1.2 【中】`--recreateRegionFiles` 在默认 `auto_convert=true` 下先转换原版世界为 Cesium，再以“未做任何改动”拒绝

- **位置**：`mixin/convert_server/MixinMain.java`（`doConvert`、新增 `cesium$willConvertToCesium` / `cesium$recreateRegionFilesRequested` / `cesium$refuseRecreateRegionFilesIfCesium`、`cesium$runAutoConvert`）。
- **成因**：`--recreateRegionFiles` 拒绝逻辑与 `doConvert` 原是两个独立 `@Inject`，挂在同一 `compositeAccess` 注入点，执行顺序由 Mixin 决定；且拒绝判断基于转换前磁盘状态（`CesiumMod.isCesiumWorld`）。对纯 Anvil 世界：拒绝注入在转换前看到 false 直接返回，随后 `doConvert` 因默认 `auto_convert=true`（或显式 `--cesiumConvertTo cesium`）把世界完整转为 Cesium，之后 `Main.forceUpgrade` 走到 `MixinWorldUpgrader` 才拒绝，`cesium$forceUpgrade` exit(1) 并打印 “Nothing was changed”——命令产生了完整转换副作用后才失败；反过来顺序也会先转换再拒绝。
- **修改**：删除同注入点的独立 `@Inject cesium$refuseRecreateRegionFiles`，把拒绝合并进 `doConvert` 固定顺序：先判断 `recreateRegionFiles` 是否请求且 `cesium$willConvertToCesium(...)`（显式 `cesium`，或 `auto_convert` 开启且 `worldNeedsConversion` 为真），若将发生 Cesium 转换则在任何世界修改前直接记录错误并 `throw cesium$exitAfterRefusal(...)`；执行完转换（或无需转换）后再调用 `cesium$refuseRecreateRegionFilesIfCesium` 拒绝仍是 Cesium 的世界（如已 Cesium 且无转换）。同时给 `cesium$runAutoConvert` 的 `worldNeedsConversion` 检查加 `try/catch`：检查抛错时输出 error 并 exit(1)，不再落入 `Main.main` catch-all 以 exit 0 结束。
- **验证**：新增 `e2e/r71/run_recreate_order_test.py`（26.1 + 0.3.25，纯 Anvil 夹具，`auto_convert=true` 与显式 `--cesiumConvertTo cesium` 两种参数）**10/10** `R71_RECREATE_ALL_OK`：均以非零退出并输出清晰 recreeate 拒绝、无崩溃报告、无 `chunks.db`/`.converting` 生成、无转换开始日志；既有服务端 E2E s8（已 Cesium 世界拒绝）通过。

### 1.3 【中高】ServerLevel 构造器后续抛异常时已打开的世界 LMDB 实例泄漏（映射与维护守卫长期占用）

- **位置**：`common/ServerLevelLifecycle.java`（新增）、`mixin/core/chunks/MixinServerLevel.java`（`initCesiumChunkStorage` 注册）、`mixin/core/MixinMinecraftServer.java`（新增 `cesium$wrapCreateLevels`、`cesium$rethrow`）。
- **成因**：`MixinServerLevel` 在 `ServerLevel.<init>` 早段（`getFixerUpper()` 之后）调用 `CesiumMod.openWorldDB`，之后构造器还会创建 EntityStorage/ChunkMap/PoiManager、`ensureStructuresGenerated()`、SavedDataStorage、EnderDragonFight 等。任一步抛异常时构造失败，`ServerLevel.close()` 不会被调用，半构造对象不在 `levels` 表中；`OPEN_DATABASES` 中的环境永不关闭、文件保持映射，`isAnyDatabaseOpenUnder` 恒为真（维护任务永久拒绝该世界，Windows 上数据库文件锁住直到进程退出）。这是 R67 §4 记录的残留边界。
- **修改**：新增 `ServerLevelLifecycle`（ThreadLocal 追踪列表）；`MixinServerLevel` 打开数据库后调用 `register(opened)`；`MixinMinecraftServer` 增加 `@WrapMethod(method="createLevels")`：调用前 `begin()`，正常返回 `finishSuccess()` 清除追踪（层级自己持有数据库），异常返回调用 `closeOnFailure()` 按逆序关闭本轮所有已打开数据库并把清理异常作为 suppressed 附加到原异常后重抛（保留原异常类型）。`closeOnFailure` 不抛出并记录 `closeFlushFailed`/未 `teardownComplete` 警告。
- **验证**：`R71LogicProbe`：两个已注册环境在失败清理后均 `teardownComplete()` 且可重新打开；正常 `finishSuccess` 保持数据库打开；静态审计校验 `createLevels` 包装与注册注入；四个服务端 E2E 正常启动/停止通过。

### 1.4 【中：守卫 fail-open】多处 `Files.exists` / `Files.isRegularFile` 把属性读取失败当作“不存在”，可能绕过打开/转换守卫

- **位置**：`FileHelper.java`（新增 `existsStrict`）、`CesiumMod.java`（`openRefusal`、`needsFreshDatabase`、`openDBLocked` 的 CONVERSION_SOURCE/CONVERSION_TARGET、`markConversionStarted`、`hasFileWithExtension`、`worldHasCesiumData`）、`maintenance/tasks/DatabaseConvert.java`（marker 快照/空源护栏/孤儿清理）、`mixin/core/upgrader/MixinWorldUpgrader.java`（`cesium$hasCesiumDatabase`）。
- **成因**：`Files.exists` 在 `AccessDeniedException`/共享冲突等属性读取失败时也返回 false，`Files.isDirectory` 同样静默 false；这些路径因此把存在但暂时无法 stat 的 `.converting` 标记或异格式数据库当作不存在：
  - 空源护栏（`guardAgainstEmptyCesiumSource`）看不到 `.converting`，会继续执行 TO_ANVIL MIRROR，删除 Anvil 侧尚未导入的记录；`openRefusal` 看不到标记会把部分转换的非空库直接放行；CONVERSION_TARGET 看不到异格式库会新建第二个格式库，静默断开旧 Cesium 数据。
  - `hasFileWithExtension` 把不可读的 `region/poi/entities` 或 `data/stats/advancements` 目录当成“无原版数据”，`openRefusal` 允许创建全新空数据库，真实 Anvil 数据从此被忽略；`worldHasCesiumData` 的 `Files::isRegularFile` 会在属性失败时滤掉健康 `chunks.db`，使空玩家库豁免失效（误拒健康世界）。
- **修改**：
  1. `FileHelper.existsStrict`：`readAttributes` 成功=true；仅 `NoSuchFileException`=false；其它 `IOException` 抛 `UncheckedIOException`（fail-closed）。用于 `openRefusal`/`needsFreshDatabase`/`markConversionStarted` 的 marker、dbFile、otherFile 检查，`openDBLocked` 的源/目标异格式库检查，`DatabaseConvert` 的 marker 快照、空源护栏和孤儿清理判定，`MixinWorldUpgrader.cesium$hasCesiumDatabase`。
  2. `hasFileWithExtension` 改用 `readAttributes`：仅 `NoSuchFileException` 或非目录返回 false；属性读取失败或目录列举失败时记录 warn 并返回 **true**（假定可能存在原版数据），从而走 ANVIL_UNCONVERTED 拒绝/自动转换而非悄悄创建空库。
  3. `worldHasCesiumData` 用严格属性判断 `dimensions` 目录、`FileHelper.isRegularFileStrict` 过滤文件、`existsStrict` 判断 `.converting`；目录缺失才返回 false，检查失败（IO/属性/迭代异常）记录 warn 并返回 **true**（假定已转换，避免健康世界误拒及旧 `.dat_old` 复活）。
- **验证**：`R71LogicProbe` 验证 `existsStrict` 缺失/文件/目录行为、严格过滤与玩家/转换守卫；R47/R48、R69LogicProbe 回归；服务端四套件场景通过。

### 1.5 【中】`DatabaseCompact` 用 `Files.isRegularFile` 探测源库，属性读取失败/非普通文件被当作“无数据库”静默成功

- **位置**：`maintenance/tasks/DatabaseCompact.java`（`compactUnit`）。
- **成因**：`Files.isRegularFile(source)` 在 `AccessDeniedException`、共享冲突或属性读取失败时静默 false；若异格式库同样探测为 false，原代码仅 `LOGGER.warn("Skipping compaction ... no Cesium database present")` 并正常返回，随后 `currentElement` 递增，任务以成功结束（进度满、无失败），实际既未压缩也未提示文件不可访问；`source` 为目录/特殊文件时也走同一伪成功。
- **修改**：`source` 和异格式库均改用 `Files.readAttributes`：仅 `NoSuchFileException` 表示缺失（缺源且无异格式库才跳过并警告）；属性读取失败抛带路径的 `IllegalStateException`；源或异格式路径存在但非普通文件也抛出明确错误使任务失败。
- **验证**：`R71LogicProbe`：`players.db` 为目录的紧凑任务结果为 `failed=true`，失败信息含 “exists but is not a regular file”（旧实现会静默成功）；现有服务端/探针回归通过。

### 1.6 【低中：断电耐久性】Anvil 玩家导出 `writeAtomically` 未对临时文件 fsync 即原子替换

- **位置**：`maintenance/storage/impl/AnvilWorldStorage.java`（`writeAtomically`，供 `NbtData.set` / `JsonData.set` 共用）。
- **成因**：`Cesium -> Anvil` 导出通过临时文件 + `ATOMIC_MOVE` 写 `<uuid>.dat`、`.json`（`MCHelper.writeCompressedNbt` / `Files.writeString`），但临时文件没有 `force(true)`，移动后也没有父目录 force。R69/R70 已给配置、转换标记、跳过清单补了 fsync，玩家文件仍缺；掉电/崩溃落在重命名可见但数据尚未落盘窗口时，导出的 Anvil 玩家文件可能为 0 字节/截断，而它可能是用户移除 Cesium 后的唯一副本。
- **修改**：`writer.accept(temp)` 后用 `FileChannel.open(temp, WRITE).force(true)` 强制临时文件落盘，再执行原原子移动（不支持原子移动时保持 fallback），移动后对父目录 best-effort `FileChannel.open(parent, READ).force(true)`（Windows 目录通道异常安全忽略）；失败路径继续删除临时文件。
- **验证**：R47/R48 玩家导出探针与服务端 s5 CLI 导出通过（写入路径实际执行）；代码审查确认 three player writers 共用此入口。

### 1.7 【低】`NbtData.get` / `JsonData.get` 对非普通路径返回 `null`，被当作“无记录”而非读取失败

- **位置**：`maintenance/storage/impl/AnvilWorldStorage.java`（`NbtData.get`、`JsonData.get`）。
- **成因**：`readAttributes` 发现 `data/<uuid>.dat` 等路径存在但不是普通文件（如异常目录/特殊文件）时原代码返回 `null`，与“文件缺失”无法区分；`getRecordForCopy` 不会记录为跳过/受保护记录，后续 MIRROR 可能把它当缺失处理并尝试删除目标侧映射。
- **修改**：存在但 `!attributes.isRegularFile()` 时抛 `IOException`（经外层包装为 `RuntimeException`，由 `getRecordForCopy` 按读取失败记录跳过并写入清单；MIRROR 方向则中止而不删除）；缺失仍只由 `NoSuchFileException` 判定。
- **验证**：`R71LogicProbe` 验证目录 `<uuid>.dat` 时 `PlayerStorage.player().get(uuid)` 抛 `RuntimeException` 而非返回 null；R47/R48 回归。

### 1.8 【低中】ZSTD 无内容大小帧解码在恰好 256 MiB 上限时分配 MAX+1 并二次整包复制

- **位置**：`common/zstd/ZSTDCompressor.java`（`decompressWithoutFrameSize`）。
- **成因**：原循环在 `written == output.length == MAX_CONTENT_SIZE` 时 `(long) output.length > MAX_CONTENT_SIZE` 为 false，于是 `Arrays.copyOf(output, min(length*2, MAX_CONTENT_SIZE+1))` 把 256 MiB 缓冲扩到 256 MiB+1（复制一次），EOF 后 `Arrays.copyOf(output, written)` 再复制一次，峰值约 512–768 MiB；一个小型 RLE 无声明大小帧即可触发，随后 KVDatabase 才捕获 OOM 做 quarantine。
- **修改**：缓冲长度等于 `MAX_CONTENT_SIZE` 时不再扩容，改为读 1 字节探测 EOF：读到额外字节即抛“超出 256 MiB 上限”，EOF 则直接返回当前数组；普通扩容封顶到 `MAX_CONTENT_SIZE`（不 +1），结束时若 `written == output.length` 直接返回避免二次复制。
- **验证**：编译/静态审计与全套 ZSTD/NBT/转换探针、服务端/C2ME raw 回归通过（该路径为无内容大小帧的罕见上限边界，普通探针覆盖常规解码）。

## 2. 验证结果（0.3.25）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4/26.4.1 各 **142 项 0 失败**（`e2e/r71/logs/audit-*.log`；因 `MixinMain` 移除同点独立 `@Inject`，检查项分别较 R70 的 142/143 少 1）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r71/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4.1/26.4 各 7 个、共 198 断言 0 失败（`e2e/r71/logs/probes-*.log`）。
- **逻辑探针**：`R69LogicProbe` 回归 **26/26**；`R71LogicProbe` **9/9** `R71_LOGIC_PROBE_ALL_OK`（`e2e/r71/logs/probe-R69LogicProbe-dist.log`、`probe-R71LogicProbe-dist.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**（`e2e/r71/logs/probe-R69UpgradeLifecycle-knot.log`、`probe-R67AnvilUpgrade-knot.log`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **10/10** `R71_RECREATE_ALL_OK`（`e2e/r71/logs/recreate-order.log`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r71/logs/server-*.log`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r71/logs/c2me-raw.log`）。
- **交付**：`update_delivery_0325.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.25+26.4.1` | `cesium-26.4` / `mc/26.4` | `5dd5bfb`（0.3.25+26.4）→ `07a6883`（0.3.25+26.4.1） |
| 26.4 | `0.3.25+26.4` | `cesium-26.4` / `mc/26.4` | `5dd5bfb` |
| 26.3 | `0.3.25+26.3` | `cesium-26.3` / `mc/26.3` | `6184a47` |
| 26.2 | `0.3.25+26.2` | `cesium-26.2` / `mc/26.2` | `e1700e9` |
| 26.1.2 | `0.3.25+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `6789dd7` |
| 26.1.1 | `0.3.25+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `ac0f087` |
| 26.1 | `0.3.25+26.1` | `cesium-26.1` / `mc/26.1` | `edf149c` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.25+26.4.1` | 12,494,979 B / `8ab0ddb34fe9c4e5decd709fc50247b2caa58303dae8ccc98500ca393a470c0e` | 269,503 B / `9027788205507e8d8ec135b93833eb57a327a35d45a4ac207fe4ee19d93b28ee` | `b3edde81da0da49ccf502e7e05de08d11dfa36f88437d13fe0ab19afa946868a` | `0053ebeb76b00f907b2b77dde2320c2ada1bb1095f015adc2d9c8004fa29c8f7` |
| 26.4 | `0.3.25+26.4` | 12,494,978 B / `8a5ca1ff347becd9f04df1570364c5928065b2219bfe43cce7b8844556b9298e` | 269,503 B / `9027788205507e8d8ec135b93833eb57a327a35d45a4ac207fe4ee19d93b28ee` | `032f0d19ebfa33d14968ae7154def776b21b1a79bb956e360ee539dd8a0e952c` | `2e3d088e73a5de292ac33a5f6bd64cb96a72b85b3150238b31ac06df2a5c9fc3` |
| 26.3 | `0.3.25+26.3` | 12,494,930 B / `e0d39133b64b6dc2cbd07df4b647e8dece52abedcbd1097c33e42b74f7e3973d` | 269,224 B / `6d279c01306dad3d76fb227db2532cc9ada5302040964b51511574de611b42c4` | `1a462f9d6a2fc2c5c971872e44a8bbbbbba289a6f2cc1fcfec42c1814c57f5cd` | `43cc3f1e98d5736d9d08f9794cb997d21fcd0069ce3c9439ac21678bb31fb6a5` |
| 26.2 | `0.3.25+26.2` | 12,494,875 B / `2abe0c71e7df36d4b21de27f4764a1b9ea36cac12b81914082e7a0dd183b0a38` | 268,563 B / `f5191e64c5f82bc4ae083a7c50303b05cd3a84ac8b67a16be9cf6feb01769a60` | `545c93bf87c062b494a0760e036f5f8d04bc72ef506622c764c3b53ec7d2a2fa` | `373ee24af014278d9a77ee8e0025b7f684cdefc9dec8702bdbeb8b8da394bc1e` |
| 26.1.2 | `0.3.25+26.1.2` | 12,494,945 B / `d22dda4ca07cb564ed76a277b9cf6d18cdd49114f15c13ea809d2b09e2002696` | 269,400 B / `cb451941c7833484781eb8f96e80b0c40af0df6af426eb8ea68bcea9ed6de5a2` | `3bbaad678b4a071345d9274a21416559ffff779690ae74aea5a8ffdeaef98b50` | `c778a6615915aeb9c99ccb3ce66a6ceb9c44511b8f7a5862e67e676b82d27e6d` |
| 26.1.1 | `0.3.25+26.1.1` | 12,494,944 B / `69a17900cd97ae564335b12fa74762762ec5175e1df984fd3bf18ea4df98815a` | 269,400 B / `cb451941c7833484781eb8f96e80b0c40af0df6af426eb8ea68bcea9ed6de5a2` | `eb13478c1db71ba02058cccb3961e66dd985f23caa8a86f175625418d59b7f87` | `b87471a56207d38a962dfc42687e6ff8dc866a8d10892372b299f8979d4d9612` |
| 26.1 | `0.3.25+26.1` | 12,494,941 B / `2315efad58114bc0dc9de4294786f8289990e477e52fe6a29518a725c36bddd3` | 269,400 B / `cb451941c7833484781eb8f96e80b0c40af0df6af426eb8ea68bcea9ed6de5a2` | `0a4ccbbd1fc32ff0703ee47c632610e58801ad5bda8f4887efedbeb2e2349e5f` | `752e1a55a45792c9a91d0ccf7570f7233d180f32f365a1bb9648da2b7b433d9a` |

- 根文档：`USAGE.md` 32,593 B `80f82208e7de1683d7b6e44d3b6f3a890c6d048363700985c6aab92f4981d0b0`；`README.md` 18,530 B `dae64eb8861fdf0ead9de4636d6930834d82764594a520bc594fe699286bfc1f`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `054791d28a8a145b36dbf93a15925821e7f042fb26c9f88ee5ca6b0740c9b8e2`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.25 七版（`e2e/r71/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.24` 的 56 个 Release / 224 个附件全部保留，合计 **63 个 Release / 252 个附件**。`e2e/r71/verify_github.py` 复核 63/252、0.3.25 七版全部附件 digest 与桌面一致；`main` 分支 `docs/R71-AUDIT-FIX.md`（及 R67–R70）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r71/logs/verify-github.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.25+<mc>`（8 文件），原 `0.3.24` 归档为 `<mc>/0.3.24/`；每 MC 顶层 + `0.3.17/`–`0.3.24/` 八个归档 = 9 套，合计 **63 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r71/logs/f-verify-final.log` 逐字节核对根 USAGE + 63×8 共 **505 项 0 不一致**（`0.3.23`/`0.3.24` 归档 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r71/logs/f-sha256sum-all.log` 63/63 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（个别共享名受虚拟盘缓存串读时清缓存+等待+重试后通过）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r71/logs/f-backup-sync-2.log`）。
- **F 盘同步异常与修复记录**：首次同步在 26.1 归档 `0.3.24` 时，123云盘目录创建产生冲突副本 `26.1/0.3.24(1)/`（原 `0.3.24/` 为空）；先以已验证的 `0.3.24+26.1` release.zip（SHA-256 与 GitHub digest 一致）作为权威字节，在 `e2e/r71/repair_f_261_0324.py` 中删除冲突副本并等待远端删除落地，再以 `xb` 新建写入 `26.1/0.3.24/` 的 8 个文件（删除后等待 15 秒、每文件 settle 1.5 秒、共享文档读取前清 MountCache），得到 `REPAIR_F_261_0324_OK`（`e2e/r71/logs/repair-f-261-0324.log`）；随后重跑 `sync_f_backup.py` 得到 `F_BACKUP_SYNC_OK`。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle 1.2 秒→校验”的规则。
