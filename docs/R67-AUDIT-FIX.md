# R67：全量缺陷复核与 0.3.21 修复报告

日期：2026-12-30
范围：对六条源码线（公共源码以 `cesium-26.1` / `cesium-26.2` 归一化后一致；`cesium-26.3` 3 个版本差异文件、`cesium-26.4` 7 个版本差异文件）做只读全量审查，并在全部六个仓库同步修复。
版本：七个交付号统一从 `0.3.20+<mc>` 升为 **`0.3.21+<mc>`**（`tools/bump_version.py`）。
规则：继续遵守用户 2026-12-30 规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 审查方式

- 三个独立只读子审查代理分别检查：① LMDB/zstd/配置/开放护栏等存储核心；② 维护转换/压缩/升级器/客户端界面/CLI；③ 区块/玩家/C2ME Mixin 与版本差异。主线随后逐项复核所有发现，删除不成立项，并对每条修复做代码级确认、编译与回归。
- 源码归一化对比：`26.1`、`26.1.1`、`26.1.2`、`26.2` 完全一致；`26.3` 仅 `MixinDebugScreenOverlay`、`MixinChunkMap`、`RegionFileStorageMixin` 3 个差异；`26.4` 7 个差异（`CesiumTasksScreen`、`CesiumWorkScreen`、`MixinMain`、`MixinDebugScreenOverlay`、`MixinChunkMap`、`MixinServerLevel`、`RegionFileStorageMixin`）。本轮 `MixinMinecraftServer`（players）的 stopServer 关闭改造顺带消除了 26.4 与其它版本的该处差异。
- 所有修复通过 `e2e/r67/apply_fixes.py` 在六个仓库按原文锚点校验后应用，保留各仓库原有换行风格。

## 2. 找到并已修复的真实 Bug

### 2.1 【高】未转换的 Anvil 世界运行原版“优化世界/数据升级”被 Cesium 升级器劫持

- **位置**：`mixin/core/upgrader/MixinWorldUpgrader.java`（`cesiumGetChunks`、`cesiumFlush`、`cesium$refuseRecreateRegionFiles`）。
- **成因**：
  1. `getFilesToProcess` 的 `@Redirect` 对**所有**世界无条件执行 `CesiumMod.openWorldDB(path.getParent())`。没有 Cesium 数据库的原版 Anvil 维度会在这里被普通打开护栏以 `ANVIL_UNCONVERTED` 拒绝；若该维度恰好没有 `region/*.mca`（只有 poi/entities 或尚未生成），还会在原本的 Anvil 世界里创建出空的 `chunks.db`。
  2. `cesiumFlush` 对空数据库调用 `DatabaseActions.cesium$flush()` → `MixinsIOWorker.cesium$flush()` 的 `this.database.flushChanges()` 会 NPE（首个区块就触发）。
  3. `cesium$refuseRecreateRegionFiles` 不判断该维度是否有 Cesium 库，原版 Anvil 世界的 `--recreateRegionFiles` 也会被无条件拒绝。
- **触发/影响**：客户端“优化世界（Optimize World）”或任何直接构造 `RegionStorageUpgrader` 的流程，在未转换的 Anvil 世界上只要装了 Cesium 就会失败；`0.3.20` 实测 `init` 抛 `ANVIL_UNCONVERTED`，文件列表与升级均失败（3/6 检查失败）。
- **修改**：
  - `cesiumGetChunks` 改为 `@WrapOperation`：先按配置格式/另一压缩格式的 `chunks*.db` 或 `.converting` 标记判断该维度是否由 Cesium 管理（新增 `cesium$hasCesiumDatabase`）。没有 Cesium 库时把 `@Unique database` 置空并调用原版 `getFilesToProcess`，整个升级由原版完成。数据库打开移到 `regionStorageInfo.type()` 分支之后，未知类型也不会泄漏已打开的 Env。
  - `cesiumFlush` 增加 `this.cesium$database != null` 条件。
  - `cesium$refuseRecreateRegionFiles` 注入参数补上目标 `(dimension, levelAccess)`，只有该维度存在 Cesium 库时才拒绝。
- **验证**：`e2e/r67/R67AnvilUpgradeProbe.java` 在真实 Knot/Mixin 启动下运行（`e2e/r67/knot/`）：`0.3.20` 3 项失败（init 被拒、无文件列表、升级失败）；`0.3.21` **6/6 全过**（Anvil 维度原版升级成功、不创建 chunks.db、有 Cesium 库的维度仍拒绝 recreate）；日志 `e2e/r67/logs/probe-R67AnvilUpgradeProbe-0.3.20.log` / `probe-R67AnvilUpgradeProbe-knot.log`。

### 2.2 【中】`--recreateRegionFiles` 单独使用即触发原版升级，但 CLI 预检与失败退出码只按 `--forceUpgrade` 处理

- **位置**：`mixin/convert_server/MixinMain.java`（`cesium$refuseRecreateRegionFiles`、`cesium$forceUpgradeEntry`）。
- **成因**：原版 `Main.main` 的升级条件是 `has(forceUpgrade) || has(recreateRegionFiles)`（已核对 26.1 `Main` 字节码）。旧代码要求两个参数同时出现才提前拒绝；`validateAndCreateAccess` 包装器也只在 `has(forceUpgrade)` 时把打开失败转为退出码 1。
- **修改**：拒绝条件改为只要 `recreateRegionFiles` 存在且 `isCesiumWorld(levelAccess)` 为真就报错退出 1；`forceUpgradeEntry` 在 `forceUpgrade` 或 `recreateRegionFiles` 任一存在时都把打开失败转为非零退出（错误文案同步覆盖两种参数）。
- **验证**：26.1 官方服务端对已转换世界单独执行 `--recreateRegionFiles`：日志 `Refusing to start: --recreateRegionFiles is not supported on a Cesium world`、退出码 1（`e2e/r67/logs/recreate-alone.log`）；`s8-recreate-refused` 回归仍通过。

### 2.3 【中】转换批次刷盘阈值嵌套错位，非 2 的幂核数机器按 `lcm(16384, 核数)` 才刷盘

- **位置**：`maintenance/tasks/DatabaseConvert.java` 的 `copyAllElements`。
- **成因**：`if (dispatched % FLUSH_BATCH_RECORDS == 0) target.flush();` 被放在 `if ((++dispatched % taskCount) == 0) { join(); ... }` 分支内部，必须同时被 `taskCount` 与 16,384 整除才触发；6/10/12/24 核等机器实际首个刷盘点为 49,152 / 81,920 条，远超文档承诺的“每 16,384 条一个批次”。
- **影响**：大区块世界的暂存内存上限和“强杀最多丢一个 16,384 批次”的承诺被放大最多约 5 倍（数据仍由 close 最终提交，不是静默损坏）。
- **修改**：引入 `lastFlushAt`，在每个批次 join 边界判断 `dispatched - lastFlushAt >= FLUSH_BATCH_RECORDS` 后刷盘并重置阈值。
- **验证**：编译及 26.1/26.1.1/26.1.2/26.3/26.4.1 服务端 9 场景转换回归（`s2-auto-convert`、`s3-cli-convert`、`s5-cli-export` 均通过）。

### 2.4 【中】预存健康目标库在转换打开前失败时留下孤儿 `.converting` 标记，把原本可打开的世界锁死

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`runOnPlayerData` / `runOnDimension` / `removeOrphanMarkerIfUnwritten`）。
- **成因**：清理条件只看运行结束后 `Files.exists(dbFile)`。如果目标库在转换开始前已存在（例如两套压缩格式文件并存的旧世界），新标记刚创建，`openWorldDBForConversion` 就在 M1 格式冲突护栏处抛异常，目标库从未被打开/修改，但 `Files.exists(dbFile)` 为真使新标记被保留；后续世界被 `openRefusal` 判为 IN_PROGRESS。
- **修改**：在 `markConversionStarted` 前快照 `databaseExistedBefore`，并在 try 资源打开成功后的正文首行记录 `targetOpened`；`removeOrphanMarkerIfUnwritten` 改为：
  - `targetOpened == true`（可能已写入）永不删标记（即使是续转已有库，保护半写状态）；
  - 目标未打开且此前不存在、运行后也不存在 → 删除本次新建的孤儿标记；
  - 目标未打开、此前已存在（本次未触碰） → 删除本次新建的孤儿标记，不锁死原健康库。
- **验证**：逻辑经代码审查与编译；服务端转换场景（`s2/s3/s5`）回归通过。

### 2.5 【中】跳过记录清单（`*.db.skipped`）非原子写入，强杀截断会失去对坏记录的保护

- **位置**：`maintenance/tasks/DatabaseConvert.java` 的 `writeSkippedManifest`。
- **成因**：`Files.write(manifest, lines, UTF_8)` 原地截断重写。写入中强杀会留下空/半截清单；后续 Cesium → Anvil MIRROR 读不到完整键集合，可能删掉当初故意保留的不可读 Anvil 记录（R46-01 保护失效）。
- **修改**：改为写同目录 `<manifest>.tmp` 后 `ATOMIC_MOVE` 替换（不支持时回退 `REPLACE_EXISTING`），失败删除临时文件；空清单仍直接删除原清单。
- **验证**：编译与转换回归通过。

### 2.6 【中】转换标记 `.converting` 写入未落盘（无 fsync）

- **位置**：`CesiumMod.markConversionStarted`。
- **成因**：用 `Files.writeString` 写标记时，内容可能停留在 OS 缓存；LMDB 提交自身是 fsync 持久的，断电/强杀时机不巧会出现“库里有已提交的半转换记录但标记丢失”，普通打开护栏就会把半转换库当成完整库。
- **修改**：改用 `FileChannel.open(CREATE, TRUNCATE_EXISTING, WRITE)` 写完小内容后 `channel.force(true)`；对父目录在支持的系统上尽力 `force(true)`（Windows 打开目录通道会抛 IOException，已忽略）。
- **验证**：编译；26.1 等服务器转换场景标记正常创建/删除。

### 2.7 【中】未转换原版数据检测漏掉 `poi/`、`entities/`、`stats/`、`advancements/`

- **位置**：`CesiumMod.hasVanillaAnvilData`（供 `openRefusal` / `worldNeedsConversion` / `needsFreshDatabase` 使用）。
- **成因**：`chunks` 只看 `region/*.mca`，`players` 只看 `data/*.dat`。仅有 poi/entities 区域文件的维度、或仅有统计/进度 JSON 的玩家会被判“没有原版数据”，正常打开时直接创建空的 Cesium 库把数据藏起来；`EMPTY_LEFTOVER` 与自动转换也漏判。
- **修改**：抽出 `hasFileWithExtension(dir, ext)`，维度检查 `region`/`poi`/`entities` 下的 `.mca`，玩家检查 `data/*.dat` 或 `stats/*.json` 或 `advancements/*.json`。
- **验证**：`R67LogicProbe` 3 项：仅 entities `.mca`、仅 poi `.mca`、仅 stats JSON 的目录均被 `normalOpenRefusal` 判为未转换（`e2e/r67/logs/probe-R67LogicProbe.log` / `R67_LOGIC_PROBE_ALL_OK`）。

### 2.8 【中】半关闭的 LMDB 实例被 `isAnyDatabaseOpenUnder` 当作“未打开”，维护任务可与 final flush 并发打开同一文件

- **位置**：`CesiumMod.isAnyDatabaseOpenUnder`（`MaintenanceGuard.register` 的世界占用检查）。
- **成因**：过滤条件用 `!closed()`，而 `LMDBInstance.close()` 在开始 seal/最终 commit/env.close 之前就置 `closed=true`；若此时（或 env.close 失败后 `teardownComplete=false` 时）注册 Compact/转换任务，`openWorldDBExclusive` 会在旧 Env 仍在映射/提交时用 `MDB_NOLOCK` 再开一个 Env。
- **修改**：改为 `!instance.teardownComplete()` 才视为占用（只有原生 env 真正关闭后才放行；teardown 失败则一直视为占用，直到重启，符合文件仍被映射的事实）。
- **验证**：编译与静态审查；既有 7 套探针（含维护护栏/预检探针）全部通过。

### 2.9 【中】`CesiumConfig` 读取既有文件抛 IOException 时直接让模组初始化崩溃

- **位置**：`CesiumConfig.Loader.loadConfig`。
- **成因**：只捕获 `JsonParseException`；文件被占用/权限不足/读取瞬时 IO 错误会让 `get()` 抛 `RuntimeException("Failed to initialize Cesium config.")`，游戏/服务器无法启动，与“坏配置隔离后降级”的既有韧性目标矛盾。
- **修改**：读取块增加 `catch (IOException)`：记录警告、使用内存默认值、`unreadable=true`；与“坏配置无法移走”一样不再回写覆盖原文件（避免把用户唯一配置冲掉）；JSON 语法损坏仍走原有 quarantine 逻辑。
- **验证**：编译；默认配置生成/读取回归（服务器场景配置正常加载）。

### 2.10 【中】玩家统计 UUID 依赖统计文件名，旧版玩家名文件迁移失败时统计永不加载/保存

- **位置**：`mixin/core/players/MixinServerStatsCounter.java`、`mixin/core/players/MixinPlayerList.java`，新增 `accessor/PlayerStatsAccess.java`。
- **成因**：`getUuid()` 从 `this.file` 文件名解析 UUID。原版 `PlayerList.locateStatsFile` 在把旧版 `stats/<玩家名>.json` 迁移为 `<uuid>.json` 失败（IOException）时会返回旧玩家名路径；`getUuid()` 返回 null，`cesium$setStorage` 却在解析前就把 `cesium$loaded=true`，之后既不加载也不保存统计（仅一条警告），玩家统计永久丢失。
- **修改**：新增 `PlayerStatsAccess.cesium$setStorage(LMDBInstance, UUID)`；`MixinPlayerList.setStatsStorage` 把 `computeIfAbsent` 的 `key`（即 `Map<UUID, ServerStatsCounter>` 的真实玩家 UUID）传入；计数器记录 `cesium$playerUuid` 并用于加载与保存（`cesium$resolvedUuid()` 仍保留文件名解析作为兜底）；UUID 为 null 时不再提前置 `loaded=true`。
- **验证**：编译与静态审计；26.1 等服务器玩家保存/重启读回场景（`s1/s6`）通过。

### 2.11 【中】玩家数据库只在 `removeAll()` 之后关闭，停服路径异常时不关闭且丢最后存档

- **位置**：`mixin/core/players/MixinMinecraftServer.java`。
- **成因**：原先用 `@Inject(stopServer, at = INVOKE removeAll/removeAllForShutdown, shift = AFTER)` 关闭；`removeAll` 抛异常或更早步骤失败时注入完全不执行，player 库保持映射、staged 写入未提交；另 26.1 的 disconnect 保存可能在 `removeAll` 调用返回后才落地，原时机也可能漏掉。
- **修改**：改为 `@WrapMethod(method = "stopServer")`，在 `finally` 中（`playerList`/storage 非空时）调用幂等的 `LMDBInstance.close()` 并保留 `closeFlushFailed()` 错误日志；这样无论正常、异常还是后续 disconnect 保存，都在所有停服存档之后统一提交/关闭。26.4 因不再引用 `removeAllForShutdown`，该方法差异消除。
- **验证**：服务端 26.1/26.1.1/26.1.2/26.3/26.4.1 9 场景（含停服保存、重启读回）通过。

### 2.12 【中低】普通 IOWorker 写入被关闭/封口拒绝时仍让 store future 成功

- **位置**：`mixin/core/storage/MixinIOWorker.java`（`cesium$write`、`cesium$setStorage`、`DatabaseActions` 方法）。
- **成因**：`cesium$write` 在 database 已关闭时只打 ERROR 后 return，或调用 void `stageChange` 忽略拒绝结果；`runStore` 的 redirect 返回后会把 `PendingStore.result` 正常完成（`store().join()` 假成功），与 R66 已修的 C2ME 路径不一致。
- **修改**：database/spec 为空或已关闭、以及 `tryStageChange` 返回 false（close 封口窗口）时抛 `IOException`，由 `runStore` 捕获后 `completeExceptionally`；`cesium$setStorage` 把旧 `RegionFileStorage` 关闭放在 `finally { this.storage = null; }`（关闭失败仅警告），避免残留非空 storage 让全部 redirect 回退到 Anvil 文件；`cesium$flush/close` 增加 database 空判断。
- **验证**：编译、静态审计与全部服务端回归通过。

### 2.13 【中低】C2ME：读/扫描链调度失败时 future 永不完成；synchronize 吞掉失败写入

- **位置**：`mixin/compat/c2me/MixinC2MEStorageVanillaInterface.java`（`cesium$chainAfterKey`、`cesium$synchronize`、`cesium$close`）。
- **成因**：`CompletableFuture.thenRunAsync` 会把 executor 拒绝（如虚拟线程启动 OOM）捕获到返回的 stage 上，而原代码丢弃返回值并只 try/catch 同步异常，`result` 永不 complete；`synchronize` 用 `.handle((v,t)->null)` 把失败写入吞掉后仍返回成功，而原版 `IOWorker.synchronize` 会让失败的 pending store 传播；`close` 也静默吞掉失败 tail。
- **修改**：`chainAfterKey` 观察返回 stage 的 `whenComplete`，失败即 `result.completeExceptionally`；`synchronize` 仍然先排空并 flush，但返回 `writes` 失败结果（`thenCompose(ignored -> writes.thenApply(...))`）；`close` 对失败 tail 输出告警（保持排空与 flush 其余写入）。
- **验证**：26.1 同装 C2ME 服务端 9 场景 32/32（`R63_C2ME_SERVER_ALL_OK`）；C2ME 描述符矩阵 7 构建 `methods=13 missing=[]`。

### 2.14 【低】Anvil 导出残留 `<uuid>.dat.tmp`/`.json.tmp` 与文档“下次启动自动清理”不符

- **位置**：`maintenance/storage/impl/AnvilWorldStorage.java`（`PlayerStorage` 构造器新增 `cleanupStaleTemps` 与 `deleteStaleTempFiles`）、`DatabaseConvert.pStorage`、交付文档。
- **成因**：`writeAtomically` 只在捕获到 IOException/RuntimeException 时删临时文件；强杀会留下固定名临时文件，之后没有任何清理代码。
- **修改**：仅对 TO_ANVIL 的**写入侧** `AnvilWorldStorage.PlayerStorage(path, true)` 在构造时清理 `data|stats|advancements` 下匹配 `<uuid>.(dat|json).tmp` 的陈旧文件（Anvil→Cesium 的读取源保持不动，遵守 M3）；文档同步改为“下次执行 Cesium → Anvil 导出时自动清理”。
- **验证**：`R67LogicProbe`：source 构造不删、target 构造删、普通文件保留（3 项全过）。

### 2.15 【低】维护界面：取消后仍显示“已完成但跳过记录”；ESC 在已完成时回报失败

- **位置**：`maintenance/screens/CesiumWorkScreen.java`（26.1 基线与 26.4 特化版本同步修改）。
- **成因**：`tick`/`extractRenderState`/`refreshButtonState` 只判断 `skippedRecords > 0`，未排除 `cancelled`，取消前跳过过坏记录会显示“任务已完成，但有记录被跳过”的成功标题；`onClose` 在 `running()==false` 时无条件 `cesium$finish(false)`，若任务在本帧 `tick` 前完成，ESC 会把成功报成失败/取消。
- **修改**：`skipped` 终止提示/确认条件追加 `!cancelled()`（取消仍走正常取消返回）；`onClose` 在任务已结束时调用 `finish(!failed && !cancelled)`，与 Back 按钮结果一致。
- **验证**：编译与静态审计（26.4 单参 `extractRenderState` 版本同步通过）。

### 2.16 【低】客户端拒开页丢弃调用方 `onExit`，返回全新无父级世界列表

- **位置**：`mixin/client/gui/MixinWorldOpenFlows.java`。
- **成因**：拒开时固定 `new SelectWorldScreen(null)`，丢弃原版 `openWorldLoadLevelData` 调用方传入的 `onExit`（会保留原屏幕实例、列表状态与父屏幕）；从新列表按 ESC 会落到标题屏而不是原父屏幕。
- **修改**：`safeClose()` 后使用 `onExit != null ? onExit : fallback` 作为 AlertScreen 回调（与原版自身错误路径 `safeClose(); onExit.run()` 一致）。
- **验证**：编译与静态审计；客户端拒开页既有服务端预检探针通过（真机流程沿用 R62/R66 既有验证路径）。

### 2.17 【低】Compact 未确认环境干净关闭就替换原库

- **位置**：`maintenance/tasks/DatabaseCompact.java`。
- **成因**：`copyTo` 后只检查 `closeFlushFailed()`，未检查 `teardownComplete()`；若 `env.close()` 失败、文件仍映射，仍会 `atomicReplace`。
- **修改**：替换前增加 `if (!lmdb.teardownComplete()) throw IllegalStateException(...)`，失败则保留原库并在 finally 清理 `.copy`。
- **验证**：编译与服务端回归（开发环境 Compact 未启用，既有探针覆盖 compact 正常路径）。

### 2.18 【低】zstd：8 字节全 0xFF 内容大小被当作 `CONTENT_SIZE_UNKNOWN` 绕过上限

- **位置**：`common/zstd/ZSTDCompressor.java`（`singleFrameEnd`）。
- **成因**：`readUnsignedLE(…, 8)` 对 ≥2^63 的值返回负 long；全 0xFF 恰好为 -1，与 `CONTENT_SIZE_UNKNOWN` 哨兵相等，于是跳过 `MAX_CONTENT_SIZE` 拒绝路径进入流式解码（流式输出虽仍受 256 MiB 上限保护，但帧头窗口/原生分配不再按声明值拒绝）。
- **修改**：`contentSizeLength == 8 && declaredContentSize < 0` 直接抛 `IllegalStateException("zstd frame declares an out-of-range content size")`。
- **验证**：`R67LogicProbe` 1 项：全 0xFF 8 字节 FCS 帧被拒绝（7/7 全过）。

### 2.19 【低】`CesiumMod` 半关闭判定还影响维护任务开始（与 2.8 同根，已列）与升级器未知类型泄漏（并入 2.1）

- **位置**：`MixinWorldUpgrader.cesiumGetChunks`：先解析 `regionStorageInfo.type()` 再打开数据库，避免未知类型抛异常时已打开的 Env 留在 `OPEN_DATABASES` 中无法关闭。

## 3. 验证结果（0.3.21）

- **静态 Mixin 审计**（`e2e/r57/audit_mixins.py`，27 个 Mixin 类）：26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 各 **144 项 0 失败**；26.4 / 26.4.1 各 **145 项 0 失败**（`e2e/r67/logs/audit-*.log`）。
- **C2ME 描述符矩阵**（`e2e/r64/audit_c2me_matrix.py`）：7 个 C2ME 构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r67/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**（各 7 个、共 198 断言 0 失败）：26.1 `R62_PROBES_ALL_OK`、26.1.1 `R61_PROBES_ALL_OK`、26.1.2 `R59_PROBES_ALL_OK`、26.2 `R64_262_PROBES_ALL_OK`、26.3 `R57_PROBES_ALL_OK`、26.4.1 与 26.4 `R58_PROBES_ALL_OK`（`e2e/r67/logs/probes-*.log`）。
- **R67 专项探针**：
  - `R67AnvilUpgradeProbe`（Knot + Mixin 真实环境）：0.3.21 **6/6 全过** `R67_ANVIL_UPGRADE_PROBE_ALL_OK`；0.3.20 对照 3 项失败（复现 2.1）。
  - `R67LogicProbe`：**7/7 全过** `R67_LOGIC_PROBE_ALL_OK`（2.7/2.14/2.18）。
- **官方专用服务器 9 场景回归（各 32 检查，0 失败）**：
  - 26.1 无 C2ME `R62_SERVER_ALL_OK`（`e2e/r67/logs/server-26.1.log`）
  - 26.1 同装 C2ME `R63_C2ME_SERVER_ALL_OK`（`e2e/r67/logs/server-26.1-c2me.log`）
  - 26.1.1 `R61_SERVER_ALL_OK`、26.1.2 `R59_SERVER_ALL_OK`、26.3 `R57_SERVER_ALL_OK`、26.4.1 `R58_SERVER_ALL_OK`（`e2e/r67/logs/server-*.log`）
  - 26.2 使用原生 26.2 转换夹具跑同套 9 场景 `R59_SERVER_ALL_OK` 32/32（`e2e/r67/logs/server-26.2.log`）
  - `--recreateRegionFiles` 单独执行于 Cesium 世界：日志 `Refusing to start: --recreateRegionFiles is not supported on a Cesium world`、exit 1（`e2e/r67/logs/recreate-alone.log`）。
- **交付校验**：`finalize_all.py` `FINALIZE_ALL_OK`；`audit_all_final.py` 的 7 目录 `sha256sum -c`、zip 内部校验全部通过；PUBLISHING 保持冻结哈希。

## 4. 本轮复核后未改动的边界项（说明原因）

- **空维度/空玩家库的 Cesium → Anvil MIRROR 删除**：`guardAgainstEmptyCesiumSource` 仍是跨世界总和判定（R66 的设计）。逐库判定会拒绝“玩家在 Cesium 中合法清空某维度后导出到 Anvil”的正常镜像；且所有带 `.converting` 标记的未完成源已被 R66 护栏逐一拒绝。保留并在本节记录。
- **`LMDBInstance.copyTo` 并发 stage TOCTOU**：当前唯一调用是 Compact 的独占未发布实例，单线程无并发 stage；非公开路径的并发写入不属于当前可达场景，未改接口。
- **`MixinServerLevel` 构造器后续抛异常时已打开 DB 的关闭**：涉及构造器包装，集成服失败路径需重启兜底（R66 §4 同类项），本轮未扩大改动面。
- **C2ME `parseRaw` 不拒绝 NBT 尾部多余字节**：`setRawChunkData` 的原始数据来自 C2ME/第三方序列化器，保守不放宽校验以免拒绝合法携带附加尾部的实现；普通路径仍严格（`CompoundTagSerializer.deserialize` 已检查）。
- **`worldHasCesiumData` 仅按 chunks 库存在性判断玩家空库**：保持 R66 对“只有不可读玩家文件的合法转换结果”的可打开性；未收紧以免重新引入无法继续的死锁状态。
- **`KVDatabase.tryStageChange` 同值捷径在封口后仍返回 true**：同值写入不会改变逻辑状态（该值已由 pending/已提交值持有），仅是“写入无需执行”；真正导致状态变化的值在封口后走 `stageChangeRawInternal` 返回 false。

## 5. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.21+26.4.1` | `cesium-26.4` / `mc/26.4` | `f55858d`（0.3.21+26.4）→ `d88ce9c`（0.3.21+26.4.1） |
| 26.4 | `0.3.21+26.4` | `cesium-26.4` / `mc/26.4` | `f55858d` |
| 26.3 | `0.3.21+26.3` | `cesium-26.3` / `mc/26.3` | `6eb4224` |
| 26.2 | `0.3.21+26.2` | `cesium-26.2` / `mc/26.2` | `4325cbf` |
| 26.1.2 | `0.3.21+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `8d35356` |
| 26.1.1 | `0.3.21+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `05cfb84` |
| 26.1 | `0.3.21+26.1` | `cesium-26.1` / `mc/26.1` | `f928fc6` |

## 6. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.21+26.4.1` | 12,479,382 B / `e3ae8bb4aae5594512d0857733af698e867f887797ec18725c4c6b4e6d022e24` | 256,972 B / `5a15eab951ce225d820d5a6b1df0a2cfb931045c525310053692de733b28288d` | `112ec60e887f02341019ee40e7a3ea6239f4110ce748d41583d7feddab993a25` | `c15f00fb0d7d1dc0d85fa320e270cb1d2b9fcf6e1c361b32e68e2175c1a1c774` |
| 26.4 | `0.3.21+26.4` | 12,479,381 B / `40d10b3694c91a46912ceaa481e45bd4c89126c1ff210865ec146a8382e27756` | 256,972 B / `5a15eab951ce225d820d5a6b1df0a2cfb931045c525310053692de733b28288d` | `d1b4cb75fb2dcd67d1c676abb7673d6120be03a4b1e444106d1a6c0a4dd9ab13` | `60375dec4a097a8f7309712e1e53e8ee2f0957a2bb1f8360f7f5def4ff2d01fb` |
| 26.3 | `0.3.21+26.3` | 12,479,339 B / `75d0c6269441e3b9fc5e490147bb6b8c27a06c54a58feabf9123e0bf583da296` | 256,684 B / `30554d34d22e48f942a4e8d986cce14675419712bfe9aaf3997d858b10dc9508` | `e9626067b7d5966b2b802740670480f8fa3747ecc42ecb1a790582736afcf1b3` | `809481539074bd0a498db682bb2658b68e303a7c171a62929b56b8b8b6d7ed85` |
| 26.2 | `0.3.21+26.2` | 12,479,284 B / `7abd4349ca218925cd1e1b73c647a787b5e987a373e6ccc449caf76e13d6b41d` | 256,023 B / `82f5e5a0be6f31c4d522e573ab81840f806cb35178d730c88b66336c4ddde0db` | `e50a20a49900f6298f561f298682418ec88e868b4fa0a9bbfb7cb79c46935abd` | `f93767f7ba7cb2c2c99372827e639bb9a0b5ed6a597248fa45f7bf2b33acf07c` |
| 26.1.2 | `0.3.21+26.1.2` | 12,479,354 B / `cc939551e97e8ff3256c85b198cdb3547e08df75cfbadc3531652ec187e7e9c3` | 256,780 B / `e053c7f4024e909182cf1599392f3d7f485db4cdc9201dbd83990501cdf920b0` | `99a52c3bc82dc26cf0eaacb1b7453b3be6f5a0ac964b740817782db329220492` | `a21b352ee494f116c2ba5452a4859906279dbb09561164a6617ac9f68765008c` |
| 26.1.1 | `0.3.21+26.1.1` | 12,479,352 B / `49cd4f909ff0612fc8060517770683cca1f35bb753dcfe07ea02206a1c09d808` | 256,780 B / `e053c7f4024e909182cf1599392f3d7f485db4cdc9201dbd83990501cdf920b0` | `8f1de1f29031e09d028520c8f185c5b8000a67604aa71378b374e8d5c2246c33` | `f00dceabc45c7d39cf2212630d18709756a5a4c3363dffadd9a42f9e4fdfdea2` |
| 26.1 | `0.3.21+26.1` | 12,479,350 B / `89effa9fd95d50701f66dc145fd845a1b87c02707a6c782456c03d76832f8fea` | 256,780 B / `e053c7f4024e909182cf1599392f3d7f485db4cdc9201dbd83990501cdf920b0` | `8bd0bb4dd62481346e0bd85afcff43fbaf1609771a4cc499156cd3b3132504f9` | `1178ba1a6cb1e5df4da946710a8218126f47a60397a44bb048a11136ace27f1e` |

- 根文档：`USAGE.md` `458773049cc43508a0620d44c69fc0c036046101a294b5f2be9242b6584ef8c4`；`README.md` `cc0869eea1adc251c854ee11b283df5b66483234dca64798f28caf336eb79213`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `535e442b2c2212c61b94f8c40079e6d609f6dcb8099e271ab648feb41e56fea2`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身），zip 内成员与桌面当前文件一致。

## 7. GitHub 与 F 盘备份

- **GitHub**（`daqwq/cesium-fork`，2026-12-30 自动发布）：共 **35 个 Release、140 个附件**（历史 0.3.17/0.3.18/0.3.19/0.3.20 共 28 个全部保留，新建 7 个 `0.3.21` Release 各 4 附件）；0.3.21 的 28 个附件 sha256 digest 与桌面/本地文件全部一致；7 个分支 HEAD 与本地发布仓一致；7 个 0.3.21 标签指向正确提交（`mc/26.4` 双提交 `0.3.21+26.4` / `0.3.21+26.4.1`）；`main` 含 `docs/R67-AUDIT-FIX.md`、`docs/R66-AUDIT-FIX.md`、`USAGE.md`、`CHANGELOG.md`，`MOD-DESCRIPTION.md` 与 `PUBLISHING.md` 为 404（`e2e/r67/logs/verify-github.log`，`VERIFY_GITHUB_OK`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：`tools/sync_f_backup.py` 输出 `F_BACKUP_SYNC_OK`（`e2e/r67/logs/f-backup-sync3.log`）；七个 MC 目录顶层为 `0.3.21+<mc>` 的 8 文件，原 `0.3.20` 已归档为 `<mc>/0.3.20/`（每个 MC 目录现有顶层 + `0.3.17`/`0.3.18`/`0.3.19`/`0.3.20` 共 5 套目录，合计 **35 套目录**）；根 `USAGE.md` 与桌面一致；全部 35 个目录 `sha256sum -c SHA256SUMS.txt` 通过、每套恰好 8 文件且无 `PUBLISHING.md`/`USAGE.md`（`ALL_F_SHA256_OK`、`F_LAYOUT_8_FILES_OK sets= 35`）。
- 同步过程中 123 云盘虚拟盘偶发 `OSError [Errno 22]`（上传队列繁忙时读/写短暂失败），已为 `tools/sync_f_backup.py` 增加读/写/校验重试；另清理两处既有历史残留（`26.2/0.3.17/USAGE.md`、`26.4.1/0.3.18/` 里错放的 3 个 0.3.18+26.4 旧文件）后，所有目录恢复固定 8 文件结构。
