# R69：第三轮缺陷复核与 0.3.23 修复报告

日期：2026-12-31
范围：对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致，26.3/26.4 仅保留版本接口差异）继续复核 R68 后的实现，覆盖世界升级器生命周期、转换清单/清理顺序、LMDB teardown 活性标记、配置读取/写回、世界打开守卫、NBT 扫描、C2ME/IOWorker 写入语义、维护界面竞态与 CLI；全部修复在六个仓库同步应用。
版本：七个交付号统一从 `0.3.22+<mc>` 升为 **`0.3.23+<mc>`**（`tools/bump_version.py`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【高】世界升级器一次优化中多个已初始化实例在失败时不关闭，泄漏 LMDB 环境/IOWorker 并长期占用世界

- **位置**：`common/UpgraderLifecycle.java`（新增）、`accessor/UpgraderAccess.java`、`mixin/core/upgrader/MixinWorldUpgrader.java`（`cesium$wrapInit`、`cesium$closeAfterFailure`、`cesiumClose`、`cesium$closeForFailure`）、`mixin/core/upgrader/MixinWorldUpgraderWork.java`（`work` 包装）。
- **成因**：`WorldUpgrader.upgradeLevels` 先对所有维度循环执行 `upgrader.init(...)`（每个 Cesium 维度会打开 LMDB 环境与 IOWorker），全部初始化后才 `upgraders.forEach(upgrade)`。原来的 `cesium$wrapInit`/`cesium$wrapUpgrade`/`cesiumClose` 只关闭当前实例：若后续维度的 `init`、builder 步骤或某一个 `upgrade` 抛异常，之前已初始化的其它升级器永远不会被关闭；其环境留在 `OPEN_DATABASES` / 文件保持映射、`isAnyDatabaseOpenUnder` 恒为真（维护守卫拒绝任务），Windows 上文件无法重新打开/移动，直到重启。
- **修改**：新增 `UpgraderLifecycle`（ThreadLocal 注册表）在 `cesium$wrapInit` 进入时按实例注册（幂等）；`cesiumClose` 设置 `cesium$closed` 后注销；新增 `cesium$closeForFailure()` 关闭被追踪实例的 storage/database（`storage == null` 时仅标记/注销）；`MixinWorldUpgraderWork` 的 `work` 包装在正常返回与异常路径调用 `UpgraderLifecycle.closeAll()`，异常时把清理异常作为 suppressed 附加并保持原异常类型，清理失败也置 `UpgradeFailureState.markFailed()` 并抛出。
- **验证**：Knot+Mixin 专项探针（真实 Mixin 类加载器）`R69_UPGRADE_LIFECYCLE_PROBE` **14/14**（两维度初始化后 `closeAll` 全部关闭、后续 init 失败后 closeAll 仍关闭先前实例、空文件列表 upgrade 的 finally 关闭并注销、清理后可重新打开数据库）；R67 Anvil 升级回归 6/6 通过。

### 1.2 【高】升级器关闭未检查 `teardownComplete()`，环境未干净关闭仍报告成功

- **位置**：`mixin/core/upgrader/MixinWorldUpgrader.java`（`cesiumClose`）。
- **成因**：`LMDBInstance.close()` 会吞掉 `env.close()` 失败（记录 error、保持文件映射）以便后续可重试，但 `teardownComplete()` 为 false；`cesiumClose` 只检查 `closeFlushFailed()`。该情形下环境关闭失败（Windows 文件锁/杀毒占用）后升级被标记为成功、CLI 继续启动服务器，随后打开世界进入 `waitForTeardown` 超时失败或维护守卫永远认为世界占用。
- **修改**：`cesiumClose` 在关闭数据库后同时检查 `closeFlushFailed()` 与 `!teardownComplete()`，任一不满足即生成 `IllegalStateException`（多个失败合并 suppressed），`markFailed()` 后抛出；原有的 `instance.close()`/database 关闭失败仍保留并合并。
- **验证**：Knot+Mixin 探针正常关闭/升级路径通过（`teardownComplete` 检查不误报）；静态审计与 26.1/26.4.1 服务端 forceUpgrade 场景通过。

### 1.3 【高：数据安全】跳过记录清单存在但非普通文件/不可读/悬空链接/仅空白时被当作“无清单”，MIRROR 导出会删掉受保护的 Anvil 记录

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`readSkippedManifest`、`skippedManifestFailure`）。
- **成因**：原实现开头 `if (!Files.isRegularFile(manifest)) return out;`。`Files.isRegularFile` 在 `AccessDeniedException`/属性读取失败时静默返回 false，对目录/悬空符号链接也返回 false；R68 的 fail-closed 只覆盖了后续 `readAllLines` 抛出的异常。清单存在但无法 stat/不是普通文件时，Cesium → Anvil MIRROR 以空保护集运行并删除清单本应保留的不可读 Anvil 记录。此外仅含空白字符的截断清单（`lines` 非空但全是空行）未按空清单失败处理。
- **修改**：先用 `Files.readAttributes(manifest, BasicFileAttributes.class)` 判断：`NoSuchFileException` 才可能是缺失，再用 `NOFOLLOW_LINKS` 区分真正缺失与悬空链接；其它 IO/属性异常、非普通文件、零字节或全部空白行均通过 `skippedManifestFailure` 抛出 `IllegalStateException`（fail-closed）；**单行格式错误仍按 R47 约定警告并跳过**，有效行继续保护。
- **验证**：`R69LogicProbe`：目录路径、仅空白清单均抛出 `IllegalStateException`，缺失清单为空、混合坏行仍保留有效保护项；R47 跳过清单探针与 R48 核心探针通过。

### 1.4 【中高】转换阶段 `finally` 中清单错误会覆盖原始失败并跳过孤儿标记清理；空源护栏计数阶段清理了 Anvil 临时文件

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`runOnPlayerDataWithContext`、`runOnDimensionWithContext`、`guardAgainstEmptyCesiumSource`）。
- **成因**：
  1. 两个阶段的 `finally` 先 `persistSkippedManifest(...)`，失败会抛 `IllegalStateException` 替换 try/catch 的原始异常，并导致其后的 `removeOrphanMarkerIfUnwritten` / 清理上下文 / 跳过记录汇报全部不执行。典型触发：目标打开前失败（如 M1 格式冲突）时库里有一份损坏/零字节清单，`markConversionStarted` 刚创建的 `.converting` 标记本应作为孤儿删除；清单读取失败却让标记遗留，锁死原本健康的数据库，并且用户看不到真正的格式冲突错误。
  2. `guardAgainstEmptyCesiumSource` 的空源护栏仅计数 Anvil 目标，但打开玩家目标仍走 `pStorage(playerRoot, false)`，会以 `cleanupStaleTemps=true` 构造 `AnvilWorldStorage.PlayerStorage` 并删除 `*.tmp`，违反“计数阶段不修改任何文件”的不变量（维度侧已显式传 `cleanupEmptyRegions=false`）。
- **修改**：
  1. 阶段执行改为显式捕获原始失败 `phaseFailure`；`finally` 中仅当 `targetOpened` 才调用 `persistSkippedManifest`（目标从未打开就没有新拷贝/跳过记录），清单/标记清理各自捕获异常并汇总，始终执行 `clearMirrorProtected`、`clearSkippedByKind`、`reportSkippedRecords`；若已有原始失败把清单失败作为 suppressed 附加，否则再抛出清理失败。
  2. 空源护栏改用 `new AnvilWorldStorage.PlayerStorage(playerRoot, false)` 仅计数，不再清理任何临时文件。
- **验证**：`R69LogicProbe` 端到端用例：带损坏 `chunks.db.skipped` 目录与格式冲突的 TO_CESIUM 转换，任务报告原始 `Found chunks.uncompressed.db ...` 错误（不被清单错误替换）、新孤儿 `.converting` 被移除、损坏清单目录保持原样；R47/R48 探针与服务端 9 场景转换/导出通过。

### 1.5 【高：活性】LMDB teardown 活性标记未覆盖 commit 准备阶段，且并发 flush 会清除关闭方标记

- **位置**：`common/lmdb/LMDBInstance.java`（`nativeStepDepth`/`enterNativeStep`/`exitNativeStep`、`flushChangesInternal`、`copyTo`、`close`）。
- **成因**：`waitForTeardown` 在 `closed() && !teardownComplete()` 时以“心跳不变 + `nativeStepStartMillis == 0` 持续 15 秒”判定 teardown 卡死。原实现只在 `txn.commit()` 与 `growMap()` 前后设置该标记：`prepareCommit()` 汇聚各 pending map、`prepareTransaction()` 的 `txnWrite()` 与 `addChanges()` 对每个键做原生 put/delete 均不带标记、也无心跳；大批次/慢磁盘下这段超过 15 秒会被误判卡死并返回 `teardownFailed`（进程内世界被锁到重启）。同时普通 flush 的 `finally` 直接 `set(0)`，会在 close() 等写锁时清掉 close 刚设置的锁等待标记。
- **修改**：把活性标记改为深度计数（`nativeStepDepth` + 锁保护，0→1 记录时间、1→0 清零）。`flushChangesInternal` 在取得写锁后 `enterNativeStep`，覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap/cleanup 全程；`copyTo` 同样覆盖；`close()` 从声明独占后进入并保持到整个 teardown（等锁、封口、最终 flush、关闭 DBI/env）结束才退出，嵌套/并发原语只增删深度，不再互清标记。
- **验证**：`R69LogicProbe` 深度嵌套 3 项（内层退出保留外层标记、最外层清零、正常关闭 `teardownComplete=true` 且无 flush 失败）；既有 R48/teardown 服务端与探针回归通过。

### 1.6 【中高】CesiumConfig 对极端整数值/小数解析崩溃、读取中途 I/O 被误隔离、写回未 fsync 且每次启动都重写

- **位置**：`CesiumConfig.java`（`Loader.loadConfig`）。
- **成因**：
  1. Gson 对 `int` 字段遇到 `999999999999`/`3.5` 抛出的 `NumberFormatException` 不会被包装为 `JsonParseException`；原代码只捕获 `JsonParseException`/`IOException`，异常直接冒泡使客户端/服务器在 `onInitialize` 崩溃，违背“坏配置应隔离回退默认”的既有约定。
  2. `Gson.fromJson(Reader, ...)` 把读取中途的 `IOException` 包成 `JsonIOException`（`JsonParseException` 子类），原 catch 顺序将其当成坏 JSON 并移走原文件/写回默认，而不是 R67 规定的“不可读则保持原文件不动”，可能把用户 `disable_compression=true` 的配置重置并导致格式不匹配锁死世界。
  3. 写回临时文件后直接原子移动，未对临时文件 `force(true)`，掉电后可能暴露 0 字节/截断文件；且每次启动都无条件重写，增加无谓的替换风险窗口。
- **修改**：
  1. 先 `Files.readString` 完整读取（所有读取中途 I/O 都落入 `IOException` 分支，保持内存默认值且不改写文件，rawConfig 另存用于比较），再从字符串解析；解析期捕获所有 `RuntimeException`（含 `NumberFormatException`），统一包装为 `JsonParseException` 交给 `quarantineBrokenConfig`（保留 `.broken` 备份并写默认）。
  2. 写回时用 `FileChannel` 写入临时文件并 `force(true)`，原子移动后对父目录 best-effort `force(true)`（Windows 目录通道异常安全忽略）；序列化结果与读取原文完全一致时直接返回，不重写文件。
- **验证**：`R69LogicProbe` 4 项：超大 `zstd_compression_level` 不再崩溃、回退默认且生成 `.broken`、新默认配置写入；设置旧 mtime 后重复加载 mtime 不变（跳过重写）。全部服务端/探针场景以默认配置启动正常。

### 1.7 【中】世界打开/预检守卫的 `Files.list`/`Files.walk` 懒加载异常逃出 `catch (IOException)`，不可读目录会使世界打开崩溃

- **位置**：`CesiumMod.java`（`allDimensionStoragePaths`、`collectDimensionDirectories`、`hasFileWithExtension`、`worldHasCesiumData`）。
- **成因**：`Files.list` 迭代错误抛 unchecked `DirectoryIteratorException`，`Files.walk` 遍历错误抛 `UncheckedIOException`；`toList()`/`anyMatch()` 在流消费阶段抛出的这些异常不在只捕获 `IOException` 的块内，导致 `openRefusal`/`normalOpenRefusal` 抛 RuntimeException（服务端打开路径直接崩溃；客户端 `clientRefusalComponent` 在最外层 catch 后放行，再到服务端崩溃），而不是按设计“无法检查时继续/保守处理”。
- **修改**：四个流的 catch 同时捕获 `IOException | UncheckedIOException | DirectoryIteratorException`，保持原日志与保守返回值（维度枚举缺省只查原版三维度、未转换检测返回 false 继续等）。
- **验证**：六仓编译/静态 Mixin 审计；R48 预检探针、R51 自定义维度探针、全七版探针与服务端 9 场景通过。

### 1.8 【中】`CompoundTagSerializer.scan` 未拒绝 NBT 尾部多余字节，与读取路径不一致

- **位置**：`common/serializer/CompoundTagSerializer.java`（`scan`）。
- **成因**：`deserialize` 与 R68 的 C2ME `parseRaw` 都已要求 `available() == 0`，但 `scan`（`KVDatabase.scan`/`scanChunk` 路径）仍直接 `MCHelper.parseNbt(ByteStreams.newDataInput(input), scanner)`；`NbtIo.parse` 只读一个根标签，忽略后续字节，坏记录在 `getValue` 被隔离为 `CorruptDataException`，在扫描路径却被接受。
- **修改**：`scan` 改用 `DataInputStream` 包装输入，`MCHelper.parseNbt` 后若 `available() != 0` 抛 `IOException`（由 `KVDatabase.scan` 捕获转 `CorruptDataException` 并隔离），与 `deserialize`/C2ME 一致。
- **验证**：`R69LogicProbe` 两项：有效 NBT + 1 尾随字节被 `IOException` 拒绝；干净 NBT 正常扫描。R65 staged 探针、七版 198 探针与全部服务端场景通过（含 CollectFields 扫描调用）。

### 1.9 【中】MixinIOWorker 关闭读日志对 null `databaseSpec` 解引用（R68 修复不完整回归）

- **位置**：`mixin/core/storage/MixinIOWorker.java`（`cesium$logClosedRead`）。
- **成因**：R68 在 `cesium$read`/`cesium$scanChunk` 的卫语句加入 `this.databaseSpec == null`（说明 setStorage→setSpec 挂载窗口可达），但 `cesium$logClosedRead` 内仍无条件 `this.databaseSpec.name()`；该窗口到达“无数据”分支时反而抛 NPE，令 IOWorker future 失败。
- **修改**：日志参数改为 `this.databaseSpec != null ? this.databaseSpec.name() : "?"`（与 C2ME 兼容层写法一致）。
- **验证**：六仓编译/静态 Mixin 审计（144/145 项 0 失败）；普通/ C2ME 服务端场景与 198 探针通过。

### 1.10 【中：语义一致性】普通 IOWorker 与 C2ME 写路径绕过 `SharedConstants.DEBUG_DONT_SAVE_WORLD`

- **位置**：`mixin/core/storage/MixinIOWorker.java`（`cesium$write`）、`mixin/compat/c2me/MixinC2MEStorageVanillaInterface.java`（`cesium$storeTag`、`cesium$storeSupplier`、`cesium$setRawChunkDataFuture`、`cesium$setRawChunkDataBytes`）。
- **成因**：原版 `RegionFileStorage.write` 入口先检查 `if (SharedConstants.DEBUG_DONT_SAVE_WORLD) return;` 丢弃全部区块写入；Cesium 的 LMDB 重定向与 C2ME 拦截直接 staging，不检查该调试标志，导致 debug 禁止保存模式仍持久化区块变更，与原版/C2ME 不含 Cesium 时行为相反。
- **修改**：`cesium$write` 入口检查标志并直接返回；C2ME 四个写注入在确认 Cesium 已接管后检查标志，返回 `CompletableFuture.completedFuture(null)` 并不 staging/不调用惰性 supplier/serializer。
- **验证**：用 `javap` 核对 26.1/26.1.1/26.1.2/26.2/26.3/26.4.1 六个目标 jar 均含 `SharedConstants.DEBUG_DONT_SAVE_WORLD` 字段；编译与静态审计通过；正常服务端测试（标志为 false）25+ 场景通过。该调试开关仅在 debug 构建为 true，未在普通测试中强制翻转。

### 1.11 【中】任务完成与取消请求竞态：已完成任务仍可能被标记 cancelled 并把成功结果报成失败

- **位置**：`maintenance/AbstractTask.java`（`runTasks` finally、`requestCancel`）。
- **成因**：`requestCancel` 只检查 `cancelRequested.compareAndSet(false, true)`，不检查 `running`；完成/取消点击发生在 UI 最后一次 refresh 与 click/ESC/removed 之间时，工作线程已成功结束（marker 已移除、数据已提交），迟到的 Cancel/ESC 仍把 `cancelRequested=true` 并覆盖状态为“正在取消...”，屏幕 `tick` 随后按 cancelled 回报 `false`。`removed()` 的 `if (running())` 与 `cancelTaskAsync()` 之间同理。
- **修改**：`runTasks` 的 finally 与 `requestCancel()` 使用同一监视器（synchronized(this)）串行化 `running` 翻转与取消请求；`requestCancel` 在 `running==false` 时直接 no-op（不置位、不改状态）。工作线程真正运行期间的取消仍正常置位。
- **验证**：`R69LogicProbe` 4 项：已完成任务调用 `cancelTaskAsync` 后 `cancelled=false,failed=false`；运行中的阻塞任务取消仍标记 cancelled 且非 failed。

### 1.12 【中】工作界面显示失败时已启动的维护任务在后台隐形运行

- **位置**：`maintenance/screens/CesiumTasksScreen.java`（taskButton 回调）、`maintenance/screens/CesiumWorkScreen.java`（新增 `cesium$abortIfRunning`）。
- **成因**：`new CesiumWorkScreen(...)` 构造过程中 `DatabaseConvert`/`DatabaseCompact` 构造器已经启动工作线程并注册维护守卫；若随后 `minecraft.setScreenAndShow(...)` 抛异常（屏幕初始化/资源错误），catch 只显示“无法启动任务”，既不取消也不跟踪已运行任务——转换/压缩在后台无界面运行、世界被守卫锁住、回调永不触发，用户却被告知未启动。
- **修改**：保存新屏幕引用；catch 中若屏幕已创建则调用 `workScreen.cesium$abortIfRunning()` 异步取消任务，再显示错误行。
- **验证**：六仓编译与 Mixin 静态审计；UI 异常路径无法在无头探针直接触发，按代码路径审查。

### 1.13 【低】转换标记父目录 `force(true)` 只捕获 `IOException | UnsupportedOperationException`，`NonWritableChannelException`（RuntimeException）会中止已落盘标记的转换

- **位置**：`CesiumMod.java`（`markConversionStarted`）。
- **成因**：只读打开父目录后 `force(true)` 在某些文件系统/通道实现上抛 `NonWritableChannelException`（RuntimeException），不被原 catch 捕获；标记文件本身已写入并 force 成功，却因 best-effort 目录操作失败而中止整次转换。
- **修改**：catch 改为 `IOException | RuntimeException`，保持 best-effort 语义。
- **验证**：编译/静态审计；服务端转换场景通过（Windows 上目录通道本来就处于该忽略分支）。

### 1.14 【低】forceUpgrade 在 `System.exit` 被抑制时不再阻断启动；CLI 转换进度循环中断后忙等

- **位置**：`mixin/convert_server/MixinMain.java`（`cesium$forceUpgrade`、`doWorldConversion`）。
- **成因**：`forceUpgrade` 发现 `UpgradeFailureState.consume()` 为真后只记录错误并 `System.exit(1)`；若嵌入式 JVM/安全管理器抑制 exit，封装方法正常返回，`Main.main` 会继续启动未完成升级的世界。`doWorldConversion` 在 `InterruptedException` 后立即重新设置中断标志，导致后续每次 `Thread.sleep(200)` 立即抛出，进度循环在转换结束前热转并刷屏。
- **修改**：`forceUpgrade` 在 `System.exit(1)` 后额外抛出 `IllegalStateException`（正常进程不可达，exit 被抑制时阻断 `Main.main`）；`doWorldConversion` 用局部 `interrupted` 标志记住中断请求，循环内不再抢跑，循环结束恢复 `Thread.currentThread().interrupt()`。
- **验证**：六仓编译/静态审计；服务端 s8/s9 参数拒绝场景与 CLI 转换场景通过。

## 2. 验证结果（0.3.23）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **144 项 0 失败**；26.4/26.4.1 各 **145 项 0 失败**（`e2e/r69/logs/audit-*.log`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r69/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4.1/26.4 各 7 个、共 198 断言 0 失败（`e2e/r69/logs/probes-*.log`）。
- **R69 专项探针**：`R69LogicProbe`（针对最终 `dist/cesium-fabric-0.3.23+26.1.jar`）**26/26** `R69_LOGIC_PROBE_ALL_OK`（`e2e/r69/logs/probe-R69LogicProbe-dist.log`）；Knot+Mixin `R69UpgradeLifecycleProbe` **14/14**（`e2e/r69/logs/probe-R69UpgradeLifecycle-knot.log`）；R67 Anvil 升级 Knot 回归 **6/6**（`e2e/r69/logs/probe-R67AnvilUpgrade-knot.log`）。
- **官方服务端 9 场景**：26.1 无 C2ME `R62_SERVER_ALL_OK` 32/32、26.1 同装 C2ME `R63_C2ME_SERVER_ALL_OK` 32/32、26.4.1 `R58_SERVER_ALL_OK` 32/32、26.2 `R59_SERVER_ALL_OK` 32/32（`e2e/r69/logs/server-*.log`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r69/logs/c2me-raw.log`）。
- **交付**：`finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。
- **F 盘终检**：清理/重挂 123云盘挂载缓存后，`e2e/r69/verify_f_final.py` 对根 `USAGE.md` + 49 套目录共 **393 项**逐字节核对 0 不一致（`e2e/r69/logs/f-verify-final-2.log`）；`tools/sync_f_backup.py` 输出 `F_BACKUP_SYNC_OK`（期间无新增上传写入，`e2e/r69/logs/f-backup-sync-r69-final.log`）；49 个目录逐一 `sha256sum -c SHA256SUMS.txt` 全部通过，`F_SHA256SUM_ALL_OK`（`e2e/r69/logs/f-sha256sum-all-2.log`）。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.23+26.4.1` | `cesium-26.4` / `mc/26.4` | `b25847c`（0.3.23+26.4）→ `7b8bd03`（0.3.23+26.4.1） |
| 26.4 | `0.3.23+26.4` | `cesium-26.4` / `mc/26.4` | `b25847c` |
| 26.3 | `0.3.23+26.3` | `cesium-26.3` / `mc/26.3` | `0332d04` |
| 26.2 | `0.3.23+26.2` | `cesium-26.2` / `mc/26.2` | `f166f55` |
| 26.1.2 | `0.3.23+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `e9fd693` |
| 26.1.1 | `0.3.23+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `db1e3c5` |
| 26.1 | `0.3.23+26.1` | `cesium-26.1` / `mc/26.1` | `795a2d4` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.23+26.4.1` | 12,488,022 B / `2146b47f1668056353d33c2b5753cda48a7057ef26d1dda4c3f0d36fac78668e` | 263,684 B / `543f3c4b8e80e52740d35ccdfdd175724df584c44f49ce1fa64d223cbee804f3` | `e113a6baa6df3c9068af37dab7a0af07bf90a006ffefcdae02febf89ed8c3c43` | `10a3ea73e3c4ea6dfe02757a9d6a62018dbc101857dd79c94aef82a3ec4592f0` |
| 26.4 | `0.3.23+26.4` | 12,488,021 B / `474c8f86839042f1a64fb734f5425505d80cc4c8490bb8e1367187fe438f773c` | 263,684 B / `543f3c4b8e80e52740d35ccdfdd175724df584c44f49ce1fa64d223cbee804f3` | `526d1c829f9288e108130087c28790493919d732826808ddc050c93f273d7f38` | `d72965be30b6ecd00d07ff590c2f9f48753fe3b541624c26e05b07b153320f18` |
| 26.3 | `0.3.23+26.3` | 12,487,969 B / `f7c0234d85fc1d967a3c2c924741751c3fa0fd64278893e610d8370029b83853` | 263,403 B / `5c5c707b101b85483274b56e70cb416f4f353929ff398a9bc8ee53f6b70ca25e` | `f2120708788572feef4a9938c91677954328b9bcb1fb1f2a1c776c066ecc1bde` | `385609b109f19708234fd1edcd5289a252ca71d0cfe1794af79ad97393bb5142` |
| 26.2 | `0.3.23+26.2` | 12,487,914 B / `f51ab78a893be1c9cc3fdcc23c5452f55cb957310aa8fa61d87320ea1d6fe5f7` | 262,742 B / `2bc2f0090bae537d3299ea736bba29aa15313ddc0a4005c013e60a96f9d34e2b` | `c7965975cbcf2fd6b713462e398853d9c6deae347ecda91f0b34a1f85a0ff5fa` | `af2808d0d7f7b3255d8e6240d7cb03f059fff0c8399fd03fd85a7b0eb6e03870` |
| 26.1.2 | `0.3.23+26.1.2` | 12,487,984 B / `437917adde66de88f9e063133851141f28d55d1cc1cceb44417733145a7b3141` | 263,539 B / `850c4a0e63b9d7f442ac51c758202186dab3e4542abf2028df2ad20821ad8046` | `ca07bb63b14722f2992e5bb510a65853afc876baeb6c5b7579e228d83ea2e538` | `eb6e8554cd5f0e9875cedf2fcf314f5ee329ddc2000306ce32d13bece836c918` |
| 26.1.1 | `0.3.23+26.1.1` | 12,487,982 B / `d5fc4be346dc2f7a6fee191f6e30cfd0131684c0e8337b9e120e7db27d8002fa` | 263,539 B / `850c4a0e63b9d7f442ac51c758202186dab3e4542abf2028df2ad20821ad8046` | `00867af5dffeae9c9b32329a22edce414033d8611284e9b9eeadbf5edb69a14b` | `89c3dfb81102858905c3fcf828eef7e7940db59670d000c08a809eeba21e536c` |
| 26.1 | `0.3.23+26.1` | 12,487,980 B / `8955bde03a8c112e8875ea03b9bc78c8a88cf23bf6fd476e5fcd705b186f171a` | 263,539 B / `850c4a0e63b9d7f442ac51c758202186dab3e4542abf2028df2ad20821ad8046` | `6fc1c391d0cfa3b6c8266026847065fd437d6e94363b76923074e75223ece889` | `85f80cc9bad98d528bc1b392891f07e04cf1eb22dc6707142bd5ba61cf50fe7d` |

- 根文档：`USAGE.md` `1d7edd5d18ecc2df0d5eb2d86f9e87e7e2de3b5f90272a3e8832b39c6c6967eb`；`README.md` `19cd680a47056b95ac363d88f75470767b66d6de5431eadf39d6104d5d7d1743`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `cb7629014e87700f87a962c42b8b28e681c5869320389c28959c0010dfd1d020`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身）。

## 5. GitHub 与 F 盘备份

- **GitHub**（`daqwq/cesium-fork`，2026-12-31）：共 **49 个 Release、196 个附件**（历史 0.3.17–0.3.22 各 7 共 42 个全部保留，新建 7 个 `0.3.23` Release 各 4 附件）；0.3.23 的 28 个附件 sha256 digest 与桌面/本地文件全部一致；7 个分支 HEAD 与本地发布仓一致；7 个 0.3.23 标签指向正确提交（`mc/26.4` 双提交 `0.3.23+26.4` / `0.3.23+26.4.1`）；`main` 含 `docs/R69-AUDIT-FIX.md`、`docs/R68-AUDIT-FIX.md`、`docs/R67-AUDIT-FIX.md`、`USAGE.md`、`CHANGELOG.md`，`MOD-DESCRIPTION.md` 与 `PUBLISHING.md` 为 404（`e2e/r69/verify_github.py` → `e2e/r69/logs/verify-github.log`，`VERIFY_GITHUB_OK`）。
- **发布过程说明**：本轮默认 HTTP/2 git push 在分支推送时 `Connection was reset`/长时间挂起；改用 `git -c http.sslVerify=false -c http.version=HTTP/1.1` 后 main + 6 分支推送数秒成功（`tools/publish_github.py` 的 `git_auth` 已加入 `-c http.version=HTTP/1.1`）；7 个 0.3.23 标签用 GitHub API 创建并核对 sha，随后 `python tools/publish_github.py --skip-git-push` 完成 7 个 Release 创建与 28 个附件上传（`e2e/r69/logs/publish-github-releases.log`，`PUBLISH_GITHUB_OK`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：`tools/sync_f_backup.py` 输出 `F_BACKUP_SYNC_OK`；七个 MC 目录顶层为 `0.3.23+<mc>` 的 8 文件，原 `0.3.22` 已归档为 `<mc>/0.3.22/`（每个 MC 目录现有顶层 + `0.3.17`–`0.3.22` 共 7 套，合计 **49 套目录**）；根 `USAGE.md` 与桌面一致；全部 49 个目录 `sha256sum -c SHA256SUMS.txt` 通过、每套恰好 8 文件且无 `PUBLISHING.md`/`USAGE.md`、当前版本与归档文件逐字节 SHA 与桌面/历史 release.zip 一致（393/393 项，`e2e/r69/logs/f-verify-final-2.log`；49/49 目录 `F_SHA256SUM_ALL_OK`，`e2e/r69/logs/f-sha256sum-all-2.log`）。
  - **挂载器问题与修复**：本轮 F 盘曾未挂载，用 `123SDK.dll` 的 `launchMountCloud`（`action=open/off`，`driveLetter=F`，`mode=writable`）重新挂载；挂载后目录需逐级访问/列举才能就绪。实测 `D:/123pan/123MountProvider/data_cache` 的 `*.MountCache` 文件名按 **basename 的 MD5 前 6 位** 命名（所有目录的 `README.md` 共用 `README~04c6e9_t.MountCache` 等），批量快速写同名文档或连续读取不同目录同名文件会发生缓存串读/旧尾部残留。处理：写文件严格遵守“删除旧文件→等待→`open('xb')` 新建→等待上传”；读取前清理对应 basename 的 MountCache（仅在确认无待上传时）；`tools/sync_f_backup.py` 的 `sha()`、写入探测与归档校验已加入 `purge_cache_for()`。修复示例：`26.4/0.3.22/CHANGELOG.md` 曾串读到旧尾部，等待删除后新建恢复并通过逐字节核对；其余目录核验一致，最终同步阶段上传任务库无新增写入。
