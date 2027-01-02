# R76：第十轮缺陷复核与 0.3.30 修复报告

日期：2027-01-01
范围：在 R75 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/守卫/导出/界面；B：存储/编解码/配置；C：Mixin/C2ME/生命周期），候选逐条在源码与字节码上复核后修复，覆盖最终 drain 窗口的取消标记竞态、已转换库被删空后的完成标记（避免 EMPTY_LEFTOVER 拒绝与整库重转复活）、全跳过世界导出守卫、提前返回进度覆盖、悬空符号链接/悬空 junction 的严格探测、隔离区副本原子写入，以及压实对符号链接数据库的替换；全部修复在六个仓库同步应用。C 路审查未发现新的真实缺陷（逐项复核 Mixin 目标/生命周期/玩家存储/IOWorker/C2ME/升级器/accessors）。
版本：七个交付号统一从 `0.3.29+<mc>` 升为 **`0.3.30+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.30+26.4` 与 `0.3.30+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【中低：转换/标记生命周期】取消在最后一批副本 drain 期间到达仍会残留 `.converting` 标记

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`copyAllElements` 返回派发完成布尔值；`runOnPlayerDataWithContext`/`runOnDimensionWithContext` 的 `completed` 采样）。
- **成因**：R75 把 `completedCleanly` 作为标记移除依据（关闭提交/清单清理失败才保留），但 `completed = !this.cancelled() && !this.failed();` 仍在 `copyAllElements` 返回后采样。`copyAllElements` 先派发全部元素，随后在最后的 `CompletableFuture.allOf(...).join()` 等待最后一批（≤taskCount）复制完成；若取消/ESC 在该 join 窗口到达，全部副本其实都成功完成，`completed` 却因 `cancelled()` 为 true 变成 false，`finishConversion` 不删除标记。
- **影响**：数据库 100% 复制并干净关闭提交，却留下 `.converting` → 后续打开被 `IN_PROGRESS` 拒绝；因标记存在 `isFinishedConversion` 为 false，续转走整库 `FILL_MISSING`，把游戏内已删除的记录从旧 Anvil 快照重新导入（R72/R75 同一复活路径）。
- **修改**：`copyAllElements` 改为返回 `boolean`：记录 `elementCount = elements.size()`，方法末尾 `return dispatched == elementCount;`（副本失败会由 join 抛出，取消在未派发完时 dispatched < elementCount）；两个阶段改为 `completed = copyAllElements(_old, _new) && !this.failed();`。R75 的 `completedCleanly` 快照（关闭/清理失败仍保留标记）保持不变。
- **验证**：`R76LogicProbe` 用阻塞代理 `IWorldStorage`：`getAllKeys` 返回 1 个键，`copyTo` 阻塞；辅助线程在复制进入后在主线程 `join` 期间置 `cancelRequested=true` 并释放，断言 `copyAllElements` 返回 `true` 且取消标志为 true（对 0.3.29 对照失败：方法无返回值/结果 null）。R72/R73/R75 标记/重试探针与七版探针回归通过。

### 1.2 【中低：数据安全/状态判定】已转换数据库被游戏内删空后被误拒为 `EMPTY_LEFTOVER`，且按提示重转会复活全部已删记录

- **位置**：`CesiumMod.java`（新增 `.converted` 完成标记：`conversionFinishedMarker`、`hasCompletedConversionMarker`、`markConversionStarted`/`markConversionFinished`；`openRefusal` 空库分支；`isFinishedConversion`）。
- **成因**：转换成功后 `.converting` 与清单都清理掉，数据库一旦运行期间所有记录都被删光，看起来与“转换在首次提交前被杀留下的空库”完全一样：`openRefusal` 见 `EMPTY_LEFTOVER` 拒绝；用户按提示重转时 `isFinishedConversion` 对 EMPTY 返回 false，`fillRestriction=null`，整库 `FILL_MISSING` 把旧 Anvil 快照中的全部记录重新导入（已删记录复活）。
- **修改**：
  - `markConversionFinished` 先写 `<db>.converted`（`conversion finished`，`FileChannel.force(true)`）并 best-effort fsync 父目录，再删除 `.converting` 并 fsync 父目录（完成证明先于保护标记移除，失败顺序安全）；`markConversionStarted` 在新转换开始前删除旧 `.converted`（并 fsync 父目录），`finishedBefore` 重试不调用它；新增 `forceParentDirectory` 辅助；
  - `openRefusal` 的空库分支在清单/玩家/空壳豁免之前检查 `hasCompletedConversionMarker(dbFile)`（存在且数据库文件长度 >0，0 字节库保持 R73 保守拒绝）→ 直接放行；
  - `isFinishedConversion` 在 `hasVanillaAnvilData` 为真时：`state == PRESENT` 仍 true；新增 `state == EMPTY && hasCompletedConversionMarker(dbFile)` 也为 true；UNREADABLE 仍 false（打开数据库报告真实错误）；无标记旧世界语义不变。
- **验证**：`R76LogicProbe`：真实 Anvil→Cesium 转换后确认 `chunks.db.converted` 存在；删除 Cesium 中全部记录后建立维度：`normalOpenRefusal == null`、`isFinishedConversion == true`；再次运行转换成功且被删实体保持为空（未复活）、完成标记仍在（对 0.3.29 对照 5 项失败：无标记、EMPTY_LEFTOVER、isFinishedConversion false、重转复活、无标记）。R72/R73/R75/R76 空库/标记/重试探针与七版探针回归通过。

### 1.3 【低：导出守卫】全跳过世界（空库 + 清单保护全部目标键）的 Cesium→Anvil 导出被 `DELETE_GUARD` 以循环提示拒绝

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`guardAgainstEmptyCesiumSource` 目标计数；新增 `mirrorProtectedKeys`）。
- **成因**：全部单元都跳过时每个单元有已存在的空数据库 + 非空 `.skipped` 清单，`hasNothingToExport` 返回 false（数据库存在），源计数为 0；目标 Anvil 仍有已分配记录，守卫直接抛 `DELETE_GUARD`（“Delete the empty Cesium database first”）。删掉空库后导出又会因 “There is no Cesium database” 失败，形成死循环；而清单已保护全部目标键，实际 MIRROR 不会删除任何记录。
- **修改**：新增 `mirrorProtectedKeys(dbFile, unit)` 读取该单元 `.skipped` 清单并合并所有 kind 的键（损坏清单经 `guardCountingFailed` fail-closed）；球员/维度目标计数改为只统计**未被清单保护**的键（`players.getAllKeys().stream().filter(key -> !protectedKeys.contains(key)).count()`；维度同理）。所有目标键受保护时 `targetRecords == 0`，守卫放行，后续 MIRROR 复制因 `isMirrorProtected` 跳过所有写入；存在未保护目标记录时仍抛原 `DELETE_GUARD`。
- **验证**：`R76LogicProbe`：空 Cesium 库 + `region/r.0.0.mca` 已分配头 + 清单 `chunk/entity/poi 0,0` → TO_ANVIL 成功且 region 字节不变；对照（无清单）仍被 `Cesium source database ... empty` 拒绝（0.3.29 上受保护场景也失败并抛 DELETE_GUARD）。

### 1.4 【低：进度/界面】提前返回清零计数，尾随跳过单元把已处理进度覆盖为 `0 / 0`

- **位置**：`maintenance/tasks/DatabaseConvert.java`（玩家/维度 `finishedBefore && retriedRecords == null` 两处与维度 `hasNothingToExport` 处的 `currentElement.set(0); totalElements.set(0);`）。
- **成因**：这些提前返回为跳过单元重置了任务级进度计数器，即使该单元是最后一个 → 此前已复制数千条记录的运行在终态界面/CLI 摘要显示 `0 / 0`（或 0%），进度条跳回 0；跳过单元在前时计数器仍为 0/0 无影响。
- **修改**：移除三处清零（保留日志与注释），`copyAllElements` 在真正复制阶段开始时会重置 current/total；全部单元都跳过时计数器保持初始 0/0。
- **验证**：`R76LogicProbe`：TO_ANVIL 世界含一个真实有数据维度后接一个 `hasNothingToExport` 空维度，导出完成后断言 `totalElements() > 0 && currentElement() == totalElements()`（对 0.3.29 对照：最后显示 0/0）。

### 1.5 【中：守卫 fail-open】悬空符号链接（含 Windows 悬空 junction）被所有严格属性探测当作“路径不存在”

- **位置**：`FileHelper.java`（新增 `hasDanglingLinkEntry`；`existsStrict`、`isRegularFileStrict`、`traverseFiles`）；`CesiumMod.java`（`isDirectoryOrUnreadable`、`hasFileWithExtension`、`hasVanillaChunkRecords`、`worldHasCesiumData` 的 `dimensions` 探测）；`DatabaseCompact.java`（dangling 数据库路径报错）。
- **成因**：`Files.readAttributes(path)` 默认跟随符号链接；悬空链接（链接项存在但目标不存在，例如维度 `region`/`poi`/`entities` 或数据库/区域文件链到未挂载磁盘）抛出的正是 `NoSuchFileException`，与真正缺失不可区分。各严格 helper 都只对 `NoSuchFileException` 返回“缺失/空流/false”，导致：`hasVanillaAnvilData` 认为没有原版数据 → 未转换世界被放行并以空库创建；转换 `traverseFiles` 对悬空目录/文件返回空流（不报错、不计 skipped/清单），目标磁盘恢复后 MIRROR 会删除这些记录；`worldHasCesiumData` 漏掉悬空 dimensions；空玩家库豁免误判。与 R75 §1.3 的 symlink 跟随问题同族但方向相反（目标不存在）。
- **修改**：新增 `FileHelper.hasDanglingLinkEntry(Path)`：在正常跟随查找报 `NoSuchFileException` 后，用 `LinkOption.NOFOLLOW_LINKS` 读路径自身（存在即悬空链接）并逐级检查祖先（祖先项存在但跟随也 `NoSuchFileException` 即为悬空的父链接）；其他 IO 错误抛 `UncheckedIOException`（仍 fail-closed）。
  - `existsStrict` 的 `NoSuchFileException` 分支返回 `hasDanglingLinkEntry(path)`（保守视为存在）；
  - `isRegularFileStrict` 检测到悬空项抛 `UncheckedIOException`（FileSystemException "path is a dangling symbolic link or lies behind one"），`traverseFiles` 根路径悬空抛 `IOException` 而不再返回空流；
  - `CesiumMod.isDirectoryOrUnreadable`/`hasFileWithExtension`/`hasVanillaChunkRecords`/`worldHasCesiumData(dimensions)` 的 `NoSuchFileException` 分支识别悬空项后按“目录/可能有原版数据/有已分配区块/假定已转换”返回 true（辅助检查异常也返回 true）；
  - `DatabaseCompact` 对悬空的 source/otherFormat 报 `IllegalStateException` 而非静默跳过。
- **验证**：`R76LogicProbe` 在当前 Windows 环境用可创建的悬空 junction 复现：`existsStrict(danglingLink)==true`（0.3.29 false）、`traverseFiles` 抛异常（0.3.29 空流）、`region` 悬空维度被 `normalOpenRefusal` 拒绝为原版未转换（0.3.29 null）、空 Cesium 库旁悬空 `region` 被拒绝为 `EMPTY_LEFTOVER`（0.3.29 null）、悬空 `dimensions` 的 `worldHasCesiumData` 返回 true（0.3.29 false）；所有 5 项在 0.3.29 对照均失败。Linux/macOS 同样覆盖文件/目录 symlink 悬空场景。

### 1.6 【低中：隔离副本耐久性】`KVDatabase.quarantine` 以 `CREATE_NEW` 直写且无 fsync：半写/截断副本会因同名被永久保留

- **位置**：`common/lmdb/KVDatabase.java`（`quarantine`；import `ByteBuffer`/`FileChannel`/`AtomicMoveNotSupportedException`/`StandardCopyOption`，移除 `FileAlreadyExistsException`）。
- **成因**：隔离文件目标名由 key + payload SHA-256 摘要确定；`Files.write(target, raw, CREATE_NEW, WRITE)` 非原子且不 fsync。若进程在写入途中被杀/掉电/磁盘满留下部分文件（或 0 字节），下次读到同一损坏记录时因目标名已存在触发 `FileAlreadyExistsException` 被吞掉，截断副本永远不会被重写或用完整字节替换，日志仍声称“raw bytes were kept”。
- **修改**：改为在 `.corrupt/` 目录内 `Files.createTempFile(targetName + ".", ".tmp")` 写唯一临时文件 → 写满 `raw` 并 `FileChannel.force(true)` → `Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING)`（不支持时回退 `REPLACE_EXISTING` 普通移动）→ 父目录 best-effort `force(true)`；finally 始终清理临时文件。同 key+payload 的重复隔离现在会用完整字节原子替换任何旧/截断副本。
- **验证**：`R76LogicProbe` 用 `stageChangeRaw` 写入 3 字节畸形版 zstd 记录触发两次读取：首次隔离文件 3 字节，人为截断为 1 字节后再次触发隔离，断言文件恢复为完整 3 字节原始内容（对 0.3.29 对照失败：保持 size=1）。R73 隔离探针与七版探针回归通过。

### 1.7 【低：压实/链接布局】`DatabaseCompact` 对符号链接的 `chunks.db`/`players.db` 会把链接替换为普通文件，真实目标变成陈旧副本

- **位置**：`maintenance/tasks/DatabaseCompact.java`（`compactUnit`：`source.toRealPath()` 解析真实目标，`.copy` 放真实文件同目录并替换 `realSource`；新增 `danglingLinkEntry`）。
- **成因**：`Files.readAttributes`、`openWorldDBExclusive` 与 `mdb_env_copy` 都跟随符号链接读取真实目标，但最终 `FileHelper.atomicReplace(target, source)` 在 POSIX 上 `rename` 替换的是链接目录项本身 → 链接消失变成新普通文件，另一个磁盘上的真实数据库保持旧内容，后续按旧链接目标备份/迁移会拿到陈旧数据。
- **修改**：读取校验 `sourceAttributes` 后先 `realSource = source.toRealPath()`（失败抛 `IllegalStateException`）；`.copy` 目标为 `realSource.resolveSibling(dbName + ".copy")`（避免跨文件系统 rename）；关闭环境后 `FileHelper.atomicReplace(target, realSource)` 替换真实数据库文件，符号链接保持指向该真实文件。另在 `NoSuchFileException` 分支用 `FileHelper.hasDanglingLinkEntry` 对悬空 source/otherFormat 报错，避免静默跳过压实。
- **验证**：`R76LogicProbe` 在支持文件符号链接的平台上创建 `chunks.db -> real/chunks.db` 后运行 `DatabaseCompact`，断言压实成功且 `chunks.db` 仍是符号链接（当前 Windows 账户无创建文件 symlink 权限，该断言按设计跳过：`skip B-3 symlink check: FileSystemException`；0.3.29 对照同样跳过）。`toRealPath` 与无损替换语义按代码/POSIX rename 语义复核；既有 R69/R70/R73 压实探针与七版探针正常路径回归通过。

### 1.8 复核后未改/已知项

- **C 路审查**（Mixin 目标/注入顺序/生命周期、C2ME 兼容、`ServerLevelLifecycle`/`PlayerDatabaseHolder`、`mixin/core/*`、`mixin/compat/*`、IOWorker hooks、accessors、世界升级器、`MixinMain`）：逐项核对源码与 26.4.1 / 26.1–26.3 字节码，未发现新的真实缺陷；已知 deferred 项 C-2（C2ME 手动关闭 `rewrites.chunkio` 保留 `chunk-serializer` 的 raw 路径绕过 Cesium）机制仍存在，维持 deferred（配置规避：同时启用 `rewrites.chunkio` 或关闭 chunk serializer）。
- **其余复核**：未使用 `isUnconvertedDimension` 仍为死代码（无运行时影响）；`hasCompletedSkippedManifest` 的悬空清单返回 false 保持 EMPTY_LEFTOVER 保守拒绝；`committedRecordsState` 对 0 字节库仍返回 EMPTY；`AnvilWorldStorage` 直接读取悬空文件的路径在转换枚举前即被 `traverseFiles` 的严格探测拦截（或按 IOException 记为 unreadable）；`CesiumConfig` 符号链接解析/隔离路径复核无新问题。

## 2. 验证结果（0.3.30）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4（真实 26.4 官方服务端字节码 + 26.4.1 merged 补客户端类）**142 项 0 失败**、26.4.1 **142 项 0 失败**（`e2e/r76/logs/audit-*.log`，`R76_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r76/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r76/logs/probes-*.out`）。
- **逻辑探针**：R69LogicProbe **26/26**、R70LogicProbe **11/11**、R71LogicProbe **9/9**、R72LogicProbe **35/35**、R73LogicProbe **32/32**、R74LogicProbe **18/18**、R75LogicProbe **11/11**、R76LogicProbe **24/24** `R76_LOGIC_PROBES_ALL_OK`（`e2e/r76/logs/logic-probes.out`；同一 R76 探针在 0.3.29 上运行 **15 项失败**，见 `probe-R76LogicProbe-against-0329.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、`R72RegionGuardProbe` **17/17**、`R73RawHeaderProbe` **3/3**（`e2e/r76/logs/knot-probes.out`，`R76_KNOT_PROBES_ALL_OK`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **15/15** `R76_RECREATE_ALL_OK`（`e2e/r76/logs/recreate-order.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r76/logs/server-*.log`，`R76_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r76/logs/c2me-raw.out`）。
- **行尾**：`e2e/r76/check_eol_vs_r75.py` 对比 0.3.29 sources.jar：全部 Java 文件行尾风格保持不变（`R76_EOL_PRESERVED_OK`）。
- **交付**：`update_delivery_0330.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.30+26.4.1` | `cesium-26.4` / `mc/26.4` | `9d6147c`（0.3.30+26.4）→ `9729cf3`（0.3.30+26.4.1） |
| 26.4 | `0.3.30+26.4` | `cesium-26.4` / `mc/26.4` | `9d6147c` |
| 26.3 | `0.3.30+26.3` | `cesium-26.3` / `mc/26.3` | `2cc78fb` |
| 26.2 | `0.3.30+26.2` | `cesium-26.2` / `mc/26.2` | `3ccaa1f` |
| 26.1.2 | `0.3.30+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `6dbff21` |
| 26.1.1 | `0.3.30+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `8a35b93` |
| 26.1 | `0.3.30+26.1` | `cesium-26.1` / `mc/26.1` | `aba9d93` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.30+26.4.1` | 12,513,110 B / `e421e0c71ad125fb1675a4cfe06463ff32c40dc112beec9e39c9f0b9db57501d` | 288,822 B / `ae709fb1108f15b925c474490bee8e20f29ddfc16a16221d405227892d7aaa6d` | `2b259a133df00990beefe55fd1200596fadc3c88198db1acdfacb85d02a94258` | `8fe3a82897a62d7c6b5926e17a2249946e94bf85e81e6049b7a26a897a87cdd5` |
| 26.4 | `0.3.30+26.4` | 12,513,109 B / `f38dd4b5ce8abe7e2e4eb656253b816e5caddf45063172eeee65e25624195747` | 288,822 B / `ae709fb1108f15b925c474490bee8e20f29ddfc16a16221d405227892d7aaa6d` | `fcb66310311bd4193260faec09b2e439e0c9fef5339a85d9ccb8bbbebddd95a1` | `5a35e76570273963fce74e089589091e1ab5dd47c6315d04036c1a2bede54f4c` |
| 26.3 | `0.3.30+26.3` | 12,513,071 B / `96018db90d6c36295a9f2096d919a2bfc5b7fbcfea71097e927c992283bc1101` | 288,543 B / `e9104892575a4ccd06527bfb2cbc24df453f5938f3213b1f9ef2f11aabdc70d9` | `9dffebce165ce62bc1a23d515481c44237f5e85f4f52559f8e515fab09115a22` | `80ad74764b76e329bdd4015d6ffdd225b4f7769e44d427aa3b413786e3d859a6` |
| 26.2 | `0.3.30+26.2` | 12,513,028 B / `5d975893b2b8d43a2ea85afc3b18d9049f7d41bb3a0408a8a30a7f0cc39c5099` | 287,893 B / `9643754e8324d74217ec9d3b435336f0940075f6fd585f5445d2e46726a8374b` | `a4f141eb977a151348c00d86bf28eaf5d97be524ef3105201918b90a25925517` | `657dcb18f8cacd81842d1edc61849e7b9e9f02983069b8e94e052bd36143b36d` |
| 26.1.2 | `0.3.30+26.1.2` | 12,513,096 B / `0ff67bca25291e5c586fbee660ba2173e11fd0bed44ef2672ec30c18209b03a9` | 288,771 B / `a0da52a1b4307fed14437b2dfc32a8225ad1122cd31ccff475de9443932bc6fa` | `bea0f1d8e582290a035a64b5a6d4156452c03b0a2b468cd8140763da327f60b0` | `40a95806afa189735cb46a45c89bae8187bd6e1298b8a3c3e79a67b444ca13eb` |
| 26.1.1 | `0.3.30+26.1.1` | 12,513,094 B / `3b5e7e26de5a39e3c5c687828a959b76cf26a7e131a41d6de1da8c0cf0c79337` | 288,771 B / `a0da52a1b4307fed14437b2dfc32a8225ad1122cd31ccff475de9443932bc6fa` | `a9389c15f3fb75a86a2e4634b6433c8fc7f9ab80bf8ec11ab31a1c99ae6fc570` | `64459c8eb6a1d627d126069421a26de5830dbca754d0b362180324858b9af75b` |
| 26.1 | `0.3.30+26.1` | 12,513,092 B / `8dbc8fa752e139d73e23bc7936a99780e5f9a4eea927c1598c17ddef7285c8da` | 288,771 B / `a0da52a1b4307fed14437b2dfc32a8225ad1122cd31ccff475de9443932bc6fa` | `063a51e7b393c6fec9b4d6aa27ffcf871f762b2eb7d2f8b4580880322050ba9e` | `3ba5d5c49b54e23a470e811f5612e6fba9dba2b866013d02b66bdf0b8d721a9d` |

- 根文档：`USAGE.md` 49,394 B `3b5f2e04d5fbd057f8cd243588d55fc289827b67663f2682ddd49ab1321ef033`；`README.md` 35,108 B `005d18d3ba252f6fc769737ac871a548ad23f9ec25d12cfed544ddc6289d548e`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `0f1fe8e3285817ad92f81d6ac8e4dd9c4ae0c940d0eadf33c414c85d90a3245b`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.30 七版（`e2e/r76/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.29` 的 91 个 Release / 364 个附件全部保留，合计 **98 个 Release / 392 个附件**。`e2e/r76/verify_github.py` 复核 98/392、0.3.30 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R76-AUDIT-FIX.md`（及 R67–R75）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r76/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.30+<mc>`（8 文件），原 `0.3.29` 归档为 `<mc>/0.3.29/`；每 MC 顶层 + `0.3.17/`–`0.3.30/` 十三个归档 = 14 套，合计 **98 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r76/verify_f_final.py` 逐字节核对根 USAGE + 98×8 共 **785 项 0 不一致**（`0.3.23`–`0.3.30` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r76/check_f_sha256sum.py` 98/98 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r76/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r76/logs/f-backup-sync.log`）。
- **本轮同步情况**：本次 7 个 `0.3.29` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
