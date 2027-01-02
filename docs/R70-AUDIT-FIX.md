# R70：第四轮缺陷复核与 0.3.24 修复报告

日期：2026-12-31
范围：对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致，26.3/26.4 仅保留版本接口差异）继续复核 R69 后的实现，覆盖转换源文件属性判定、跳过记录清单耐久性、转换标记清理、配置加载、服务端停止执行器生命周期、CLI 拒绝路径、维护界面终态和只读 LMDB 检查环境；全部修复在六个仓库同步应用。
版本：七个交付号统一从 `0.3.23+<mc>` 升为 **`0.3.24+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.24+26.4` 与 `0.3.24+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【高：数据安全】Anvil 转换源的文件/区域探测沿用 `Files.isRegularFile`，瞬时访问失败被当作“缺失”，MIRROR 可能删除未受清单保护的 Anvil 记录

- **位置**：`FileHelper.java`（新增 `isRegularFileStrict`、`traverseFiles`）、`maintenance/storage/impl/AnvilWorldStorage.java`（`AnvilData.probeRegion`、`NbtData.get`、`JsonData.get`）。
- **成因**：`Files.isRegularFile` 在 `AccessDeniedException`/属性读取失败时静默返回 `false`，与“文件不存在”无法区分。`NbtData.get`/`JsonData.get` 因此返回 `null`，`getRecordForCopy` 不会把该 key 记入跳过记录清单；`AnvilData.probeRegion` 返回 `ABSENT`，整块区域被当作不存在；`FileHelper.traverseFiles` 的 `.filter(Files::isRegularFile)` 也会把无法 stat 的文件从源枚举中静默丢弃。若文件之后恢复可读（杀毒/共享锁/ACL 短暂故障结束），Cesium → Anvil 的 MIRROR 会从 Anvil 侧枚举到它，而 Cesium 源没有对应记录且清单没有保护项，最终 `to.set(key, null)` 删除仅剩的 Anvil 原始副本。R69 已对跳过记录清单本身做了 fail-closed，但记录/区域/枚举路径仍是同样的 fail-open。
- **修改**：`FileHelper.isRegularFileStrict` 用 `Files.readAttributes`，仅 `NoSuchFileException` 视为非普通文件，其余 `IOException` 抛 `UncheckedIOException`（由调用方中止或记录）；`traverseFiles` 改用严格过滤。`AnvilData.probeRegion` 用 `readAttributes` 区分缺失、非普通文件（抛 `IOException`）和正常区域；`NbtData.get`/`JsonData.get` 同样只把 `NoSuchFileException` 当缺失，访问/属性错误包装为 `RuntimeException` 传给 `getRecordForCopy`，使 Anvil → Cesium 记录跳过项并写入清单，Mirror 方向遇目标读取错误则中止而不删除。
- **验证**：`R70LogicProbe` 检查了严格属性函数（缺失/目录/普通文件）、`traverseFiles` 忽略与数据文件同名的目录、Anvil 玩家枚举不受 `<uuid>.dat` 目录影响；七版无头探针、R47/R48 转换/清单探针及四个服务端 9 场景通过。

### 1.2 【低中】Anvil 空区域/残留临时文件清理只捕获 `IOException`，流迭代的未检查异常逃逸并使已完成导出失败

- **位置**：`maintenance/storage/impl/AnvilWorldStorage.java`（`deleteEmptyRegionFiles`、`deleteStaleTempFiles`）。
- **成因**：两处 `Files.list(...)` 的终端 `toList()` 可能抛出 `DirectoryIteratorException`/`UncheckedIOException`（`Files.list` 的目录迭代错误是未检查异常），原 catch 只接 `IOException`。`DimensionStorage.close()` 在三个存储关闭后清理空区域时若目录被锁/权限变化，未检查异常会让一个已经写完的导出报告失败；`PlayerStorage` 构造器中的残留 `.tmp` 清理异常也会在玩家阶段开始前中止整个导出。
- **修改**：两处 catch 改为 `IOException | UncheckedIOException | DirectoryIteratorException`，保持原 warn-and-continue 语义（清理失败只记录警告，不影响已成功的数据导出）。

### 1.3 【高：断电耐久性】跳过记录清单临时文件未 fsync 即原子移动，掉电后清单可能丢失，MIRROR 失去保护

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`writeSkippedManifest`）。
- **成因**：原实现用 `Files.write(temp, lines, UTF_8)` 写临时文件后直接 `ATOMIC_MOVE` 覆盖 `<db>.skipped`，未对临时文件或父目录 `force(true)`。掉电/崩溃若发生在重命名已可见但数据尚未落盘时，清单可能消失或截断；截断/空清单会 fail-closed 拒绝导出，但**缺失**清单按设计读作“无保护记录”，后续 Cesium → Anvil MIRROR 就会删除先前 Anvil → Cesium 因不可读而跳过的记录，而清单正是保护这些唯一副本的。R69 为 `CesiumConfig` 和转换标记补了 fsync，但遗漏了此清单。
- **修改**：临时文件改由 `FileChannel` 写入并 `force(true)`，随后执行原原子移动（不支持原子移动时保持原 fallback），移动后对父目录 best-effort `force(true)`（Windows 打开目录通道失败安全忽略）；失败路径继续删除临时文件；行分隔符与原 `Files.write(Iterable)` 保持一致（`System.lineSeparator()`）。
- **验证**：`R70LogicProbe` 实际调用 `writeSkippedManifest`（私有反射）验证写入内容、无 `.tmp` 残留，并通过 `readSkippedManifest` 回读一致；R47/R48 转换探针和服务端转换/导出场景通过。

### 1.4 【中】`markConversionStarted` 写入/force 失败后留下本次创建的 `.converting`，世界被误判为进行中而锁死

- **位置**：`CesiumMod.java`（`markConversionStarted`）。
- **成因**：标记先于数据库打开写入；原代码在 `FileChannel.write`/`force` 抛 `IOException` 时直接包装抛出。若文件已创建/截断后才失败（磁盘满、EIO），新生成的 `.converting` 标记留在原地，而 `DatabaseConvert` 的 `try/finally` 尚未进入、`removeOrphanMarkerIfUnwritten` 不会执行。之后 `openRefusal` 看到标记就把世界/维度判成 `IN_PROGRESS` 并拒绝打开，即使目标数据库从未被打开或写入。
- **修改**：调用前记录 `markerExistedBefore = Files.exists(marker)`；`IOException` 分支中若原本不存在标记则 best-effort `Files.deleteIfExists(marker)` 并把它作为 suppressed 附加到原始异常，再抛原错误；预先存在的标记不删除（保留中断转换的保护语义）。
- **验证**：`R70LogicProbe` 验证标记路径为目录时抛出清晰错误且既有目录不被清理；`R69LogicProbe` 的格式冲突 + 损坏清单用例验证孤儿标记清理回归；服务端转换场景通过。

### 1.5 【中】`CesiumConfig` 对存在但无法 stat/非普通文件的配置走“缺失”路径，可能用默认配置覆盖原文件

- **位置**：`CesiumConfig.java`（`Loader.loadConfig`）。
- **成因**：`if (Files.isRegularFile(configFile))` 遇到属性读取失败（权限/共享冲突/网络盘）或非普通路径时静默返回 `false`；`unreadable` 保持 `false`，随后序列化默认配置、创建临时文件并 `Files.move(..., REPLACE_EXISTING)` 覆盖原配置。用户设置（尤其是 `disable_compression`）被重置为默认，可能让非压缩世界触发压缩格式守卫拒绝打开，也违背 R68/R69“不可读配置保持原文件不动”的约定。
- **修改**：先用 `Files.readAttributes(configFile, BasicFileAttributes.class)` 判定：`NoSuchFileException` 才是真正缺失（走创建默认配置路径）；其它 `IOException` 或 `!attributes.isRegularFile()` 均设置 `unreadable = true` 并输出同样的“使用内存默认值、保持原文件不动”警告；只有存在且是普通文件时才读取/解析。原文件读取失败分支、损坏 JSON 隔离分支和写回逻辑保持不变。
- **验证**：`R70LogicProbe` 验证配置路径为目录时返回默认配置且目录内容/无临时文件/无 `.broken` 产物；`R69LogicProbe` 回归 26/26（越界值隔离、损坏配置 `.broken`、未变化不重写）；服务端启动正常。

### 1.6 【中】`MinecraftServer.stopServer` 用 TAIL 注入关闭异步保存执行器，`stopServer` 异常返回时泄漏 Cesium-Async-Save 线程

- **位置**：`mixin/core/MixinMinecraftServer.java`（`cesium$joinLastSave`、`cesium$stopThread`，改为 `cesium$wrapStopServer`）。
- **成因**：原 `@Inject(method="stopServer", at=@At("TAIL"))` 在 `stopServer` 以异常返回时不会执行。`playerList.saveAll()/removeAll()`、`saveAllChunks()` 或其它模组的 level/SavedData 关闭钩子抛出时，`saveExecutor` 永不 `shutdown`、`saveFuture` 保留非空引用；每停止一次集成/专用服务器就永久多一个存活的 `Cesium-Async-Save` 线程（daemon 仅保证不阻止 JVM 退出，不会回收线程），且后续执行器引用泄漏。
- **修改**：移除 HEAD/TAIL 两个 `@Inject`，改为 `@WrapMethod(method = "stopServer")`：进入时先 join 上一个异步 flush（保持其在原版拆除存储、关闭玩家数据库之前完成的顺序），清空 `saveFuture`；`original.call()` 放在 `try` 中，`finally` 再次清空 `saveFuture` 并始终 `shutdown()` 执行器、置空引用。原版正常关闭与异常关闭路径都会释放执行器。
- **验证**：静态 Mixin 审计 `core/MixinMinecraftServer.java` 9 项通过；26.1 无 C2ME、26.1 同装 C2ME、26.4.1、26.2 四个专用服务端 E2E 各 9 场景 32/32 通过（含正常启动/停止与保存验证）。

### 1.7 【低中】CLI 其余 `System.exit(1)` 拒绝路径在 exit 被抑制时仍继续启动；转换失败后继续打印成功

- **位置**：`mixin/convert_server/MixinMain.java`（`cesium$runCliConversion`、`cesium$runAutoConvert`、`cesium$refuseUnopenableWorld`、`cesium$refuseRecreateRegionFiles`、`doWorldConversion`）。
- **成因**：R69 只给 `cesium$forceUpgrade` 的 `System.exit(1)` 后补了抛出；其余路径（无效 `--cesiumConvertTo` 参数、auto_convert 检查失败、世界不可打开拒绝、`--recreateRegionFiles` 拒绝、转换构造器启动失败、转换失败）仍是 `System.exit(1)` 后 `return`/`yield null`/继续执行。嵌入 JVM、安全管理器或测试环境抑制 exit 时，`doConvert` 会继续调用拒绝检查（同样只 exit 后返回），然后 `Main.main` 启动半转换/未转换世界；`doWorldConversion` 的 `converter.failed()` 分支在 exit 被抑制时还会继续打印“World conversion finished successfully”。
- **修改**：新增 `cesium$exitAfterRefusal(reason)`（先 `System.exit(1)`，若被抑制则返回 `IllegalStateException`）；上述六处拒绝/失败路径统一 `throw cesium$exitAfterRefusal(...)`，无效参数 switch 分支改为直接抛出，删除 `task==null` 的静默返回；`converter.failed()` 后抛出，不再落入跳过记录汇报/成功日志。
- **验证**：静态 Mixin 审计 `MixinMain` 13 项通过；服务端 E2E s4（未转换拒绝）、s8（`--recreateRegionFiles` 拒绝）、s9（错误转换参数）均退出码 1、清晰错误非崩溃报告（26.1/26.4.1/26.2 各套件通过）。

### 1.8 【低】维护界面 ESC 绕过失败/跳过记录的确认状态

- **位置**：`maintenance/screens/CesiumWorkScreen.java`（`onClose`，与 `tick` 对齐）。
- **成因**：`tick()` 在任务失败或（跳过记录 > 0 且未取消）时调用 `cesium$refreshButtonState()` 并停留在结果屏等待 Back；但 `onClose()`（ESC）在任务已结束时只调用 `cesium$finish(!failed && !cancelled)`。因此一个成功但有跳过记录的转换按 ESC 会直接以成功结果关闭屏幕，用户从未看到跳过记录提示；失败任务 ESC 也绕过 `refreshButtonState()` 的终态按钮状态。
- **修改**：`onClose()` 在 `running()` 检查之后复制 `tick()` 的终态判断：失败或（跳过记录 > 0 且未取消）时调用 `cesium$refreshButtonState()` 并返回；否则才 `cesium$finish(!cancelled())`。
- **验证**：编译/静态审计通过；`AbstractTask` 完成与取消逻辑（R69LogicProbe）回归通过；界面路径按代码审查（无头环境不实例化 Minecraft 客户端屏幕）。

### 1.9 【低】`databaseHasNoCommittedRecord` 的只读检查环境 `env.close()` 失败只记 debug，可能残留 LMDB 映射使随后真实打开失败

- **位置**：`CesiumMod.java`（`databaseHasNoCommittedRecord`）。
- **成因**：正常打开守卫检查旧世界空库时临时创建只读 `Env`（`MDB_RDONLY_ENV | MDB_NOSUBDIR | MDB_NOLOCK`），不注册到 `OPEN_DATABASES`，`finally` 仅 `LOGGER.debug` 记录 `env.close()` 失败并继续返回检查结果。Windows 上 `env.close()` 失败表示文件仍被映射；若随后判定非空并进入 `openDBLocked` 创建正常 `LMDBInstance`，同一文件会被 `ERROR_USER_MAPPED_FILE` 拒绝，且此映射没有重试/清理路径，只能重启进程。
- **修改**：`finally` 中 `env.close()` 失败改为 error 日志并抛出 `IllegalStateException`，明确拒绝在映射可能仍存活时继续打开，并给出重启后重试提示；正常关闭路径不变。客户端预检仍按原有 `catch (Throwable)` 记录日志后交由服务端/正常打开路径给出明确失败信息。
- **验证**：编译/静态审计与服务端打开/转换 E2E 通过（该路径为罕见 native close 失败分支，未在普通测试中强制触发）。

## 2. 验证结果（0.3.24）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **142 项 0 失败**；26.4/26.4.1 各 **143 项 0 失败**（`e2e/r70/logs/audit-*.log`；因 `stopServer` 的 HEAD/TAIL 注入合并为 1 个 `@WrapMethod`，检查项分别较 R69 的 144/145 少 2）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r70/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4.1/26.4 各 7 个、共 198 断言 0 失败（`e2e/r70/logs/probes-*.log`）。
- **逻辑探针**：`R69LogicProbe` 回归 **26/26** `R69_LOGIC_PROBE_ALL_OK`（`e2e/r70/logs/probe-R69LogicProbe-dist.log`）；`R70LogicProbe` **11/11** `R70_LOGIC_PROBE_ALL_OK`（`e2e/r70/logs/probe-R70LogicProbe-dist.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14** `R69_UPGRADE_LIFECYCLE_PROBE_ALL_OK`（`e2e/r70/logs/probe-R69UpgradeLifecycle-knot.log`）；`R67AnvilUpgradeProbe` **6/6** `R67_ANVIL_UPGRADE_PROBE_ALL_OK`（`e2e/r70/logs/probe-R67AnvilUpgrade-knot.log`，真实 Knot/Mixin 类加载器 + 0.3.24+26.1 jar）。
- **官方服务端 9 场景**：26.1 无 C2ME `R62_SERVER_ALL_OK` 32/32、26.1 同装 C2ME `R63_C2ME_SERVER_ALL_OK` 32/32、26.4.1 `R58_SERVER_ALL_OK` 32/32、26.2 `R59_SERVER_ALL_OK` 32/32（`e2e/r70/logs/server-*.log`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r70/logs/c2me-raw.log`）。
- **交付**：`update_delivery_0324.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。
- **F 盘终检**：`tools/sync_f_backup.py` → `F_BACKUP_SYNC_OK`（`e2e/r70/logs/f-backup-sync.log`）；`e2e/r70/verify_f_final.py` 对根 `USAGE.md` + 56 套目录共 **449 项**逐字节核对 0 不一致（`e2e/r70/logs/f-verify-final-2.log`）；56/56 目录 `sha256sum -c SHA256SUMS.txt` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r70/logs/f-sha256sum-all-2.log`）。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.24+26.4.1` | `cesium-26.4` / `mc/26.4` | `d5847c4`（0.3.24+26.4）→ `246abef`（0.3.24+26.4.1） |
| 26.4 | `0.3.24+26.4` | `cesium-26.4` / `mc/26.4` | `d5847c4` |
| 26.3 | `0.3.24+26.3` | `cesium-26.3` / `mc/26.3` | `8b1d8ea` |
| 26.2 | `0.3.24+26.2` | `cesium-26.2` / `mc/26.2` | `e92fc81` |
| 26.1.2 | `0.3.24+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `362d908` |
| 26.1.1 | `0.3.24+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `c4a0850` |
| 26.1 | `0.3.24+26.1` | `cesium-26.1` / `mc/26.1` | `296ed00` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.24+26.4.1` | 12,490,454 B / `b125d2a3898761eb4edba10b263cd2ecc0c58f0cabd0648854f8bf63d455fb8e` | 265,919 B / `7053c4824d438ab4734f4269d9984881f6d9d5fe16573fd5632587ae87501d01` | `35a97238b7eeed112e3ffc93e899086518b455c28ed8f215c68e96c097a0cbcf` | `7e3fb9b37b3cc8ff4145873c834a6cee3bebf0cbd97406ff880f643cc6e168e6` |
| 26.4 | `0.3.24+26.4` | 12,490,453 B / `1a0dbd6c49dedc45f9d1e597b9a46ced62f807b8c33b2be75790cd78f38b0d8e` | 265,919 B / `7053c4824d438ab4734f4269d9984881f6d9d5fe16573fd5632587ae87501d01` | `c8d8d77236c30a303f2123cea23d5fa5f5b36911ab1e8e9d308925c616bc344f` | `84790820e52e666f6d83bc69928511e485772e737d6ef0653162820ffd3198a6` |
| 26.3 | `0.3.24+26.3` | 12,490,405 B / `57f49f2848af706c280084449ec2a8d655c23c3b2ae959562f26f860382b4b15` | 265,637 B / `9fe9f09d23cf9f5692199c5686fe38d06c04e80d6ca255c349d1070e49e06ed2` | `d12b463698e699533b516152c9ecd00cb53a1fd1e1255ee3995ea6f9fa171d2b` | `d65bed86555cbc9c254d2ddda7be150e2d0c839daa926d709f739aae580edd29` |
| 26.2 | `0.3.24+26.2` | 12,490,350 B / `8d4327c10f671f762fa5df652bea17b29bcb54c4f383c6045676bf0fd751b546` | 264,976 B / `4d843621a9dc8c69e619b68a11ac9e8df7dd2488c5e7a4ca0522ed12846da55e` | `ef4d5bb03a04030181672ea9da02abfe8f2f82eb117ed401f14c5af61e299bc7` | `a7a3020fc34787864049d170ec6267babca1d079746d2537026c417c72b4ce86` |
| 26.1.2 | `0.3.24+26.1.2` | 12,490,420 B / `6eec1e607d91318a1dc798617bdfa45b366000002083670fe12ae92bdcd1ce32` | 265,776 B / `2ae7def37a593a12e3d762982728101fa01a5319e0eb1db102f18481b93c2e10` | `ec7360b43bad3b0dff9ff1a6e0a6ad7b31b7679f3878da53644f7579d370f11b` | `682cdaa6cf0e8c8747ed4e6ee5928b26e2b9e3ec4eaccfbd6aa17afc8b601985` |
| 26.1.1 | `0.3.24+26.1.1` | 12,490,419 B / `139dfe48801e9eb07b61756716556900573d640de9af7c8b527c0378138e6034` | 265,776 B / `2ae7def37a593a12e3d762982728101fa01a5319e0eb1db102f18481b93c2e10` | `074f3d22b8fabe6a55d34204dfb298e579cfc307a2f4793591a532957627c59f` | `6c0ad8d178aacb3ac64c57ae27c945c436986c9bca63e7db99cd00530ed04d3d` |
| 26.1 | `0.3.24+26.1` | 12,490,417 B / `3e9ac68484cffbc21624ba67046ffbedac6ca19e63934453a0ac87c04b6992d5` | 265,776 B / `2ae7def37a593a12e3d762982728101fa01a5319e0eb1db102f18481b93c2e10` | `d5e043e0f83ee8b1ac76bf47e95c923737ccdfdbb134e1d4c3356b1d25f5dd32` | `5c7adc242413450918976366a1b76516bfcd42ca0e483bb8b320e41be99d4f9f` |

- 根文档：`USAGE.md` 30,885 B `d1a48b133ddee9e3f2292085662ed8f7b1e406d17d411b7619896f5eaf2976e3`；`README.md` 16,822 B `af83e9f241744a1c4429b2a7aac2e9070b2078d782781ba6bc28f282399309b3`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `979a68a1255cc30d59b83b5d996c7901e88e4042daa66100cfce58a92cad7b2a`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub**（`daqwq/cesium-fork`，2026-12-31）：共 **56 个 Release、224 个附件**（历史 0.3.17–0.3.23 各 7 共 49 个全部保留，新建 7 个 `0.3.24` Release 各 4 附件）；0.3.24 的 28 个附件 sha256 digest 与桌面/本地文件全部一致；7 个分支 HEAD 与本地发布仓一致；7 个 0.3.24 标签指向正确提交（`mc/26.4` 双提交 `d5847c4` / `246abef`）；`main` 含 `docs/R70-AUDIT-FIX.md`、`docs/R69-AUDIT-FIX.md`、`docs/R68-AUDIT-FIX.md`、`docs/R67-AUDIT-FIX.md`、`USAGE.md`、`CHANGELOG.md`，`MOD-DESCRIPTION.md` 与 `PUBLISHING.md` 为 404（`e2e/r70/verify_github.py` → `e2e/r70/logs/verify-github.log`，`VERIFY_GITHUB_OK`）。
- **发布过程说明**：本轮 `python tools/publish_github.py` 一次运行完成 main 更新、7 个分支/标签刷新或创建、7 个 Release 创建与 28 个附件上传，输出 `PUBLISH_GITHUB_OK`（`e2e/r70/logs/publish-github.log`；git push 使用已加入的 `-c http.version=HTTP/1.1` 与 `-c http.sslVerify=false` 配置）；`tools/publish_github.py` 的 `SOURCE_MAP`/`refresh_264_branch` 与 `e2e/r70/verify_github.py` 已更新到 0.3.24（后者同时修正旧校对脚本漏查最新 tag、重复历史 tag 和附件计数的问题）。
- **F 盘备份**（`F:\mod\cesium-fork`）：`tools/sync_f_backup.py` 输出 `F_BACKUP_SYNC_OK`（`e2e/r70/logs/f-backup-sync.log`）；七个 MC 目录顶层为 `0.3.24+<mc>` 的 8 文件，原 `0.3.23` 已归档为 `<mc>/0.3.23/`（每 MC 顶层 + `0.3.17`–`0.3.23` 七个归档 = 8 套，合计 **56 套目录**）；根 `USAGE.md` 与桌面一致；全部 56 个目录每套恰好 8 文件且无 `PUBLISHING.md`/`USAGE.md`；`e2e/r70/verify_f_final.py` 逐字节核对根 USAGE + 56×8 共 **449 项 0 不一致**（0.3.23 归档的 release.zip 先与 GitHub Release 资产 SHA-256 digest 核对一致，再用其展开成员校验其余 7 文件；`e2e/r70/logs/f-verify-final-2.log`）；56/56 目录逐一 `sha256sum -c SHA256SUMS.txt` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r70/logs/f-sha256sum-all-2.log`；虚拟盘偶发同名缓存串读时脚本清缓存、等待 1 秒并重试，最终 56/56 通过）；同步期间上传任务库新增 106 条上传全部 status=5，独立验证阶段无写入。
  - **同步安全加固（R70 实测）**：123云盘 `unlink()` 返回后本地 `exists()` 立即为假但远端删除仍在队列中，原 `batch_write()` 删除后约 0.3 秒就创建同名文件会与远端删除竞态。R70 把删除后等待改为固定 **15 秒**，每个文件写入后至少 **1.2 秒** settle（避免按 basename 共用的 `MountCache` 在异步上传消费前被下一目录同名文件覆盖），并在 `snapshot_and_archive()` 读取顶层清单/文件前清理对应 basename 缓存；继续遵守删除旧文件→等待→`open('xb')` 新建→校验红线。

