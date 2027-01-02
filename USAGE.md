# Cesium 使用说明（Minecraft 26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1 · Fabric）

> 本文件是 **26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1 共用的唯一使用说明**（客户端 + 专用服务器；26.4 与 26.4.1 两版 jar 均同时兼容 Minecraft 26.4 与 26.4.1，推荐使用最新的 0.3.17+26.4.1；26.1 / 26.1.1 / 26.1.2 为独立版本，请分别使用对应的 Release）。以后新增支持的 Minecraft 版本时，**直接更新本文件**（主要是下面的版本对应表），不再为单个版本复制 `USAGE.md`。

客户端和专用服务器用的是**同一个 jar**，但不同 Minecraft 版本必须用对应 Release 的 jar，**不能混用**：

| 你的 Minecraft 版本 | GitHub Release | 主 jar | SHA-256 |
|---|---|---|---|
| **26.4.1**（推荐，兼容 26.4） | [0.3.34+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34%2B26.4.1) | `cesium-fabric-0.3.34+26.4.1.jar` | `bf41e00c9c13f58098ed56109a8d66e56e5892a4fdab89b5b18638be8b34afbd` |
| **26.4**（初版，兼容 26.4.1） | [0.3.34+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34%2B26.4) | `cesium-fabric-0.3.34+26.4.jar` | `067004faf480ea9471732d63633586e600a03e10214c932307496935d5e62b09` |
| **26.3** | [0.3.34+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34%2B26.3) | `cesium-fabric-0.3.34+26.3.jar` | `0f998a2d2f621a83d4507a5a5ea367cc822840c218019f9c788c92d01e982518` |
| **26.2** | [0.3.34+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34%2B26.2) | `cesium-fabric-0.3.34+26.2.jar` | `340be82bbc045f17ac704b256ddd44dd3cce5f5b27bb4452d6ecf65d9d3b0089` |
| **26.1.2** | [0.3.34+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34%2B26.1.2) | `cesium-fabric-0.3.34+26.1.2.jar` | `30d24cba248309026e20c5202135f65e10b774e1243b0b353c15a0c5087a658f` |
| **26.1.1** | [0.3.34+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34%2B26.1.1) | `cesium-fabric-0.3.34+26.1.1.jar` | `59aad37618fb4916eba90066df7401aa5c27f2aa15c87c5f2f730ef2a4382c5c` |
| **26.1** | [0.3.34+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34%2B26.1) | `cesium-fabric-0.3.34+26.1.jar` | `c4753425363f673760b62c717dfa9f660ef7ca58dbc740a08a34e8f2270148bb` |

> **C2ME-fabric 兼容说明**：自 0.3.18（R64，2026-12-30）起，全部七个版本（26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1）均已移除 `breaks: c2me` 并带可选 C2ME 兼容层，可与 C2ME-fabric 同时使用（C2ME 接管区块 IO 时仍以 Cesium LMDB 为唯一活库，不读写 `.mca`）。

> **0.3.19 / R65 C2ME 修复**：修复与 C2ME-fabric 同装时同一 worker 写后立即读可能读到旧值的问题（区块/POI/实体读写全部优先读取尚未落盘的 staged 数据），并在关闭存储时排空写入链并刷盘，避免关服丢失最后写入；数据格式不变，可直接用 0.3.19 jar 替换 0.3.18 jar。

> **0.3.20 / R66 数据安全与 C2ME 修复（2026-12-30）**：① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。数据格式不变，可直接用 0.3.20 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.21 / R67 缺陷修复（2026-12-30）**：① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。数据格式不变，可直接用 0.3.21 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.22 / R68 缺陷修复（2026-12-30）**：① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。数据格式不变，可直接用 0.3.22 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.23 / R69 缺陷修复（2026-12-31）**：① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。数据格式不变，可直接用 0.3.23 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.24 / R70 缺陷修复（2026-12-31）**：① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。数据格式不变，可直接用 0.3.24 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.25 / R71 缺陷修复（2026-12-31）**：① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。数据格式不变，可直接用 0.3.25 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.26 / R72 缺陷修复（2027-01-01）**：① 已完成的转换不再被重跑覆盖（高）：对已提交过记录、无 .converting 标记的 Cesium 世界再次执行 Anvil→Cesium（手动重跑，或 auto_convert / `--cesiumConvertTo cesium` 对旁有 Anvil 快照的已完成世界触发）时，旧实现按 FILL_MISSING 把 Anvil 快照里“库中缺失”的记录全部补回——游戏里已删除的实体/POI 等记录会被旧快照复活；现在新增 CesiumMod.isFinishedConversion，DatabaseConvert 对已完成单元不再导入，仅按 .skipped 清单重试之前被跳过的记录（IWorldStorage.setFillRestriction 限定可写键，完成后清除限制），needsFreshDatabase 改由 openRefusal 推导（MISMATCH 不再触发转换），auto_convert 不再对已完成世界重复转换；② 空 region 文件壳不再被判为中断转换（中）：维度目录里只有全零的空 .mca 壳（无任何已分配区块）时，旧判定把“空壳 + 空库”当作 EMPTY_LEFTOVER 拒绝打开；新增 hasVanillaChunkRecords/regionFileHoldsChunks（读取 region 头部扇区表），空壳 + 空库视为已完成的空转换，世界可正常打开且不触发转换；③ 已分配但读不出的区块不再被静默丢弃（中）：RegionFileStorage.cesium$getBytes 在区块于 region 头部已分配、但数据读不出来时原先返回 null（被当作“不存在”：不计入跳过数、不写 .skipped 清单，之后 Cesium→Anvil 导出还会把这段原始数据删掉）；现在抛出 IOException，使它按不可读记录计入 skipped 并进入 .skipped 清单受 MIRROR 保护；④ zstd 原生上下文池化（中，C2ME）：ZSTDCompressor 原按线程 ThreadLocal 持有 ZSTDContext，C2ME 兼容路径每条记录一个新虚拟线程，导致原生压缩/解压上下文反复创建销毁；改为进程级空闲池（ConcurrentLinkedDeque，上限 max(4, 2×CPU 核数)），ZSTDContext 重写为按用途/字典惰性创建、注册清理器后再配置、close() 幂等；⑤ Cesium→Anvil 导出跳过空单元（低-中）：已注册但从未生成任何数据的维度/玩家目录（无库文件或库里没有记录）原先使导出任务失败，新增 CesiumMod.hasNothingToExport，空源守卫与两个拷贝阶段均跳过这类单元；⑥ KVDatabase 子库缺失判定收紧（低）：只有 Dbi.KeyNotFoundException 才视为“子库不存在”，其他 LmdbException 原样抛出（不再被误当成空库继续）；LMDB 读失败时 getValueRaw 抛出 CorruptDataException 而不是返回 null（null 只表示记录不存在）；新增 tryStageChangeRaw/specName；⑦ zstd 帧带内容校验和（低，格式向后兼容）：压缩上下文开启 setChecksum(true)，新写入的帧末尾带 4 字节内容校验，读取时可发现比特损坏；旧的无校验帧仍正常解压；⑧ 存储包装与压实更严格（低）：CesiumWorldStorage 的 set 在写入被暂存器拒绝时抛出带子库名的 IllegalStateException（不再静默吞掉）；DatabaseCompact 在 atomicReplace 之前对 .copy 文件 fsync；⑨ C2ME cesium$synchronize 在数据库已关闭时返回已完成的 future（低，C2ME）：原先返回失败 future，使 stopServer 阶段的世界清理流程被中断。数据格式向后兼容，可直接用 0.3.26 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.27 / R73 缺陷修复（2027-01-01）**：① 目录枚举 fail-closed（高）：FileHelper.traverseFiles 原用 Files.isDirectory 预检，属性读取失败被吞掉返回 false（当作目录不存在/为空）：getAllKeys 枚举不到该目录的任何记录、不计跳过、不写 .skipped 清单，转换仍报成功（之后 Cesium→Anvil 导出还会删掉仅存的 Anvil 记录）；现改用 readAttributes，仅 NoSuchFileException 视为缺失，其他 IOException 上抛（traverseFilesSafe 以原错误信息中止转换）；② 已完成转换的重试不再写 .converting 标记（中）：R72 的重试路径（只重试 .skipped 清单键）仍调用 markConversionStarted，取消/失败后标记残留：世界被 IN_PROGRESS 拒开，下次重跑因标记存在被判“未完成”而走整库 FILL_MISSING，把游戏内已删记录从旧 Anvil 快照复活；现仅非重试路径写/删标记（finishedBefore 时跳过 markConversionStarted/finishConversion）；③ 关闭失败时不再按“已完成”重写跳过清单（中低）：copy 成功但随后的 close/final flush 失败时，finally 仍以 completed=true 调用 persistSkippedManifest（替换旧清单、丢弃仍需保护的跳过记录）；现以 completed && phaseFailure == null 判定（失败时合并保留）；④ hasNothingToExport 不再把残留清单/空壳当数据（低）：仅剩 .skipped 清单（无库）或只有空 .mca 壳（无库）的单元原先使导出整世界失败；现清单存在本身不算可导出数据、维度以 hasVanillaChunkRecords 判“有原版数据”，空单元正常跳过导出；⑤ --recreateRegionFiles 对 --cesiumConvertTo anvil 也先拒绝（低中）：原先前置拒绝只看“将转成 Cesium”，对已是 Cesium 的世界执行 --cesiumConvertTo anvil 会先跑完 TO_ANVIL 导出（改写 Anvil 文件）才在后置检查拒绝并称“未做改动”；现前置条件加入 isCesiumWorld(levelAccess)；⑥ 0 字节 Cesium 数据库被判 EMPTY（低中）：committedRecordsState 对 0 字节库的只读打开失败判 UNREADABLE（=有数据），打开守卫放行、auto_convert 不修，LMDBInstance 又把同一文件当新库初始化，导致原版数据旁出现全新空库；现 size==0 直接判 EMPTY（有原版数据时按 EMPTY_LEFTOVER 拒绝并需要转换）；⑦ 原始 region 头部已分配但被原版清零的条目计入跳过（低）：原版 RegionFile 构造器会把无效位置表项（扇区<2 重叠头部、长度 0、越界）清零，hasChunk/getChunkDataInputStream 对这些槽位答“不存在”；AnvilData 现缓存原始 4096 字节位置表的分配位，get 返回 null 而原始头部非零时抛 IOException，使其计入 skipped 并写入清单受 MIRROR 保护；⑧ looksLikeDimensionStorage / isCesiumWorld 严格属性检查（低）：改用 readAttributes/existsStrict，属性读取失败按“是维度目录/是 Cesium 世界”fail-closed；⑨ StringSerializer 严格 UTF-8 解码（低）：new String(bytes, UTF_8) 把畸形字节替换为 U+FFFD 后“成功”返回，损坏的统计/进度记录从不进隔离区且随后被新数据覆盖；现畸形输入抛 IOException，KVDatabase 按损坏记录隔离原始字节；⑩ LMDBInstance 新库判定改 readAttributes（低）：Files.exists 在属性读取失败时返回 false，会让已压实（compacted）的旧库被当作新库而把映射大小调回初始值；现仅 NoSuchFileException 视为新建；⑪ ZSTDDictionary 部分构造不再泄漏原生字典（低）：第二个原生字典创建或登记失败时关闭已创建的字典；⑫ ServerLevelLifecycle 不再关闭已装入 levels 的层级数据库（中）：createLevels 在 overworld 已 Map.put 之后失败（setInitialSpawn 或后续维度构造异常）时，原 closeOnFailure 把已装入层级的库也关掉，之后 stopServer 保存/关闭它们时写入已关闭环境并可能中断关服；现记录 (owner, db) 并跳过 levels.containsValue(owner) 的项（只关未装入的层级库），保留无参重载兼容；⑬ stopServer 异常路径也关闭层级数据库（中）：包装器 finally 新增 cesium$closeRemainingLevelDatabases()，stopServer 在自身关闭循环之前/之中抛异常时仍关闭剩余层级的库（幂等；记录 closeFlushFailed/teardownComplete），不再留下映射与未提交数据；⑭ DedicatedPlayerList 构造失败时关闭已打开的玩家库（低）：PlayerList.<init> 已打开 players.db，但 DedicatedPlayerList 之后加载坏 banned-players.json 等会抛非受检异常，服务器拿不到 playerList；新增 PlayerDatabaseHolder 访问器，由服务器 mixin 暂存该库并在 stopServer finally 无 list 时关闭。数据格式向后兼容，可直接用 0.3.27 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.28 / R74 缺陷修复（2027-01-01）**：① 客户端预检不再把不可读错误吞成“放行”（中）：clientRefusalComponent 的 catch-all 会把 R71/R73 严格守卫抛出的 UncheckedIOException（existsStrict）/IllegalStateException（只读检查环境关闭失败）当作无法判定返回 null，放行后集成服务器线程再抛同一错误变成 crash report；现提前捕获这两类异常并返回拒绝组件（新增语言键 cesium.refusal.unreadable），其余 Throwable 仍按原逻辑返回 null；② 进度清零顺序（低）：DatabaseConvert 三处提前返回先 totalElements 后 currentElement，阶段切换时渲染线程可见 current=N / total=0 的一帧进度条越界；改为 currentElement 先清零（与 copyAllElements 一致）；③ 跳过清单格式校验（低）：hasCompletedSkippedManifest 原先任何非空非 # 文本都算“转换已完成”，空库 + 任意 .skipped 文件即可绕过 EMPTY_LEFTOVER；现要求 kind<TAB>key 且 kind 已知、key 可解析（与 DatabaseConvert.readSkippedManifest 一致）；④ 维度目录严格过滤（低）：allDimensionStoragePaths/collectDimensionDirectories 的 dimensionsRoot、命名空间与子目录过滤改用 isDirectoryOrUnreadable，不可读目录不再被静默丢弃；⑤ 导出空单元判定（低）：hasNothingToExport 只看两种格式的数据库文件，另一格式的残留 .converting 标记不再让空单元导出被计数守卫误报（配置格式的标记仍由导出守卫按 IN_PROGRESS 拒绝）；⑥ 压实替换目录 fsync（低）：FileHelper.atomicReplace 在移动后对父目录 best-effort force(true)；⑦ symlink 目录枚举（中）：FileHelper.traverseFiles 改用 Files.list（不跟随链接的 Files.walk 对符号链接目录只返回链接本身、产出空流，symlink 的 region/poi/entities/data/stats/advancements 子库整批记录静默漏转）；⑧ traverseFilesSafe 错误消息（低）：traverseFiles 急切收集并在方法内把 UncheckedIOException 转为 IOException 原因抛出，消费期属性失败也得到调用方 onError 消息；⑨ zstd 上下文池上限原子化（中）：idleContexts 改 ArrayBlockingQueue(MAX_IDLE_CONTEXTS)，offer 失败即 close（原 ConcurrentLinkedDeque 的 size 检查+push 竞态可让池远超上限）；⑩ CompoundTagSerializer.scan 根标签预检（低）：根字节必须是 compound（类型 10），非 compound 根的 1 字节损坏值不再因 CollectFields 根 HALT 而“消耗完”被静默接受；⑪ 大压缩块帧流式解压（中）：声明大小 >8 MiB 且含压缩块的帧改走 decompressWithDeclaredSize 流式解码（从 64 KiB 按需增长到声明大小并精确校验长度），微小伪造帧不再先分配 256 MiB；⑫ LMDB 提交失败根因（低）：flushChangesInternal 重试耗尽时抛 RuntimeException("Could not commit transactions!", l)并去掉最后一次误导性的 trying again 日志；⑬ 损坏键长度（低）：ChunkPosSerializer/UUIDSerializer 校验 8/16 字节并抛 IllegalArgumentException，SerializingCursor.next 包装为 CorruptDataException；⑭ 世界升级器混合版本区域（中）：cesiumGetChunks 每区块一个 FileToUpgrade（vanilla upgrade() 在一个 FileToUpgrade 内遇到首个无需修复区块就短路后续区块，按区域分组会截断混合版本区域的升级）；⑮ stopServer 异常路径排空 worker（中低）：closeRemainingLevelDatabases 对未关闭的层级先 level.close() 排空 IOWorker（再由其 finally 关闭数据库），失败才回退直接 storage.close()。数据格式向后兼容，可直接用 0.3.28 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.29 / R75 缺陷修复（2027-01-01）**：① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。数据格式向后兼容，可直接用 0.3.29 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.30 / R76 缺陷修复（2027-01-01）**：① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。数据格式向后兼容，可直接用 0.3.30 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.31 / R77 缺陷修复（2027-01-02）**：① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。数据格式向后兼容，可直接用 0.3.31 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.32 / R78 缺陷修复（2027-01-02）**：① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。数据格式向后兼容，可直接用 0.3.32 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.33 / R79 缺陷修复（2027-01-02）**：① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。数据格式向后兼容，可直接用 0.3.33 jar 替换旧版 jar（升级前请备份世界）。

> **0.3.34 / R80 缺陷修复（2027-01-02）**：① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。数据格式向后兼容，可直接用 0.3.34 jar 替换旧版 jar（升级前请备份世界）。

这些版本的功能与修复内容完全相同（同属 0.3.34 系列）；各版本只是额外适配了对应 Minecraft 版本的底层接口变化（26.3、26.4 / 26.4.1、26.1.2、26.1.1、26.1），使用方式没有任何区别，因此下文不再按版本拆分。26.4 与 26.4.1 两版的 jar 逻辑一致，均同时兼容 Minecraft 26.4 与 26.4.1（26.4.1 为最新版号，26.4 作为初版保留）；26.1 / 26.1.1 / 26.1.2 / 26.2 同为旧版接口，源码逻辑一致（仅构建目标/版号不同，分别仅适用于对应 Minecraft 版本）。

校验：在对应 Release内执行 `sha256sum -c SHA256SUMS.txt`；Windows 可用 `certutil -hashfile cesium-fabric-0.3.34+<对应版本>.jar SHA256` 对照上表。

---

## 一、它是什么

Cesium 把原版 Minecraft 的 **Anvil**（`region/`、`poi/`、`entities/` 下的 `.mca` 区域文件）世界存储，换成 **LMDB + zstd** 压缩数据库：

- 每个维度一个库文件：`<世界>/dimensions/<命名空间>/<路径>/chunks.db`（明文模式为 `chunks.uncompressed.db`）
- 玩家数据一个库文件：`<世界>/players/players.db`
- 不改玩法：没有方块、物品、实体或网络内容，只是存储层

一个世界要么是**原版 Anvil 格式**，要么是 **Cesium 格式**。Cesium 可以在两种格式之间转换；转换是**手动操作**（单人维护界面），或者在专用服务器上启动时做。

## 二、安装（客户端与服务器通用）

| 项目 | 要求 |
|---|---|
| Minecraft | 26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1（26.4 与 26.4.1 两版 jar 均兼容 26.4 与 26.4.1；26.1 用 0.3.17+26.1、26.1.1 用 0.3.17+26.1.1、26.1.2 用 0.3.17+26.1.2；使用对应 Release 的 jar，见顶部版本对应表） |
| Fabric Loader | ≥ 0.20.1 |
| Java | 25 |
| Fabric API | **不需要**（不装也能用） |
| 不兼容 | moonrise（不要同时装；已兼容 C2ME-fabric） |

- 客户端：把对应 Release 的 jar（26.1 用 `cesium-fabric-0.3.34+26.1.jar`，26.1.1 用 `cesium-fabric-0.3.34+26.1.1.jar`，26.1.2 用 `cesium-fabric-0.3.34+26.1.2.jar`，26.4.1 用 `cesium-fabric-0.3.34+26.4.1.jar`（推荐，兼容 26.4.1 与 26.4），26.4 用 `cesium-fabric-0.3.34+26.4.jar`（初版，同样兼容 26.4.1 与 26.4），26.3 用 `cesium-fabric-0.3.34+26.3.jar`，26.2 用 `cesium-fabric-0.3.34+26.2.jar`）放进 `.minecraft/mods/`
- 专用服务器：把同一个 jar 放进 `<服务器目录>/mods/`
- 首次启动后会在游戏/服务器目录的 `config/cesium.json` 生成配置文件（首次无配置也可直接玩）
- **界面语言随游戏语言**（内置简体中文 / English；不依赖 Fabric API）
- **转换 / 切换配置 / 升级模组前请先备份世界**（见「七、备份」）

校验：在对应 Release内执行 `sha256sum -c SHA256SUMS.txt`（Windows 可用 `certutil -hashfile <jar 文件名> SHA256` 对照顶部版本对应表）。

---

## 三、客户端（单人游戏）

### 3.1 把已有世界转换为 Cesium

1. **备份世界**（世界列表 → 选中世界 →「编辑」→「进行备份」；或关闭游戏后直接复制 `saves/<世界名>` 文件夹）。
2. 进入「单人游戏」列表 → 选中世界 →「编辑」→ 点击新增的 **「Cesium 维护」** 按钮。
3. 在「Cesium 维护」界面点 **「Anvil → Cesium」**。
4. 出现进度屏（进度、当前层级、状态），可随时点「取消」。
5. 完成后自动回到世界列表，选中世界点「进入选中的世界」即可进入 Cesium 世界。

要点：

- **只补不覆盖**：Cesium 库里已存在的记录不会被 Anvil 覆盖；若想从 Anvil 完整重新导入，先删除旧的 Cesium 库再转换。
- 转换后**原来的 Anvil 文件保留不动**（不会删你的原版数据）。
- 大世界要放 SSD 上转：10 万区块约几秒；100 万区块在 SSD 上约数分钟（双向合计约 8 分钟），机械硬盘会慢很多。
- 转换期间不要同时用别的进程/客户端打开同一个世界。

### 3.2 日常进入世界

已转换的世界直接进入即可，读写由 Cesium 接管。

**F3 调试信息**：默认关闭。编辑 `config/cesium.json`，把 `show_debug_info` 的 `"value"` 改成 `true`，重启后按 **F3**：左列最上面会多出几行（中文界面标题为「Cesium 等级统计」，英文界面为 `Cesium level stats`）：

```
Cesium level stats
ms_depth: 3
ms_branch_pages: 5
ms_leaf_pages: 444
ms_entries: 8761
```

（F3 统计用非阻塞读取；某一帧服务端正在写盘时这几行可能暂时不显示，属正常。）

### 3.3 导出回 Anvil，以及“回到原版”

**导出（Cesium → Anvil）**：世界列表 → 编辑 →「Cesium 维护」→「Cesium → Anvil」。

- 这是**镜像**：Cesium 里有而 Anvil 没有的记录会写入 Anvil；Cesium 里没有而 Anvil 里有的记录会被删除。
- 例外：上次 Anvil → Cesium 转换时**被跳过、原样保留**的坏记录（记录在 `*.db.skipped` 里）不会被删。
- **导出后 Cesium 库仍然是活库**——游戏还会继续读它。想回到原版 Anvil 需要做下面的步骤。

**彻底回到原版 Anvil（卸载模组）**：

1. 先做一次「Cesium → Anvil」导出，确认 Anvil 数据完整（可看各维度 `region/` 下 `.mca` 文件，或进一次世界确认数据在）。
2. 关闭游戏。
3. 删除每个维度目录里的 `chunks.db`（或 `chunks.uncompressed.db`），以及 `players/players.db`。
4. 移除 `mods/` 里的 `cesium-fabric-...jar`。
5. 启动游戏。**只删库、不移除模组**会被“未转换”护栏拒绝进入，所以要先把模组移走。

### 3.4 进入世界时可能看到的提示及处理

进世界前 Cesium 会先检查世界；有问题时弹出「Cesium 无法打开此世界」并说明原因，不会让游戏崩溃：

| 提示（摘要） | 原因 | 怎么办 |
|---|---|---|
| 位于 … 的世界仍是原版 Anvil 格式 | 世界还没转换过 | 世界列表 → 编辑 → Cesium 维护 → 单点「Anvil → Cesium」 |
| … 的转换没有完成（仍存在 `.converting` 标记） | 上次转换被取消/中断/失败 | 重新做一次「Anvil → Cesium」继续（已导入的会保留）；若重跑仍失败，删掉损坏的 Cesium 库（保留 Anvil 源）再试 |
| … 存在但没有任何已提交的记录，而原版 Anvil 数据仍在 | 中断留下的空库 | 重新「Anvil → Cesium」，或先删掉这个空库 |
| 发现 `chunks.uncompressed.db`，但当前配置选择的是 `chunks.db`（或反过来） | 配置的压缩格式与现有库不一致（改过 `disable_compression`） | 恢复 `disable_compression` 的原值；确实要切换见 4.5 的流程 |
| 该世界正在执行 Cesium 维护任务（转换或压缩） | 维护任务还在跑 | 等任务结束，或先在维护界面取消任务再进 |
| 维度目录 … 还不能以 Cesium 打开 … | 主世界/下界/末地**之外**的自定义维度目录有问题 | 该维度仍在使用 → 去 Cesium 维护做转换；所属数据包/模组已删除 → 备份后删除该维度目录（连同其中的 `.converting` 文件）后重新进入 |

### 3.5 转换被跳过或失败时

- **有记录被跳过**（不中断转换）：源文件里读不出来的记录（坏的 NBT/JSON、截断文件等）会被跳过，源文件原样保留。结束时工作屏显示「Cesium 维护任务已完成，但有记录被跳过」和「已跳过 N 条无法读取的记录（源文件已保留）」，点「返回」。这些记录仍在 Anvil 源里——修好后再做一次「Anvil → Cesium」即可补齐（跳过清单会自动消失）。期间做 Cesium → Anvil 导出时，它们不会被删。
- **失败**：显示「Cesium 维护任务失败」+ 中文摘要 + 处置建议 + 原始错误。按处置提示修复后重试即可（常见：库文件损坏 → 删坏库重来；目录非空 → 清掉残留的 `.copy` 等）。
- **取消**：点「取消」会在单元之间停下（已完成的单元保留）。取消的 Anvil → Cesium 会留下 `.converting` 标记，世界在重新转换完成前保持拒绝打开。

### 3.6 「压缩数据库」按钮

维护界面的「压缩数据库」**只在开发环境（runClient / 开发构建）显示**，正式安装包不显示——这是预期行为。开发环境里它把玩家库和各维度 `chunks.db` 复制压缩后原子替换；取消只在单元边界生效。

### 3.7 局域网 / 联机

- **单人「对局域网开放」**：世界由主机（集成服务器）读写，按主机的世界格式走；加入的玩家**不需要装 Cesium**。
- **加入别人的服务器**：存储格式由服务器决定，客户端装不装都可以。

---

## 四、专用服务器

### 4.1 安装与首次启动

- 把对应 Release 的同一个 jar 放进 `<服务器目录>/mods/`；按「二、安装」准备好 Fabric Loader / Java 25。
- **`auto_convert` 默认 `true`**：服务器启动时发现世界还是原版 Anvil 格式，会**先自动转成 Cesium 再启动**。日志会依次出现：
  - `auto_convert is enabled and the world is still in vanilla Anvil format - converting it to Cesium ...`
  - `World conversion finished successfully.`（或有跳过记录时：`World conversion finished, but N unreadable source record(s) were skipped ...`）
  - 然后正常 `Done (...)` 启动完成
- 只自动做 **Anvil → Cesium** 这一个方向；已转换（已提交过记录）的世界后续启动不再重复转换，也不会从残留的 Anvil 快照“补回”记录（避免把游戏里已删除的记录复活）。只有之前因源文件损坏被跳过、记在 `*.db.skipped` 清单里的记录，会在下次转换时自动重试。
- 第一次启动大世界会多花转换时间：先备份世界，大世界放在 SSD 上。
- **关闭自动转换**：把 `config/cesium.json` 里 `auto_convert` 的 `"value"` 改为 `false`。此时世界未转换会**拒绝启动**：日志打印 `Refusing to start the server: ...` 一行原因和一行处理办法，进程以**退出码 1** 结束（不会生成 crash report）。

### 4.2 手动转换（启动参数）

在服务器启动命令的程序参数位置（`-jar` / 主类之后）加：

| 参数 | 作用 |
|---|---|
| `--cesiumConvertTo cesium` | 启动时先把 Anvil 世界转成 Cesium（已转换的世界不重新导入，只重试 `.skipped` 清单里之前被跳过的记录），完成后**继续正常启动服务器** |
| `--cesiumConvertTo anvil` | 启动时把 Cesium 库镜像导出到 Anvil 文件（Cesium 库保留、仍是活库），完成后继续正常启动服务器 |

- 值大小写不敏感（`cesium` / `anvil`）；写错会打印 `--cesiumConvertTo expects 'cesium' or 'anvil'` 并以退出码 1 退出。
- 转换失败时日志 `World conversion FAILED, the world was left partially converted!`，退出码 1，**不会**用半转换的世界启动。
- 有不可读记录被跳过时日志 `World conversion finished, but N unreadable source record(s) were skipped ...`——这不是失败，转换继续，那些记录保留在 Anvil 源里、自动跳过，后续可从备份/修复补回。
- 注意：这两个参数是「启动时先转换，然后继续启动服务器」，不是“转完就退出”。只想转换的话，看到 `World conversion finished successfully`（或 `Done (...)`）后停服（控制台 `stop`）即可。

### 4.3 其它启动参数

- `--forceUpgrade`：在 Cesium 世界上可用（对库里的记录做数据升级）；升级失败会报错并以退出码 1 拒绝启动。
- `--recreateRegionFiles`：在 Cesium 世界上**不支持**，会明确拒绝（`--recreateRegionFiles is not supported on a Cesium world`）并以退出码 1 退出。需要重建区域文件请先导出回 Anvil，再按原版方式操作。

### 4.4 运维注意

- **备份**：停服后复制整个世界文件夹（转换前、改配置前、升级模组前）。
- **不要用两个进程同时打开同一个世界**：数据库本身没有跨进程锁（靠 Minecraft 的 `session.lock` 拦），服务器运行中也不要手动复制/修改世界目录。
- 世界目录里与 Cesium 有关的文件：
  - `dimensions/<命名空间>/<路径>/chunks.db`（明文模式 `chunks.uncompressed.db`）——各维度数据
  - `players/players.db`——玩家数据（物品、统计、进度）
  - `*.converting`——转换进行中的标记；转换成功后自动删除（存在时世界会被拒绝打开）
  - `*.db.skipped`——被跳过的坏记录清单（键列表）；修好源文件重新转换成功后自动消失
  - `*.db.corrupt/`（例如 `chunks.db.corrupt/`）——读不出来/解压失败的记录原始字节的隔离副本（排查或手工恢复时使用；可安全删除，但删了就没法再从里面找回数据）
- 服务器拒绝启动时，看日志里 `Refusing to start the server: ...` 那一行：它会说明原因，以及解决办法（通常是 `auto_convert` 或 `--cesiumConvertTo cesium`）。
- 数据库按需自动扩容（每次约 9 MiB）；首次往大世界写入时会多次扩容，属正常。

### 4.5 切换压缩格式（`disable_compression`）——一般不要动

`disable_compression: true` 会把数据库文件改成 `chunks.uncompressed.db` / `players.uncompressed.db`（不压缩：写入更快、占用更大）。两种格式不能共存；配置与现有文件不符时会被拒绝打开。

如果确实要切换（**先备份**）：

1. 先做一次 `--cesiumConvertTo anvil`（把当前 Cesium 数据镜像回 Anvil，让 Anvil 是最新的）；
2. 停服，改 `config/cesium.json` 里的 `disable_compression`；
3. 删除旧的 Cesium 库文件（各维度 `chunks.db`、`players/players.db`）；
4. 启动（`auto_convert=true` 会自动从 Anvil 转成新格式，或用 `--cesiumConvertTo cesium`）；
5. 确认能进入世界、数据完整后，旧的 Anvil 文件可按需清理。

**明文模式注意**：`disable_compression=true` 转换后首次保存量很大，可能触发原版 60 秒 watchdog 杀服——把 `server.properties` 的 `max-tick-time` 设为 `-1`（或调大）。

### 4.6 配置项 `config/cesium.json`

每个字段是 `{"value": …, "comment": "…"}`，只改 `value`，改完重启生效。

| 字段 | 默认 | 说明 |
|---|---|---|
| `log_map_grows` | `false` | 数据库扩容时输出日志（排障用） |
| `show_debug_info` | `false` | 客户端按 F3 显示 Cesium 统计 |
| `zstd_compression_level` | `8` | zstd 级别 1–22；越低越快、压缩率越低，越高越省空间、写入越慢 |
| `zstd_use_dictionary` | `true` | 用内置字典提升压缩率 |
| `disable_compression` | `false` | 危险：关闭压缩、换用 `*.uncompressed.db`，见 4.5 |
| `force_save_after_tick` | `false` | 危险：每个 tick 都强制保存全部数据，明显降低性能（排障用） |
| `auto_convert` | `true` | 专用服务器启动时自动 Anvil → Cesium（见 4.1） |

不确定怎么调就保持默认：默认值适合大多数场景。

---

## 五、常见问题（FAQ）

**会丢数据吗？**
设计上不会：Anvil → Cesium 是“只补不覆盖”；Cesium → Anvil 是镜像，但保护被跳过的坏记录；转换失败/取消都会留在标记状态，世界不会以半成品启动。尽管如此，任何转换、改配置、换模组版本前都**先备份世界**。

**异常断电 / 强杀后怎么办？**
重新启动：若世界因 `.converting` 标记被拒，再做一次对应的转换续上（已完成的记录会保留）。强杀可能留下 `<uuid>.dat.tmp`；下次执行 Cesium → Anvil 导出时会自动清理（不影响数据）。

**需要 Fabric API 吗？**
不需要。只装 Fabric Loader 就能用（界面中英文都正常）。

**能装 moonrise / c2me 吗？**
moonrise 不能（模组声明不兼容）。C2ME-fabric 自 0.3.18（R64，2026-12-30）起全部七个版本均已支持同时使用（已移除不兼容声明并带可选兼容层，C2ME 接管区块 IO 时仍以 Cesium LMDB 为唯一活库、不产生/修改 `.mca`）。

**怎么确认转换是否成功？**
维护界面完成后会自动回到世界列表；日志有 `World conversion finished successfully`；进世界后可以开启 `show_debug_info` 用 F3 看 `Cesium level stats` 的条目数。

**为什么 F3 没有 Cesium 统计？**
`show_debug_info` 默认关闭，要改 `config/cesium.json` 里的 `"value": true` 并重启。

**「压缩数据库」按钮在哪？**
只在开发环境显示，正式安装包没有（预期）。

**升级模组版本要重新转换吗？**
一般把 `mods/` 里的 jar 换成对应 Minecraft 版本的新版本即可，数据不需要重新转换；升级前先备份世界、停服替换。

**从旧版本升级到新版本要注意什么？**
把 `mods/` 里的 jar 换成对应新版本的 jar 即可（例如 26.1 用 `cesium-fabric-0.3.34+26.1.jar`；26.1.1 用 `cesium-fabric-0.3.34+26.1.1.jar`；26.1.2 用 `cesium-fabric-0.3.34+26.1.2.jar`；26.4.1 用 `cesium-fabric-0.3.34+26.4.1.jar`（推荐），或 26.4 初版 `cesium-fabric-0.3.34+26.4.jar`，两者均同时兼容 Minecraft 26.4.1 与 26.4；26.3 用 `cesium-fabric-0.3.34+26.3.jar`），Cesium 库数据不需要重新转换（库格式未变）。首次用新版本（如 26.3、26.4 / 26.4.1）打开旧版本（如 26.2、26.3、26.4）的世界时，游戏会按原版机制做一次数据升级（DataFixer），大世界可能明显变慢，这属于原版行为（不装 Cesium 同样如此）；建议提前备份并耐心等待，或先在原版新版本里运行一次 `--forceUpgrade`。不同 Minecraft 版本的 jar 不能混用。

---

## 六、卸载 / 回到原版（快速回顾）

1. 维护界面（或 `--cesiumConvertTo anvil`）做一次「Cesium → Anvil」导出；
2. 关闭游戏 / 停服；
3. 删除各维度 `chunks.db`（或 `.uncompressed.db`）与 `players/players.db`；
4. 移除 `mods/` 里的 Cesium jar；
5. 启动。之后就是原版 Anvil 世界。

---

## 七、备份

- **单人**：世界列表 → 选中世界 →「编辑」→「进行备份」（备份到 `backups/`）；或关闭游戏后直接复制 `saves/<世界名>` 文件夹。
- **服务器**：**停服后**复制整个世界文件夹（`world/`，名字取决于 `server.properties` 的 `level-name`）。
- 需要备份的时机：转换前、切换压缩格式前、升级模组前、改 `disable_compression` 前。
