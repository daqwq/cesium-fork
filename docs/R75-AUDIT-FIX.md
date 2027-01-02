# R75：第九轮缺陷复核与 0.3.29 修复报告

日期：2027-01-01
范围：在 R74 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/守卫/导出/界面；B：存储/编解码/配置；C：Mixin/C2ME/生命周期），候选逐条在源码与字节码上复核后修复，覆盖转换完成标记的取消竞态、专用服务器开世界预检的 fail-open catch-all、世界数据检测的符号链接目录枚举、复制失败进度计数、标记/清单删除的父目录 fsync，以及游标读取键时的 LMDB 错误分类；全部修复在六个仓库同步应用。C 路审查未发现新的真实缺陷（已核对生命周期/C2ME/升级器/玩家存储/IOWorker 等）。A-3 与 B-1 为同一问题（`worldHasCesiumData`），合并为一项修复。
版本：七个交付号统一从 `0.3.28+<mc>` 升为 **`0.3.29+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.29+26.4` 与 `0.3.29+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【中：数据安全/标记生命周期】取消在副本体完成后到达（关闭提交或清单持久化期间）仍会在已完整复制的数据库上留下 `.converting` 标记

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`runOnPlayerDataWithContext` / `runOnDimensionWithContext` 的 `completedCleanly` 计算与 `finishConversion` 调用；`finishConversion` 改为接收 `completedCleanly` 快照）。
- **成因**：`completed = !this.cancelled() && !this.failed();` 在 try-with-resources 的副本体之后、目标数据库 `close()`（最终提交/刷盘）之前采样。若用户在此之后的关闭提交期间（或清单持久化、标记清除之前的窗口）点击取消/ESC，`completed` 与 `completedCleanly` 仍为 true（副本完整、关闭干净、清单按完成写出），但 `finishConversion(dbFile)` 又重读了一次 `this.cancelled()` 并直接返回，`.converting` 标记留在了一个已完整提交的健康数据库上。
- **影响**：下次打开被 `IN_PROGRESS` 拒绝；再次执行 "Anvil → Cesium" 时 `isFinishedConversion` 因标记存在返回 false，`fillRestriction = null`，转入整库 `FILL_MISSING`——把转换完成后在游戏里删除的区块/实体/POI/玩家记录从旧 Anvil 快照重新导入（正是 R72 §1.1 修复的“已删除记录复活”问题）。
- **修改**：两个阶段在 try 外声明 `boolean completedCleanly = false;`，在 finally 中赋 `completedCleanly = completed && phaseFailure == null;`（关闭抛异常会设置 `phaseFailure`，清理失败也会设置），阶段末尾调用 `finishConversion(dbFile, completedCleanly)`；`finishConversion(Path, boolean)` 改为 `if (!completedCleanly || this.failed() || !this.running.get()) return;` 再 `CesiumMod.markConversionFinished(dbFile)`，不再重读 `cancelled()`。复制期间取消、关闭失败、清单清理失败仍保持标记；取消发生在干净复制/关闭之后不再留下标记。
- **验证**：`R75LogicProbe`（对 0.3.28 对照失败：2 参数方法不存在）：存在 `finishConversion(Path, boolean)`；`cancelRequested=true` 且 `completedCleanly=true`、`running=true` 时标记被删除；`completedCleanly=false` 时标记保留。既有 R72/R73 标记/重试探针与七版探针全部回归通过。

### 1.2 【中低：专用服务器预检 fail-open】`cesium$refuseUnopenableWorld` 的 catch-all 把严格守卫抛出的不可读错误吞成“继续”，启动后由服务器线程崩溃并退出码 0

- **位置**：`mixin/convert_server/MixinMain.java`（`cesium$refuseUnopenableWorld` 的 `catch (Throwable)`；新增 `UncheckedIOException`/`IllegalStateException` 分支与 import）。
- **成因**：R74 §1.1 已让客户端预检 `clientRefusalComponent` 对 `UncheckedIOException`（`FileHelper.existsStrict` 属性读取失败）与 `IllegalStateException`（`committedRecordsState` 的只读检查 `env.close()` 失败）返回拒绝界面；但专用服务器的对应预检 `cesium$refuseUnopenableWorld` → `cesium$firstOpenRefusal` → `CesiumMod.normalOpenRefusal` → `openRefusal` 会抛出同样两类异常，外层 `catch (Throwable)` 仍按“无法判定 → 继续”返回。`auto_convert=false`（或配置读取失败）时，随后原版构造 `ServerLevel` → `openDBLocked` 在服务器线程再次抛出，变成 "Encountered an unexpected exception" + crash report，退出状态 0，而不是一行清晰的 `Refusing to start the server` + exit 1。
- **修改**：在 catch-all 前新增两个分支：`UncheckedIOException` 与 `IllegalStateException` 记录 error 并 `throw cesium$exitAfterRefusal("Could not inspect the world data for the Cesium open guard; refusing to start the server: " + message)` / `"Could not inspect the world database ..."`；其余与本问题无关的 `Throwable`（如 level stem 损坏）仍按原逻辑返回继续。import `java.io.UncheckedIOException`。
- **验证**：代码/字节码路径核对（`cesium$firstOpenRefusal` 的两个调用点与异常产生点）；`R75_RECREATE_ALL_OK`、七版探针、四组服务端 E2E 正常启动/停止回归通过。故障注入路径（不可读目录/属性）按代码复核。

### 1.3 【低中：守卫误判/数据复活风险】`worldHasCesiumData` 用不跟随符号链接的 `Files.walk`，symlink 的 dimensions/命名空间/维度目录被枚举为空

- **位置**：`CesiumMod.java`（`worldHasCesiumData` 的 `Files.walk(dimensions, MAX_DIMENSION_DEPTH)`；import `java.nio.file.FileVisitOption`）。
- **成因**：`Files.walk` 不带 `FOLLOW_LINKS` 时以 `NOFOLLOW_LINKS` 读取根/子目录：若 `dimensions` 根、`dimensions/<ns>` 命名空间或维度目录是符号链接（Linux/macOS 服务器常把维度数据移到大磁盘后建 symlink），walk 只产出链接本身、不进入目录；`isRegularFileStrict`（跟随链接）把链接判为非普通文件过滤掉，`worldHasCesiumData` 返回 false。Windows junction 不是 symbolic link，不受此问题影响（与 R74 §1.7 同一机制）。
- **影响**：
  1. `openRefusal` 的玩家库豁免（`"players".equals(dbName) && worldHasCesiumData(parent)`）失效：转换后 `players.db` 为空且残留玩家 `.dat`/无法读取玩家的合法场景被 `EMPTY_LEFTOVER` 拒绝，世界无法打开；`worldNeedsConversion` 保持 true，auto_convert 每次启动重跑玩家阶段。
  2. `MixinPlayerDataStorage.isBackupNewerThanDatabase` 用 `!worldHasCesiumData(...)` 决定是否接受 `.dat_old` 备份：误判为“未转换”后可能在已转换世界用旧备份复活旧玩家数据。
- **修改**：改为 `Files.walk(dimensions, MAX_DIMENSION_DEPTH, FileVisitOption.FOLLOW_LINKS)`。符号链接环/遍历失败抛出的 `FileSystemLoopException`/`UncheckedIOException` 由原 `catch (IOException | UncheckedIOException | DirectoryIteratorException)` 捕获并返回 true（“假定已转换”，对两个调用点都是保守方向）。
- **验证**：`R75LogicProbe`：普通维度 `chunks.db` → true；带 `.converting` 标记 → false；无库 → false。真实符号链接检查在当前 Windows 账户（无 SeCreateSymbolicLinkPrivilege）创建失败被跳过（日志 `skip A-3 symlink check: FileSystemException`），符号链接语义按 JDK `FileTreeWalker`/`Files.walk` 文档与源码复核；Linux/macOS 上探针会自动执行 symlink 断言。

### 1.4 【低：进度/界面】`copyBetween` 的 `whenComplete` 对失败的复制也递增 `currentElement`

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`copyBetween` 的 `.whenComplete(...)`）。
- **成因**：`CompletableFuture.whenComplete` 在 future 异常完成时同样运行，原 lambda 无条件 `currentElement.incrementAndGet()`。某条记录复制失败时 `allOf(...).join()` 会抛出并中止任务，但计数器已把失败的那条算成“已处理”；失败界面（`CesiumWorkScreen` 的“已中止（%s / %s）”）显示比实际成功复制多 1 的数值，与 `DatabaseCompact` 只在成功时计数的语义不一致，也不利于支持诊断。
- **修改**：改为 `if (throwable == null) this.currentElement.incrementAndGet();`；失败仍由 `join()` 原样向上传播（保留不吞异常的 NOTE）。
- **验证**：`R75LogicProbe` 用动态代理 `IWorldStorage` 注入 `copyTo` 异常：`join()` 抛出，`currentElement` 保持预置值 7（对 0.3.28 对照失败：变为 8）。既有转换探针/服务端 E2E 正常路径计数回归通过。

### 1.5 【中低：断电耐久性】`markConversionFinished` 与 `writeSkippedManifest` 空清单删除后未 fsync 父目录

- **位置**：`CesiumMod.markConversionFinished`；`DatabaseConvert.writeSkippedManifest` 的 `entries.isEmpty()` 分支。
- **成因**：本模组所有原子替换/标记写入/压实替换（`markConversionStarted`、`writeSkippedManifest` 移动路径、`FileHelper.atomicReplace`、`writeAtomically`、配置 move）都在改名后对父目录做 best-effort `FileChannel.open(parent, READ).force(true)`，唯独 `markConversionFinished` 只 `Files.deleteIfExists(marker)`、空清单分支只 `Files.deleteIfExists(manifest)`。目录项删除同样需要 fsync 才能保证掉电后不“复活”：
  - `.converting` 标记在成功转换后掉电复活 → 下次启动 `IN_PROGRESS` 拒绝；用户按提示续转时因为标记存在 `isFinishedConversion=false`，走整库 `FILL_MISSING`，把游戏中已删除记录从旧 Anvil 快照复活（同 1.1 影响）。
  - 旧 `.skipped` 清单在合并清空后掉电复活 → 旧条目再次被当作需重试/保护键。
- **修改**：两处都在 `Files.deleteIfExists(...)` 返回 true 后对 parent 做 best-effort `FileChannel.open(parent, StandardOpenOption.READ).force(true)`（`IOException | RuntimeException` 静默忽略，Windows 不能打开目录通道）；删除失败仍按原异常路径处理（`markConversionFinished` 抛 `IllegalStateException`，清单写入抛给调用方）。
- **验证**：`R75LogicProbe` 验证 `markConversionFinished` 删除标记、`writeSkippedManifest(empty)` 删除清单、非空清单仍写出；fsync 本身为 best-effort 语义（同 R74 A-6），按代码/字节码复核。既有转换/清单探针回归通过。

### 1.6 【低：错误分类】`SerializingCursor` 的 `cursor.key()/first()/next()` LMDB 层失败仍以原始 `LmdbException` 逃逸（且 `rawKey == null` 时异常消息路径 NPE）

- **位置**：`common/lmdb/SerializingCursor.java`（构造器的 `cursor.first()`、`next()` 的 `cursor.key()`/`cursor.next()`；`rawKey` 判空）。
- **成因**：R74 只把 `serializer.deserialize(rawKey)` 包成 `CorruptDataException`，`cursor.key()`、构造器 `cursor.first()` 与 `cursor.next()` 在 try 之外。损坏的 LMDB 页/记录使 LMDB 层抛 `LmdbException` 时，调用方（`collectKeys`、升级器 `cesium$getChunks`）只再包成泛化的 `Could not iterate on cursor.`，无法按 R72 起使用的“损坏数据”语义分类/隔离；另外若 `cursor.key()` 返回 `null`，`serializer.deserialize(null)` 抛出的 NPE 在 catch 里构造消息时又求值 `rawKey.length`，变成另一个裸 NPE。
- **修改**：
  - 构造器 `cursor.first()` 包 try/catch RuntimeException → `CorruptDataException("LMDB could not position a stored key cursor (...)", e)`（`KVDatabase.getIterator` 的 catch 会负责关闭 cursor/txn/释放读锁并重抛）。
  - `next()`：`cursor.key()` 包 try/catch → `CorruptDataException("LMDB could not read a stored key (...)", e)`；`rawKey == null` 时抛出 `IllegalArgumentException("the cursor returned no key")` 由下方 catch 统一包为 `CorruptDataException`（消息长度安全处理 `rawKey == null ? 0 : rawKey.length`）；`cursor.next()` 包 try/catch → `CorruptDataException("LMDB could not advance a stored key cursor (...)", e)`。正常键的错误消息保持 R74 的 `A stored key could not be decoded (N byte(s): ...)` 不变。
- **验证**：R74 损坏短键探针继续通过（`A stored key could not be decoded` 路径）；`LmdbException` 分类路径与 `rawKey == null` 路径因 `org.lmdbjava.Cursor` 是 final 类、无头环境无法构造损坏原生游标，按代码/字节码复核；七版探针与升级器 Knot 探针正常迭代路径回归通过。

### 1.7 复核后未改/已知项

- **C 路审查**（Mixin 目标/注入顺序/生命周期、C2ME 兼容、`ServerLevelLifecycle`/`PlayerDatabaseHolder`、`mixin/core/*`、`mixin/compat/*`、IOWorker hooks、accessors、世界升级器、`MixinMain`）：逐项核对源码与 26.4.1 / 26.1–26.3 字节码，未发现新的真实缺陷；已知 deferred 项 C-2（C2ME 手动关闭 `rewrites.chunkio` 保留 `chunk-serializer` 的 raw 路径绕过 Cesium）机制仍存在，维持 deferred（配置规避：同时启用 `rewrites.chunkio` 或关闭 chunk serializer）。
- **R74 §1.14 每区块 `FileToUpgrade` 的观察（非缺陷）**：大世界升级时对象数从区域数放大到区块数量级（每区块约 32–48 字节对象），是正确性修复的已知代价，无更小代价的等价修复。
- **其余复核**：`worldHasCesiumData` 的 `isUnconvertedDimension` 已是未使用私有方法（无运行时影响）；`hasCompletedSkippedManifest` 与 `readSkippedManifest` 清单语法一致；`openRefusal`/`DatabaseConvert` 生命周期、`LMDBInstance`/`KVDatabase`/`ZSTDCompressor`/`CesiumConfig`/`FileHelper`/`AnvilWorldStorage`/`DatabaseCompact`/`MaintenanceGuard` 等按三路审查清单核对无新问题。

## 2. 验证结果（0.3.29）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4（真实 26.4 官方服务端字节码 + 26.4.1 merged 补客户端类）**142 项 0 失败**、26.4.1 **142 项 0 失败**（`e2e/r75/logs/audit-*.log`，`R75_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r75/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r75/logs/probes-*.out`）。
- **逻辑探针**：R69LogicProbe **26/26**、R70LogicProbe **11/11**、R71LogicProbe **9/9**、R72LogicProbe **35/35**、R73LogicProbe **32/32**、R74LogicProbe **18/18**、R75LogicProbe **11/11** `R75_LOGIC_PROBES_ALL_OK`（`e2e/r75/logs/logic-probes.out`；同一 R75 探针在 0.3.28 上运行 2 项失败，见 `probe-R75LogicProbe-against-0328.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、`R72RegionGuardProbe` **17/17**、`R73RawHeaderProbe` **3/3**（`e2e/r75/logs/knot-probes.out`，`R75_KNOT_PROBES_ALL_OK`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **15/15** `R75_RECREATE_ALL_OK`（`e2e/r75/logs/recreate-order.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r75/logs/server-*.log`，`R75_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r75/logs/c2me-raw.out`）。
- **行尾**：`e2e/r75/check_eol_vs_r74.py` 对比 0.3.28 sources.jar：全部 Java 文件行尾风格保持不变（`R75_EOL_PRESERVED_OK`）。
- **交付**：`update_delivery_0329.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.29+26.4.1` | `cesium-26.4` / `mc/26.4` | `d3f53e8`（0.3.29+26.4）→ `151cf4f`（0.3.29+26.4.1） |
| 26.4 | `0.3.29+26.4` | `cesium-26.4` / `mc/26.4` | `d3f53e8` |
| 26.3 | `0.3.29+26.3` | `cesium-26.3` / `mc/26.3` | `b9d6d50` |
| 26.2 | `0.3.29+26.2` | `cesium-26.2` / `mc/26.2` | `ddeeb88` |
| 26.1.2 | `0.3.29+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `5ca28aa` |
| 26.1.1 | `0.3.29+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `7d4b377` |
| 26.1 | `0.3.29+26.1` | `cesium-26.1` / `mc/26.1` | `d29f2c9` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.29+26.4.1` | 12,510,148 B / `d4bb4e89f16da8e24ec100b678d96703b880f6f2bef9f3adc2bb3e4d385d3177` | 285,750 B / `6b482c00cda17c08a28d7687947e9a50a301e8b3711ba5a8f5ad15647bdce1c6` | `a85b44e49f5ef7ef86bb4c35fa1465a00bc6827795c5ab9bbdab8f9db73e0049` | `f358241b29697834e3e2415af9e32d28d36174f0cac9c8194c60ea4d3a714333` |
| 26.4 | `0.3.29+26.4` | 12,510,147 B / `f6a6ec6a91158448a8a84d1be3164244c7d81d151aa42cb283a49c43bf46e52c` | 285,750 B / `6b482c00cda17c08a28d7687947e9a50a301e8b3711ba5a8f5ad15647bdce1c6` | `ef2c5a49ae684e30bad9bf1cc6afa80169979bfcf58083ba64e0bf6e8303937a` | `bb28ea0c63662dfec34b6946e45afe45f6e4a916140f2f783fd0b2ad4e0da6a9` |
| 26.3 | `0.3.29+26.3` | 12,510,109 B / `0a9b390c459bc7e0e3cd42d7fdee4a455fbc7fc1e23f9fcd2f3c9ea1709f5a49` | 285,471 B / `d9690e2ed0d8be5b27cb0b671b8b50adaa024124d4ad82852a6ccf3eb26fdb94` | `4018adea81b69f0711ff7cf42b7b658497885a0e3c26220ba59171740aabab4e` | `5a5c223d7973f96d0c21abcf91d76f915842e4fb5b797125c91a894932433d88` |
| 26.2 | `0.3.29+26.2` | 12,510,066 B / `bc56cc34cbf9e5ea4cd5eae61742a01b1d8581a5a473051352a1e845cb90674f` | 284,821 B / `a3014b294bc31eb08e207edfe3ca87e05285d860a71b37a773cd5f8dfaa97eb0` | `15000488a60046a223119e23eb0917eaf9c94a4813573b739888d8d3262876fb` | `8727883b911b43aa518c6e1b87812e03dd7fc80df7ffca13aec8bdbf85773d99` |
| 26.1.2 | `0.3.29+26.1.2` | 12,510,134 B / `a8466d13cf994998b3b1536f1f2bce792c29bb10f669d165fbeb22db4a609143` | 285,701 B / `6417b4017df7ab55638d221ddb11e725952fc39d1b7004436345ecad1d3c037d` | `a56cb7b9c8b41963292099a14a2734d320438ad399bdc6c7f70d6981a8614915` | `8eae4660f1ba86c5a9ac2eeeb0b3f90c8addf90a400daa4eb4edd7ceceeb55f4` |
| 26.1.1 | `0.3.29+26.1.1` | 12,510,133 B / `20588fb1e8bd096efef9e082f0a1be3efdcf36c4a0269adaabc6a6b8e824a501` | 285,701 B / `6417b4017df7ab55638d221ddb11e725952fc39d1b7004436345ecad1d3c037d` | `bb1fef978dbf0a803523dd06702a9d63b9580bf56b61dfabeffe9bb9afcf9e55` | `b135e42f6d9fbc614f24ecc40e793c606c71844dcfd40df770ab8cb392281013` |
| 26.1 | `0.3.29+26.1` | 12,510,130 B / `ac1cb2b58772768e948269ff026ab30dc02c15a7fd91487733952af1e5770d7b` | 285,701 B / `6417b4017df7ab55638d221ddb11e725952fc39d1b7004436345ecad1d3c037d` | `57a2ab062094fcebd2926c5428f1f9e4a1eebf8b5ec2f38cd24fec26eead80ec` | `1904e02949bb489f5ae10fc7dd249bb4d36bd90520c280953e5a24f5f067e384` |

- 根文档：`USAGE.md` 47,049 B `8af7315810ce053b0acfc5be36c13352184844662181b2862603679b96c93963`；`README.md` 32,727 B `7ab38c0b28c8e74cf79f5de5a7eda8b5ec6cd177ffc60c74d4efa5e917adf330`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `43423f5ad68d83c70dea9703e0416bd25d099b9b07641a9eff97517b992cfdbd`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.29 七版（`e2e/r75/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.28` 的 84 个 Release / 336 个附件全部保留，合计 **91 个 Release / 364 个附件**。`e2e/r75/verify_github.py` 复核 91/364、0.3.29 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R75-AUDIT-FIX.md`（及 R67–R74）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r75/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.29+<mc>`（8 文件），原 `0.3.28` 归档为 `<mc>/0.3.28/`；每 MC 顶层 + `0.3.17/`–`0.3.28/` 十二个归档 = 13 套，合计 **91 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r75/verify_f_final.py` 逐字节核对根 USAGE + 91×8 共 **729 项 0 不一致**（`0.3.23`–`0.3.28` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r75/check_f_sha256sum.py` 91/91 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r75/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r75/logs/f-backup-sync.log`）。
- **本轮同步情况**：本次 7 个 `0.3.28` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
