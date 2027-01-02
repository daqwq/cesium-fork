# Changelog（Cesium 26.4 / 26.4.1 移植修复版）

## 0.3.34+26.4（2027-01-02，R80）

- 版本号由 `0.3.33+26.4` 更新为 `0.3.34+26.4`（内容更新自动升版）。
- ① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。

## 0.3.33+26.4（2027-01-02，R79）

- 版本号由 `0.3.32+26.4` 更新为 `0.3.33+26.4`（内容更新自动升版）。
- ① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。

## 0.3.32+26.4（2027-01-02，R78）

- 版本号由 `0.3.31+26.4` 更新为 `0.3.32+26.4`（内容更新自动升版）。
- ① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。

## 0.3.31+26.4（2027-01-02，R77）

- 版本号由 `0.3.30+26.4` 更新为 `0.3.31+26.4`（内容更新自动升版）。
- ① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。

## 0.3.30+26.4（2027-01-01，R76）

- 版本号由 `0.3.29+26.4` 更新为 `0.3.30+26.4`（内容更新自动升版）。
- ① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。

## 0.3.29+26.4（2027-01-01，R75）

- 版本号由 `0.3.28+26.4` 更新为 `0.3.29+26.4`（内容更新自动升版）。
- ① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。

## 0.3.28+26.4（2027-01-01，R74）

- 版本号由 `0.3.27+26.4` 更新为 `0.3.28+26.4`（内容更新自动升版）。
- ① 客户端预检不再把不可读错误吞成“放行”（中）：clientRefusalComponent 的 catch-all 会把 R71/R73 严格守卫抛出的 UncheckedIOException（existsStrict）/IllegalStateException（只读检查环境关闭失败）当作无法判定返回 null，放行后集成服务器线程再抛同一错误变成 crash report；现提前捕获这两类异常并返回拒绝组件（新增语言键 cesium.refusal.unreadable），其余 Throwable 仍按原逻辑返回 null；② 进度清零顺序（低）：DatabaseConvert 三处提前返回先 totalElements 后 currentElement，阶段切换时渲染线程可见 current=N / total=0 的一帧进度条越界；改为 currentElement 先清零（与 copyAllElements 一致）；③ 跳过清单格式校验（低）：hasCompletedSkippedManifest 原先任何非空非 # 文本都算“转换已完成”，空库 + 任意 .skipped 文件即可绕过 EMPTY_LEFTOVER；现要求 kind<TAB>key 且 kind 已知、key 可解析（与 DatabaseConvert.readSkippedManifest 一致）；④ 维度目录严格过滤（低）：allDimensionStoragePaths/collectDimensionDirectories 的 dimensionsRoot、命名空间与子目录过滤改用 isDirectoryOrUnreadable，不可读目录不再被静默丢弃；⑤ 导出空单元判定（低）：hasNothingToExport 只看两种格式的数据库文件，另一格式的残留 .converting 标记不再让空单元导出被计数守卫误报（配置格式的标记仍由导出守卫按 IN_PROGRESS 拒绝）；⑥ 压实替换目录 fsync（低）：FileHelper.atomicReplace 在移动后对父目录 best-effort force(true)；⑦ symlink 目录枚举（中）：FileHelper.traverseFiles 改用 Files.list（不跟随链接的 Files.walk 对符号链接目录只返回链接本身、产出空流，symlink 的 region/poi/entities/data/stats/advancements 子库整批记录静默漏转）；⑧ traverseFilesSafe 错误消息（低）：traverseFiles 急切收集并在方法内把 UncheckedIOException 转为 IOException 原因抛出，消费期属性失败也得到调用方 onError 消息；⑨ zstd 上下文池上限原子化（中）：idleContexts 改 ArrayBlockingQueue(MAX_IDLE_CONTEXTS)，offer 失败即 close（原 ConcurrentLinkedDeque 的 size 检查+push 竞态可让池远超上限）；⑩ CompoundTagSerializer.scan 根标签预检（低）：根字节必须是 compound（类型 10），非 compound 根的 1 字节损坏值不再因 CollectFields 根 HALT 而“消耗完”被静默接受；⑪ 大压缩块帧流式解压（中）：声明大小 >8 MiB 且含压缩块的帧改走 decompressWithDeclaredSize 流式解码（从 64 KiB 按需增长到声明大小并精确校验长度），微小伪造帧不再先分配 256 MiB；⑫ LMDB 提交失败根因（低）：flushChangesInternal 重试耗尽时抛 RuntimeException("Could not commit transactions!", l)并去掉最后一次误导性的 trying again 日志；⑬ 损坏键长度（低）：ChunkPosSerializer/UUIDSerializer 校验 8/16 字节并抛 IllegalArgumentException，SerializingCursor.next 包装为 CorruptDataException；⑭ 世界升级器混合版本区域（中）：cesiumGetChunks 每区块一个 FileToUpgrade（vanilla upgrade() 在一个 FileToUpgrade 内遇到首个无需修复区块就短路后续区块，按区域分组会截断混合版本区域的升级）；⑮ stopServer 异常路径排空 worker（中低）：closeRemainingLevelDatabases 对未关闭的层级先 level.close() 排空 IOWorker（再由其 finally 关闭数据库），失败才回退直接 storage.close()。

## 0.3.27+26.4（2027-01-01，R73）

- 版本号由 `0.3.26+26.4` 更新为 `0.3.27+26.4`（内容更新自动升版）。
- ① 目录枚举 fail-closed（高）：FileHelper.traverseFiles 原用 Files.isDirectory 预检，属性读取失败被吞掉返回 false（当作目录不存在/为空）：getAllKeys 枚举不到该目录的任何记录、不计跳过、不写 .skipped 清单，转换仍报成功（之后 Cesium→Anvil 导出还会删掉仅存的 Anvil 记录）；现改用 readAttributes，仅 NoSuchFileException 视为缺失，其他 IOException 上抛（traverseFilesSafe 以原错误信息中止转换）；② 已完成转换的重试不再写 .converting 标记（中）：R72 的重试路径（只重试 .skipped 清单键）仍调用 markConversionStarted，取消/失败后标记残留：世界被 IN_PROGRESS 拒开，下次重跑因标记存在被判“未完成”而走整库 FILL_MISSING，把游戏内已删记录从旧 Anvil 快照复活；现仅非重试路径写/删标记（finishedBefore 时跳过 markConversionStarted/finishConversion）；③ 关闭失败时不再按“已完成”重写跳过清单（中低）：copy 成功但随后的 close/final flush 失败时，finally 仍以 completed=true 调用 persistSkippedManifest（替换旧清单、丢弃仍需保护的跳过记录）；现以 completed && phaseFailure == null 判定（失败时合并保留）；④ hasNothingToExport 不再把残留清单/空壳当数据（低）：仅剩 .skipped 清单（无库）或只有空 .mca 壳（无库）的单元原先使导出整世界失败；现清单存在本身不算可导出数据、维度以 hasVanillaChunkRecords 判“有原版数据”，空单元正常跳过导出；⑤ --recreateRegionFiles 对 --cesiumConvertTo anvil 也先拒绝（低中）：原先前置拒绝只看“将转成 Cesium”，对已是 Cesium 的世界执行 --cesiumConvertTo anvil 会先跑完 TO_ANVIL 导出（改写 Anvil 文件）才在后置检查拒绝并称“未做改动”；现前置条件加入 isCesiumWorld(levelAccess)；⑥ 0 字节 Cesium 数据库被判 EMPTY（低中）：committedRecordsState 对 0 字节库的只读打开失败判 UNREADABLE（=有数据），打开守卫放行、auto_convert 不修，LMDBInstance 又把同一文件当新库初始化，导致原版数据旁出现全新空库；现 size==0 直接判 EMPTY（有原版数据时按 EMPTY_LEFTOVER 拒绝并需要转换）；⑦ 原始 region 头部已分配但被原版清零的条目计入跳过（低）：原版 RegionFile 构造器会把无效位置表项（扇区<2 重叠头部、长度 0、越界）清零，hasChunk/getChunkDataInputStream 对这些槽位答“不存在”；AnvilData 现缓存原始 4096 字节位置表的分配位，get 返回 null 而原始头部非零时抛 IOException，使其计入 skipped 并写入清单受 MIRROR 保护；⑧ looksLikeDimensionStorage / isCesiumWorld 严格属性检查（低）：改用 readAttributes/existsStrict，属性读取失败按“是维度目录/是 Cesium 世界”fail-closed；⑨ StringSerializer 严格 UTF-8 解码（低）：new String(bytes, UTF_8) 把畸形字节替换为 U+FFFD 后“成功”返回，损坏的统计/进度记录从不进隔离区且随后被新数据覆盖；现畸形输入抛 IOException，KVDatabase 按损坏记录隔离原始字节；⑩ LMDBInstance 新库判定改 readAttributes（低）：Files.exists 在属性读取失败时返回 false，会让已压实（compacted）的旧库被当作新库而把映射大小调回初始值；现仅 NoSuchFileException 视为新建；⑪ ZSTDDictionary 部分构造不再泄漏原生字典（低）：第二个原生字典创建或登记失败时关闭已创建的字典；⑫ ServerLevelLifecycle 不再关闭已装入 levels 的层级数据库（中）：createLevels 在 overworld 已 Map.put 之后失败（setInitialSpawn 或后续维度构造异常）时，原 closeOnFailure 把已装入层级的库也关掉，之后 stopServer 保存/关闭它们时写入已关闭环境并可能中断关服；现记录 (owner, db) 并跳过 levels.containsValue(owner) 的项（只关未装入的层级库），保留无参重载兼容；⑬ stopServer 异常路径也关闭层级数据库（中）：包装器 finally 新增 cesium$closeRemainingLevelDatabases()，stopServer 在自身关闭循环之前/之中抛异常时仍关闭剩余层级的库（幂等；记录 closeFlushFailed/teardownComplete），不再留下映射与未提交数据；⑭ DedicatedPlayerList 构造失败时关闭已打开的玩家库（低）：PlayerList.<init> 已打开 players.db，但 DedicatedPlayerList 之后加载坏 banned-players.json 等会抛非受检异常，服务器拿不到 playerList；新增 PlayerDatabaseHolder 访问器，由服务器 mixin 暂存该库并在 stopServer finally 无 list 时关闭。

## 0.3.26+26.4（2027-01-01，R72）

- 版本号由 `0.3.25+26.4` 更新为 `0.3.26+26.4`（内容更新自动升版）。
- ① 已完成的转换不再被重跑覆盖（高）：对已提交过记录、无 .converting 标记的 Cesium 世界再次执行 Anvil→Cesium（手动重跑，或 auto_convert / `--cesiumConvertTo cesium` 对旁有 Anvil 快照的已完成世界触发）时，旧实现按 FILL_MISSING 把 Anvil 快照里“库中缺失”的记录全部补回——游戏里已删除的实体/POI 等记录会被旧快照复活；现在新增 CesiumMod.isFinishedConversion，DatabaseConvert 对已完成单元不再导入，仅按 .skipped 清单重试之前被跳过的记录（IWorldStorage.setFillRestriction 限定可写键，完成后清除限制），needsFreshDatabase 改由 openRefusal 推导（MISMATCH 不再触发转换），auto_convert 不再对已完成世界重复转换；② 空 region 文件壳不再被判为中断转换（中）：维度目录里只有全零的空 .mca 壳（无任何已分配区块）时，旧判定把“空壳 + 空库”当作 EMPTY_LEFTOVER 拒绝打开；新增 hasVanillaChunkRecords/regionFileHoldsChunks（读取 region 头部扇区表），空壳 + 空库视为已完成的空转换，世界可正常打开且不触发转换；③ 已分配但读不出的区块不再被静默丢弃（中）：RegionFileStorage.cesium$getBytes 在区块于 region 头部已分配、但数据读不出来时原先返回 null（被当作“不存在”：不计入跳过数、不写 .skipped 清单，之后 Cesium→Anvil 导出还会把这段原始数据删掉）；现在抛出 IOException，使它按不可读记录计入 skipped 并进入 .skipped 清单受 MIRROR 保护；④ zstd 原生上下文池化（中，C2ME）：ZSTDCompressor 原按线程 ThreadLocal 持有 ZSTDContext，C2ME 兼容路径每条记录一个新虚拟线程，导致原生压缩/解压上下文反复创建销毁；改为进程级空闲池（ConcurrentLinkedDeque，上限 max(4, 2×CPU 核数)），ZSTDContext 重写为按用途/字典惰性创建、注册清理器后再配置、close() 幂等；⑤ Cesium→Anvil 导出跳过空单元（低-中）：已注册但从未生成任何数据的维度/玩家目录（无库文件或库里没有记录）原先使导出任务失败，新增 CesiumMod.hasNothingToExport，空源守卫与两个拷贝阶段均跳过这类单元；⑥ KVDatabase 子库缺失判定收紧（低）：只有 Dbi.KeyNotFoundException 才视为“子库不存在”，其他 LmdbException 原样抛出（不再被误当成空库继续）；LMDB 读失败时 getValueRaw 抛出 CorruptDataException 而不是返回 null（null 只表示记录不存在）；新增 tryStageChangeRaw/specName；⑦ zstd 帧带内容校验和（低，格式向后兼容）：压缩上下文开启 setChecksum(true)，新写入的帧末尾带 4 字节内容校验，读取时可发现比特损坏；旧的无校验帧仍正常解压；⑧ 存储包装与压实更严格（低）：CesiumWorldStorage 的 set 在写入被暂存器拒绝时抛出带子库名的 IllegalStateException（不再静默吞掉）；DatabaseCompact 在 atomicReplace 之前对 .copy 文件 fsync；⑨ C2ME cesium$synchronize 在数据库已关闭时返回已完成的 future（低，C2ME）：原先返回失败 future，使 stopServer 阶段的世界清理流程被中断。

## 0.3.25+26.4（2026-12-31，R71）

- 版本号由 `0.3.24+26.4` 更新为 `0.3.25+26.4`（内容更新自动升版）。
- ① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。

## 0.3.24+26.4（2026-12-31，R70）

- 版本号由 `0.3.23+26.4` 更新为 `0.3.24+26.4`（内容更新自动升版）。
- ① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。

## 0.3.23+26.4（2026-12-31，R69）

- 版本号由 `0.3.22+26.4` 更新为 `0.3.23+26.4`（内容更新自动升版）。
- ① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。

## 0.3.22+26.4（2026-12-30，R68）

- 版本号由 `0.3.21+26.4` 更新为 `0.3.22+26.4`（内容更新自动升版）。
- ① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。

## 0.3.21+26.4（2026-12-30，R67）

- 版本号由 `0.3.20+26.4` 更新为 `0.3.21+26.4`（内容更新自动升版）。
- ① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。

## 0.3.20+26.4（2026-12-30，R66）

- 版本号由 `0.3.19+26.4` 更新为 `0.3.20+26.4`（内容更新自动升版）。
- ① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 0.3.19+26.4（2026-12-30，R65）

- 版本号由 `0.3.18+26.4` 更新为 `0.3.19+26.4`（内容更新自动升版）。
- C2ME 兼容层：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- 验证：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 0.3.18+26.4（2026-12-30，R64）

- 版本号由 `0.3.17+26.4` 更新为 `0.3.18+26.4`（内容更新自动升版）。
- **C2ME-fabric 兼容**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` / `C2MEMixinPlugin`，C2ME chunk-IO rewrite 接管 `IOWorker` 时读写仍路由到 Cesium LMDB 并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- 验证：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言（适用脚本）；无 C2ME 与同装 C2ME 服务端方块/实体跨重启持久化、0 `.mca`、dbverify PASS。

## 0.3.17+26.4（2026-12-29，R58，初版）

- 适配 Minecraft 26.4 / 26.4.1（无混淆版本；Fabric Loader ≥ 0.20.1、Java 25、不需要 Fabric API；**同一个 jar 同时兼容 26.4 与 26.4.1**，两版目标类字节码签名一致）。
- 26.4 接口变化修复：
  - F3 调试屏改为 DebugScreenEntry / DebugGroup 新体系（旧 `extractLines` 已不存在）：改为在 `DebugScreenOverlay.extractRenderState` 中向左侧优先组 `leftPriority`（`DebugGroupContents`）前置 Cesium 统计行（MixinExtras `@Local`），仍显示在左列顶部。
  - `ServerLevel` 构造器去掉了末尾的 `long`/`boolean` 参数；`MixinServerLevel` 的 `@Inject` 处理器签名同步更新。
  - `MinecraftServer.stopServer` 中的 `PlayerList.removeAll()` 改名为 `removeAllForShutdown()`；玩家库关闭注入点同步更新。
  - `Main.forceUpgrade` 的第 5 个参数由 `RegistryAccess` 改为 `HolderLookup.Provider`；`@WrapOperation` 目标与处理器同步更新。
  - `Screen.extractRenderState` 改为单参 `(GuiGraphicsExtractor)`（`CesiumTasksScreen` / `CesiumWorkScreen` 同步）；`AbstractWidget.visible` 变为 protected（改用 `setVisible()`）。
- 构建：Fabric Loom 升级到 1.20.2（旧 1.20.0-alpha.31 无法解析 26.4 的 `*-mojang` 库版本）；编译目标 Minecraft 26.4.1，`fabric.mod.json` 依赖声明 `minecraft >=26.4 <26.5`。
- 验证：Mixin 静态核对 146 项 0 失败（26.4.1 与 26.4 两份字节码）；7 个无头探针 198 断言 0 失败；26.4.1 官方服务端 9 场景 32/32；26.4 官方服务端实机兼容（auto_convert、启动、dbverify PASS）；26.4.1 真客户端 GUI 验证通过（26.4 世界进入、F3 新调试屏 Cesium 统计、编辑世界维护菜单、GUI 转换任务、中英文拒开页、26.3 世界升级打开、players.db 保存、dbverify PASS）。
- 说明：本 `0.3.17+26.4` 为 26.4 线初版构建并保留；其版号更新版为 `26.4.1/` 目录的 `0.3.17+26.4.1`（源码逻辑与字节码一致，仅版号元数据更新并正式以 26.4.1 为目标）。

---

## 0.3.17+26.3（2026-12-27，R57，26.3 线最新）

- 适配 Minecraft 26.3（无混淆版本；Fabric Loader ≥ 0.20.1、Java 25、不需要 Fabric API）。
- 修复 26.3 接口变化导致的三处运行期问题：
  - F3 调试屏：`DebugScreenOverlay.extractLines` 新增 GUI 宽度参数（4 参签名），`MixinDebugScreenOverlay` 同步为新签名，Cesium 统计继续显示在左列顶部。
  - Anvil 区域文件：`RegionFileStorage.getRegionFile(ChunkPos)` 变为 `getRegionFile(ChunkPos, boolean createIfMissing)`，`RegionFileStorageMixin` 按新签名更新（读/删传 false 不建空 `.mca`，写传 true 按需创建）。
  - 区块存储：26.3 的 `ChunkMap` 构造器移除了 26.2 的 `Supplier<SavedDataStorage>` 参数，`MixinChunkMap` 注入处理器签名同步更新（否则世界加载时 Mixin 以 `Invalid descriptor` 失败）。
- 其余 Mixin 注入点经 26.3 字节码静态核对全部一致；行为与 0.3.17+26.2 相同。
- 验证：Mixin 静态核对 145 项 0 失败；7 个无头探针 198 断言 0 失败；专用服务器 9 场景 32/32；26.3 真客户端 GUI 验证通过（详细见 `../docs/R57-PORT-263.md`）。

---

## 0.3.17+26.2（2026-12-27，R55，26.2 线最新）

- 新增面向使用者的使用说明 `USAGE.md`（分客户端 / 服务端）。
- 修正专用服务器拒绝启动时的提示措辞：`--cesiumConvertTo` 实际是「启动阶段先转换、然后继续正常启动服务器」，不是「不启动服务器的情况下转换」。

## 0.3.16+26.2（2026-12-27，R54）

- 转换性能：Anvil 区域文件的「存在性 + 大小」按区域缓存（原先每条记录 6 次 stat，占单条耗时 39%）。实测 100k 区块回导 25.2 → 8.5 s，1M SSD 回导 282 → 210 s。

## 0.3.15+26.2（2026-12-27，R53）

- 编辑世界页的「Cesium 维护」按钮在控件列表被清空后会自动重新登记（对未来版本的防御）。
- 专用服务器端到端回归扩展到 9 场景（新增 `--forceUpgrade`、`--recreateRegionFiles` 拒绝、非法 `--cesiumConvertTo` 参数）。

## 0.3.14+26.2（2026-12-27，R52）

- 专用服务器拒开（未转换世界且关闭 `auto_convert`）不再以「意外异常 + crash report + 退出码 0」出现，改为启动前预检、清楚的一行原因 + 处理办法，退出码 1。
- 压缩数据库失败时，进度不再把出错的单元算作已完成（失败屏「已中止 x / y」的 x 为真实完成数）。
- 维护界面失败按钮在任务完全停止前不会提前可用。

## 0.3.13+26.2（2026-12-27，R51）

- 已移除数据包/模组遗留的维度目录（主世界/下界/末地之外）被预检拒开时，文案给出两条出路：仍在使用就转换，已移除就备份后删除该目录。

## 0.3.12+26.2（2026-12-26/27，R50）

- 转换 flush 节奏从每 16 条改为每 16,384 条落盘一次（修复百万区块转换在 HDD 上耗时数小时的问题）。
- 百万区块规模压测：Cesium 存储本体（1M 记录 / 1.28 GB map）写入、连续启停、Compact 缩容全部通过；SSD 上 1M 区块双向转换约 8 分钟。

## 0.3.11+26.2（2026-12-26，R49）

- 客户端进世界预检检查仍在运行的维护任务（`R46C-03`）。
- 压缩数据库改用不进共享表的独占实例，路径守卫统一解析 junction / 符号链接别名（`R46-06`）。
- 纯 Fabric Loader（不装 Fabric API）下英文界面不再变中文：`CesiumText` 改为从模组 jar 直读语言文件。
- F3 Cesium 统计移到左列顶部，小分辨率下不再压血条。

## 0.3.10+26.2（2026-12-26，R48）

- Cesium→Anvil 源库严格只读（MDB_RDONLY），缺子库时直接拒绝，不再自造空子库。
- 非整扇区对齐的 `.mca` 源文件不再被只读打开撑大，改为跳过并原样保留。
- 客户端预检补漏（嵌套维度父目录、仅 `.converting` 标记目录）。
- 压缩后的库重开不再回弹体积（仅新文件预分配 mapSize）。
- 维护守卫统一绝对路径比较；长 commit / 扩图 / 关库不被 15s 软超时误判。

## 0.3.9+26.2（2026-12-24，R47）

- Anvil→Cesium 跳过并保留的损坏记录，之后做 Cesium→Anvil 导出时不再被 MIRROR 删除（跳过清单 `*.db.skipped`）。
- 维护工作屏终态标题与失败映射（中文摘要 + 处置 + 原始错误）。

## 0.3.8 及更早（R38–R46）

- 0.3.8：Anvil→Cesium 重转换时 Cesium 目标记录读取抛 Error（如 OOM）不再被吞掉后拿旧 Anvil 快照覆盖，而是中止转换并报错；删除一个未使用的语言键。
- 0.3.7：`--forceUpgrade` 下世界打不开/目录不可写时不再报成功（exit 1）；配置路径是符号链接时不再替换链接本身；损坏配置备份槽被占用时改用下一个空闲名字；维护/转换任务失败时保留外层上下文。
- 0.3.6：修复升级失败被吞掉后仍报成功、退出码为 0 的问题；同时修复 `.converting` 标记删除失败不报告、升级失败标志跨 run 残留。
- 0.3.3–0.3.5：预检维度过滤、lmdbjava 升级到 0.9.4。
- 0.2.23–0.3.2：早期修复。
- 0.2.22：上游原始移植。

---

## 验证状态

每个版本交付前均跑过对应版本的无头回归探针与专用服务器端到端场景；0.3.17 的最新验证结果：

- 7 个无头探针：198 项断言 0 失败。
- 专用服务器 9 场景：32/32 通过。
- 1M 区块 SSD 往返：seed 29.2 s、TO_ANVIL 161.6 s、TO_CESIUM 210 s，全部通过。
