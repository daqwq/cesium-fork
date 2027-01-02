# R77：第十一轮缺陷复核与 0.3.31 修复报告

日期：2027-01-02
范围：在 R76 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/守卫/导出/界面；B：存储/编解码/配置；C：Mixin/C2ME/生命周期），重点复核 R76 改动的回归风险，候选逐条在源码与字节码上复核后修复，覆盖新数据库继承旧转换元数据、交付同步工具对 F: 瞬时空列表与 mkdir 的防护（.converted/.skipped）与完成标记严格校验、空源导出守卫按 (kind,key) 保护、压实临时路径与真实数据库同名冲突、标记创建顺序、完成标记与进行中标记并存的崩溃恢复，以及 `traverseFiles` 悬空链接探测的异常包装；全部修复在六个仓库同步应用。C 路审查未发现新的真实缺陷。
版本：七个交付号统一从 `0.3.30+<mc>` 升为 **`0.3.31+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.31+26.4` 与 `0.3.31+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【低：守卫 fail-open/元数据继承】新建数据库继承被删除旧库的 `.converted`/`.skipped`，恢复的 Anvil 数据被错误豁免；完成标记缺少文件类型/内容校验

- **位置**：`CesiumMod.java`（`openDBLocked` 新库创建前清理；新增 `databaseFileMissingOrEmpty`/`clearStaleConversionMetadata`；`hasCompletedConversionMarker` 严格化）。
- **成因**：`.converted` 只由 `markConversionFinished` 写、`markConversionStarted` 删。用户删除数据库文件后，若打开时无原版数据（如尚未生成的已注册维度，或先建库后恢复备份），`openDBLocked` 让 `LMDBInstance` 创建全新空库却不清理旧 `.converted`/`.skipped`；之后放回原版 `region/*.mca`，`openRefusal` 看到“空库 + 旧完成标记 + 文件非空”就放行，`isFinishedConversion` 也返回 true，恢复的 Anvil 记录被空库遮蔽并跳过转换。旧 `.skipped` 清单同样可豁免空库。另外 `hasCompletedConversionMarker` 只检查 `existsStrict` 与库文件长度：目录或零长度文件命名为 `.converted` 也会被当作完成证明。
- **修改**：`openDBLocked` 在非只读转换源（`mode != CONVERSION_SOURCE`）且目标数据库文件缺失或 0 字节时，调用 `clearStaleConversionMetadata(dbFile)` 删除同路径残留的 `.converted` 与 `.skipped` 并 fsync 父目录（失败拒绝创建；绝不删除 `.converting`，保留进行中转换标记）；`hasCompletedConversionMarker` 改为 `readAttributes` 要求标记为**普通非空文件**（目录/空文件/悬空链接不算），再要求数据库文件 >0 字节。
- **验证**：`R77LogicProbe` 8 项 A-1 检查：新建库后旧 `.converted`/`.skipped` 被清理（0.3.30 残留）、恢复 Anvil 数据后返回 `EMPTY_LEFTOVER` 且 `isFinishedConversion == false`（0.3.30 返回 null/true）、空文件或目录 `.converted` 均不豁免、0 字节旧库旁旧 `.converted` 在新库创建时被清理（0.3.30 8 项全部对照失败）。R71/R72/R73/R76 空库/清单探针回归通过。

### 1.2 【低：守卫 fail-open/数据保护】空源导出守卫按“位置并集”过滤清单保护键，丢失 kind 维度，允许 MIRROR 删除未受保护的 Anvil 记录

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`guardAgainstEmptyCesiumSource` 按 kind 计数；`mirrorProtectedByKind`/`countUnprotected`）；`maintenance/storage/impl/AnvilWorldStorage.java`（新增 `getChunkKeys/getPoiKeys/getEntityKeys` 与 `getPlayerKeys/getAdvancementKeys/getStatisticsKeys`）。
- **成因**：R76 的 `mirrorProtectedKeys` 把所有 kind 的清单键合并成一个 `Set<Object>`，并按 `getAllKeys()` 返回的 ChunkPos/UUID 并集过滤。只要某位置任一 kind 在清单里（如 `chunk\t0,0`），同位置的 `entity`/`poi`（玩家侧 `player` 与 `advancements`/`statistics`）目标记录也被当成受保护而不计入 `targetRecords`；但 MIRROR 拷贝只按 `isMirrorProtected(kind,key)` 逐 kind 判断，未保护的 kind 仍会被 `to.set(key,null)` 删除，违背守卫“没有未保护 Anvil 记录会被删”的保守前提。
- **修改**：`AnvilWorldStorage.DimensionStorage` 暴露按子库枚举键（`collectPositions(region/poi/entities)`）；`PlayerStorage` 暴露按子库枚举（`data/.dat`、`advancements/.json`、`stats/.json`）。`DatabaseConvert.mirrorProtectedByKind` 返回清单 `Map<String, Set<Object>>`（损坏清单仍 `guardCountingFailed` fail-closed）；守卫对每个 kind 用对应保护集 `countUnprotected` 累加，任一未保护目标记录仍触发原 `DELETE_GUARD`。
- **验证**：`R77LogicProbe`：空 Cesium 维度 + `region/r.0.0.mca` 已分配（被 `chunk\t0,0` 保护）+ `entities/r.0.0.mca` 有 (0,0) 记录（未被清单保护）→ TO_ANVIL 被 `DELETE_GUARD` 拒绝且 entity region 字节不变（0.3.30 对照：导出成功并删除了该 entity 记录，`entities/r.0.0.mca` 文件消失，2 项检查失败）。R76 全受保护 no-op 导出与无清单拒绝探针回归通过。

### 1.3 【低：数据丢失】`DatabaseCompact` 的临时 `.copy` 路径可与真实数据库同名（如 `chunks.db -> chunks.copy`），失败路径会删除唯一真实数据库

- **位置**：`maintenance/tasks/DatabaseCompact.java`（`realSource` 解析后选择不与真实文件同名/同文件的 `.copy` 候选路径）。
- **成因**：R76 将 `.copy` 放到 `realSource.resolveSibling(dbName + ".copy")`。若符号链接真实文件名恰为 `<dbName>.copy`（例如用户把备份命名为 `chunks.copy` 并建 `chunks.db -> chunks.copy`），则 `target.equals(realSource)`：拷贝前 `Files.deleteIfExists(target)` 在 POSIX 上会 unlink 真实数据库目录项（数据仅在 LMDB 映射中），后续 `mdb_env_copy` 失败时 finally 再删 target 会使真实库永久丢失；Windows 上删除映射文件失败后 finally 在 env 关闭后删除真实库，留下悬空链接。
- **修改**：选择 `target` 时循环避开与 `realSource` 路径相等或现存别名同文件（`Files.exists(target) && Files.isSameFile(target, realSource)`，覆盖硬链接/符号链接别名）的候选，必要时使用 `dbName + ".copy.1"`、`.copy.2`…；选路径时 IO 失败抛 `IllegalStateException`。
- **验证**：代码路径复核（`target` 恒不等于且非别名于 `realSource`，删除/拷贝/替换均只作用于独立临时路径）；现有压实探针与七版探针正常路径回归通过。当前 Windows 账户无法创建文件符号链接，同名布局无法在该环境复现（Linux/macOS 可复现修复前数据丢失；修复后走入 `.copy.1`）。

### 1.4 【低：证明丢失】`markConversionStarted` 先删 `.converted` 再写 `.converting`，标记写入失败会丢掉已完成空库的完成证明

- **位置**：`CesiumMod.markConversionStarted`。
- **成因**：R76 把删除旧 `.converted` 放在方法最前且无回滚；若随后 `.converting` 创建/fsync 失败（磁盘满、目录只读等），旧 `.converted` 已删且无新标记。对“空库 + `.converted` + 保留 Anvil 数据”的世界（仅在 `committedRecordsState` 瞬态返回 UNREADABLE 时才会进入 `!finishedBefore` 分支），失败尝试后 `openRefusal` 会落入 `EMPTY_LEFTOVER` 拒绝，重转则整库 `FILL_MISSING` 复活已删记录。
- **修改**：改为先完整写入并 fsync `.converting` 与父目录（沿用原创建代码与失败清理），成功后再删除旧 `.converted` 并 fsync 父目录；删除旧标记失败时，若本次新建了 `.converting` 则清理回滚并抛 `RuntimeException("Could not clear the previous conversion-finished marker ...")`，保留旧完成证明。`finishedBefore` 重试仍不调用此方法。
- **验证**：`R77LogicProbe`：以同名目录阻塞 `.converting` 写入，`markConversionStarted` 失败后断言旧 `.converted` 仍存在（0.3.30 对照被删除，失败）；移除阻塞后再次调用成功，断言 `.converting` 存在且 `.converted` 被清除。R70 标记失败清理探针与 R73/R75/R76 标记探针回归通过。

### 1.5 【低：崩溃恢复】`.converted` 与 `.converting` 并存时仍按 IN_PROGRESS 拒绝，续转会整库重转复活已删记录

- **位置**：`CesiumMod.openRefusal`（marker 分支）、`CesiumMod.isFinishedConversion`；新增 `clearStaleInProgressMarker`。
- **成因**：`markConversionFinished` 先写并 fsync `.converted`、force 父目录，再删除 `.converting`。若进程恰在此窗口崩溃，两个标记并存；下次 `openRefusal` 先见 `.converting` 返回 `IN_PROGRESS`，`isFinishedConversion` 因 marker 返回 false；用户按提示续转时 `markConversionStarted` 删 `.converted`，进入整库 `FILL_MISSING`，把游戏内已删记录从旧 Anvil 快照复活。（`markConversionStarted` 已在创建新 marker 前删除旧 `.converted`，因此正常进行中的转换不会同时存在两标记。）
- **修改**：`openRefusal` 的 marker 分支若 `hasCompletedConversionMarker(dbFile)` 为真，按已完成处理：best-effort 删除陈旧 `.converting` 并 fsync 父目录（删除失败仅告警，仍按已完成继续正常库检查），不再返回 IN_PROGRESS；`isFinishedConversion` 在 marker 存在且完成标记有效时同样清理陈旧 marker 并继续按 `PRESENT`/`EMPTY+完成标记` 判定。真正的进行中转换（无有效完成标记）仍返回 IN_PROGRESS。
- **验证**：`R77LogicProbe`：真实转换完成后写入 `.converting` 模拟窗口：`normalOpenRefusal == null` 且陈旧 marker 被清理；再次写入 marker 后 `isFinishedConversion == true` 且 marker 被清理（0.3.30 对照 3 项失败：返回 IN_PROGRESS/false、marker 残留）。R72 中断转换恢复探针（只有 `.converting` 无完成标记）仍拒绝并正常续转。

### 1.6 【低：错误信息】`traverseFiles` 悬空链接探测抛出的 `UncheckedIOException` 绕过 `traverseFilesSafe` 的本地化 `onError` 包装

- **位置**：`FileHelper.traverseFiles` 的 `NoSuchFileException` 分支。
- **成因**：R76 在该分支调用 `hasDanglingLinkEntry(searchPath)`；该方法在 NOFOLLOW/祖先属性读取失败时抛 `UncheckedIOException`，而 `traverseFilesSafe` 只捕获 `IOException`，于是调用方（`AnvilWorldStorage.collectPositions/collectPlayers` 的 “Could not resolve regions/players ..., aborting.”）收不到 `onError` 包装，直接以泛化 `UncheckedIOException` 冒泡，丢失具体路径/原因（与 R74 §1.8 同族；仍 fail-closed）。
- **修改**：`NoSuchFileException` 分支中把 `hasDanglingLinkEntry` 包在 try/catch `UncheckedIOException`：取出 `getCause()` 若为 `IOException` 直接抛出（由外层 `traverseFilesSafe` 包装为 `RuntimeException(onError, i)`），否则重新抛出；正常悬空判定仍抛带路径的 `IOException`。
- **验证**：代码/字节码路径复核（`traverseFilesSafe` 只捕获 IOException 的既有行为）；R74/R76 遍历与转换探针、七版探针的正常/悬空路径回归通过。异常注入条件（NOFOLLOW 读取权限/共享冲突）在无头环境难以构造。

### 1.7 【中：交付工具/防数据丢失】`sync_f_backup.py` 把 123云盘的成功空列表当作“目录不存在”，且 `main` 无条件 `TARGET.mkdir(exist_ok=True)`

- **位置**：`tools/sync_f_backup.py`（`child_exists`、`ensure_dir`、`main`；补丁脚本 `e2e/r77/patch_sync_f_safety.py`）。
- **成因**：R77 dry-run 实测 F:/mod/cesium-fork 被 123云盘 provider 瞬时返回**成功但空**的列表（实际有 98 套）；`child_exists` 收到 `names is not None` 便立刻 `return d.name in names`，把所有 MC 顶层目录误判为不存在，`sync_version` 打印 `new -> 0.3.31`（若真实同步在此状态运行，将跳过归档并可能对既有目录写入/重建——与 R74 事故同一类风险）。此外 `main` 开头无条件 `TARGET.mkdir(parents=True, exist_ok=True)`：pathlib 在目录已存在时仍会发出 `mkdir` 调用（含 dry-run），本次 dry-run 期间 123云盘因此创建了空的兄弟目录 `F:/mod/cesium-fork(1)`。
- **修改**：`child_exists` 改为连续 6 次**非空**父目录列表都缺失该名字才判定不存在；空列表视为瞬态、重置计数并退避重试（30 次仍无法可靠列出则中止）；`ensure_dir` 的父目录确认循环遇到空列表直接中止，不计数为“确认不存在”；`main` 删除 `TARGET.mkdir(exist_ok=True)`，仅在 `child_exists(TARGET)` 可靠判定不存在时调用 `ensure_dir(TARGET)`，且 dry-run 永不创建/写入（目标不存在时打印提示并返回）。已只读确认 `F:/mod/cesium-fork(1)` 连续为空后移除，F:/mod 恢复仅含 `cesium-fork`。
- **验证**：修复后 `--dry-run` 正确输出 7 个 `archive 0.3.30 -> 0.3.30/` 与 `0.3.31` 顶层更新（无 `new` 误判、未产生新目录）；随后真实同步按安全协议完成（见 §5）。`F:/mod` 列表仅 `['cesium-fork']`，原 98 套历史归档在同步前已确认完好（各 MC 21 项 = 13 归档 + 8 顶层文件，顶层 0.3.30）。

### 1.8 复核后未改/已知项

- **C 路审查**（Mixin 目标/描述符/注入顺序、C2ME 兼容、`ServerLevelLifecycle`/`PlayerDatabaseHolder`、IOWorker hooks、accessors、世界升级器、`MixinMain`、玩家存储、客户端界面）：逐项核对源码与 26.1–26.4.1 字节码（含 26.1/26.1.1/26.1.2 18 个 Mixin 目标类 javap 对比一致、26.4 DebugGroupContents 局部槽与 `initCesiumChunkStorage` 顺序、玩家 NBT/JSON 重定向描述符、C2ME 7 个重载描述符、升级器短路/关闭顺序），未发现新的真实缺陷。已知 deferred 项 C-2（C2ME 手动关闭 `rewrites.chunkio` 保留 `chunk-serializer` 的 raw 路径绕过 Cesium）维持 deferred（配置规避：同时启用 `rewrites.chunkio` 或关闭 chunk serializer）。
- **其余复核**：`isUnconvertedDimension` 为未使用死代码；`hasCompletedSkippedManifest` 对悬空/不可读清单返回 false（保守 EMPTY_LEFTOVER 拒绝）；`committedRecordsState` 对 0 字节库返回 EMPTY；`AnvilWorldStorage` 直接 `probeRegion/get` 悬空文件路径仅在转换枚举前已被 `traverseFiles` 拦截（或按 IOException unreadable），未单独调整其 catch；`KVDatabase.quarantine`/`SerializingCursor`/`LMDBInstance`/zstd/config 等按 B 路复核清单核对无新问题。

## 2. 验证结果（0.3.31）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4（真实 26.4 官方服务端字节码 + 26.4.1 merged 补客户端类）**142 项 0 失败**、26.4.1 **142 项 0 失败**（`e2e/r77/logs/audit-*.log`，`R77_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r77/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r77/logs/probes-*.out`）。
- **逻辑探针**：R69LogicProbe **26/26**、R70LogicProbe **11/11**、R71LogicProbe **9/9**、R72LogicProbe **35/35**、R73LogicProbe **32/32**、R74LogicProbe **18/18**、R75LogicProbe **11/11**、R76LogicProbe **24/24**、R77LogicProbe **17/17** `R77_LOGIC_PROBES_ALL_OK`（`e2e/r77/logs/logic-probes.out`；同一 R77 探针在 0.3.30 上运行 **14 项失败**，见 `probe-R77LogicProbe-against-0330.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、`R72RegionGuardProbe` **17/17**、`R73RawHeaderProbe` **3/3**（`e2e/r77/logs/knot-probes.out`，`R77_KNOT_PROBES_ALL_OK`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **15/15** `R77_RECREATE_ALL_OK`（`e2e/r77/logs/recreate-order.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r77/logs/server-*.log`，`R77_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r77/logs/c2me-raw.out`）。
- **行尾**：`e2e/r77/check_eol_vs_r76.py` 对比 0.3.30 sources.jar：全部 Java 文件行尾风格保持不变（`R77_EOL_PRESERVED_OK`）。
- **交付**：`update_delivery_0331.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.31+26.4.1` | `cesium-26.4` / `mc/26.4` | `5ebcab4`（0.3.31+26.4）→ `3b9f9f6`（0.3.31+26.4.1） |
| 26.4 | `0.3.31+26.4` | `cesium-26.4` / `mc/26.4` | `5ebcab4` |
| 26.3 | `0.3.31+26.3` | `cesium-26.3` / `mc/26.3` | `6f66750` |
| 26.2 | `0.3.31+26.2` | `cesium-26.2` / `mc/26.2` | `321f929` |
| 26.1.2 | `0.3.31+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `db666bd` |
| 26.1.1 | `0.3.31+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `b9bb30e` |
| 26.1 | `0.3.31+26.1` | `cesium-26.1` / `mc/26.1` | `96fa3ed` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.31+26.4.1` | 12,514,762 B / `cb790b005db185fbdde5b7b3b115b1a9c076000e93d302b05059aa11891b7c6a` | 290,720 B / `f5cd19e11d0c1d36345fa6a1af91513a51480d92ddeba353a6abea67934a76ce` | `9aa4a4b698531b35ec7e6406c98fa15adceb670648910764392f6d8ad48043d2` | `7e3fb9b37b3cc8ff4145873c834a6cee3bebf0cbd97406ff880f643cc6e168e6` |
| 26.4 | `0.3.31+26.4` | 12,514,761 B / `1532a8f21e6e88db37d1c51db545facb210624e93fbcef5907e6d81346cf92c0` | 290,720 B / `f5cd19e11d0c1d36345fa6a1af91513a51480d92ddeba353a6abea67934a76ce` | `54fb5c762e00e3101a0084a96f8ccd6cc3b6ee89a619ffba39340c269e634c34` | `84790820e52e666f6d83bc69928511e485772e737d6ef0653162820ffd3198a6` |
| 26.3 | `0.3.31+26.3` | 12,514,723 B / `fdd16e8bf46c621b79d66135f3251c6c28359b9a2e1a174da23a0ffc566c4d8c` | 290,441 B / `d28837551a16c5e71be05d837f08685e88f1779fcb9336cb9864275d7659c1db` | `10db1fec6677e7e8bd61b98104e7e7c11d184148d64cffac57967db9912a4dd6` | `d65bed86555cbc9c254d2ddda7be150e2d0c839daa926d709f739aae580edd29` |
| 26.2 | `0.3.31+26.2` | 12,514,680 B / `6819c338e8f561c3d3230bf06e6d583154d3ce9220b33980d4ded818c6ff1719` | 289,791 B / `93a13b8e1a26249553d676d3e014031dcd0acf0e287b2eed3699458f52986df7` | `d301626db13fa5d3067508d747359da6e69b6c29235fc462a5b4e7f9929c4189` | `a7a3020fc34787864049d170ec6267babca1d079746d2537026c417c72b4ce86` |
| 26.1.2 | `0.3.31+26.1.2` | 12,514,748 B / `9a65aba69a6eb0f56346f821e2804b49fd855703c6a4087ee60a3ced0313f90d` | 290,675 B / `748690a32552f59ff5bdfe9b7731c07c5be6bafb3bb75a7d1cecc3c2030153c6` | `5391f0c32ea2610f5dee8ea184807c9de332018b4aa20095c2274741f4706bbe` | `682cdaa6cf0e8c8747ed4e6ee5928b26e2b9e3ec4eaccfbd6aa17afc8b601985` |
| 26.1.1 | `0.3.31+26.1.1` | 12,514,746 B / `0d8d9b8a8692e33b6f555c4cac1fbb3cad26b0afe9ebd2f5910ccad0c34932f6` | 290,675 B / `748690a32552f59ff5bdfe9b7731c07c5be6bafb3bb75a7d1cecc3c2030153c6` | `01f32191ae5179840231b16b36bf46ff6950119da4631279f4300ec500dc145c` | `6c0ad8d178aacb3ac64c57ae27c945c436986c9bca63e7db99cd00530ed04d3d` |
| 26.1 | `0.3.31+26.1` | 12,514,744 B / `7236264245b2d509aab1409714752c80321b7a20afa8b723590a8dbc85bd00b3` | 290,675 B / `748690a32552f59ff5bdfe9b7731c07c5be6bafb3bb75a7d1cecc3c2030153c6` | `50e13c644d72f90e9eafa14bf3f471aae2a56cea5797a093e490bd802f85d4f5` | `5c7adc242413450918976366a1b76516bfcd42ca0e483bb8b320e41be99d4f9f` |

- 根文档：`USAGE.md` 51,255 B `9b9025de1d209b4acea8729fbeca0e3dbdea216daf2a11064ccad86029c0f1a7`；`README.md` 36,969 B `8278c066d6301bcff86b6edd52c3f2703fe433c51cc76dbcbd3368d8f718f703`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `45390ddfef4782c04df5933ab134f36e482842e33e81c6feb984d18a3a036b2c`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.31 七版（`e2e/r77/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.30` 的 98 个 Release / 392 个附件全部保留，合计 **105 个 Release / 420 个附件**。`e2e/r77/verify_github.py` 复核 105/420、0.3.31 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R77-AUDIT-FIX.md`（及 R67–R76）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r77/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.31+<mc>`（8 文件），原 `0.3.30` 归档为 `<mc>/0.3.30/`；每 MC 顶层 + `0.3.17/`–`0.3.31/` 十四个归档 = 15 套，合计 **105 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r77/verify_f_final.py` 逐字节核对根 USAGE + 105×8 共 **841 项 0 不一致**（`0.3.23`–`0.3.31` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r77/check_f_sha256sum.py` 105/105 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r77/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r77/logs/f-backup-sync.log`）。
- **本轮同步情况**：本次 7 个 `0.3.30` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
