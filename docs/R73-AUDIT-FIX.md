# R73：第七轮缺陷复核与 0.3.27 修复报告

日期：2027-01-01
范围：在 R72 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/守卫/导出/界面；B：存储/编解码/配置；C：Mixin/C2ME/生命周期），候选逐条在源码与字节码上复核后修复，覆盖 Anvil 目录枚举 fail-open、已完成转换的重试标记、跳过清单与关闭失败的顺序、空单元导出、`--recreateRegionFiles` 与 `--cesiumConvertTo anvil` 的顺序、0 字节数据库判定、原始 region 头无效条目、严格属性预检、UTF-8 严格解码、LMDB 新库判定、zstd 字典部分构造泄漏、`createLevels` 失败时的层级库归属、`stopServer` 异常路径的层级库关闭、以及 `DedicatedPlayerList` 构造失败时的玩家库泄漏；全部修复在六个仓库同步应用。
版本：七个交付号统一从 `0.3.26+<mc>` 升为 **`0.3.27+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.27+26.4` 与 `0.3.27+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【高：数据安全】`FileHelper.traverseFiles` 把目录属性读取失败当作“目录不存在/为空”，整批记录被静默漏转

- **位置**：`FileHelper.java`（`traverseFiles`）；调用方 `AnvilWorldStorage.collectPositions` / `collectPlayers`（`getAllKeys`）。
- **成因**：`traverseFiles` 开头用 `if (!Files.isDirectory(searchPath)) return Stream.empty();` 预检。`Files.isDirectory` 在 `AccessDeniedException`、共享冲突或 I/O 错误时吞掉异常并回答 `false`（JDK 契约），与“目录不存在”完全一样。R70/R71 已把逐文件过滤（`isRegularFileStrict`）与守卫检查（`hasFileWithExtension`/`existsStrict`）改为 fail-closed，但这一层目录预检没有改：转换时某维度 `region/poi/entities` 或玩家 `data/stats/advancements` 目录瞬时不可读，`getAllKeys` 返回零个键，`copyRecord` 从未被调用，不计 skipped、不写 `.skipped` 清单，转换仍报成功；之后 Cesium→Anvil 导出（MIRROR）枚举 Anvil 侧仍在的文件，找不到 Cesium 值、也没有清单保护，`to.set(key, null)` 删掉仅存的原版记录。
- **修改**：改为 `Files.readAttributes(searchPath, BasicFileAttributes.class)`：仅 `NoSuchFileException` 返回空流（正常的“该子库没有目录”）；成功但不是目录仍返回空流（保持原行为）；其他 `IOException` 直接上抛（方法已声明 `throws IOException`），`traverseFilesSafe` 会以调用方的 `onError` 信息（如 “Could not resolve regions from directory, aborting.”）中止转换。属性读取失败从此是失败，而不是静默空目录。
- **验证**：静态审计与七版 198 断言探针、四套服务端 E2E 回归（正常路径）；异常路径为故障注入型（需不可读目录），按代码路径与 `traverseFilesSafe` 的 catch（仅 `IOException`）复核。

### 1.2 【中：状态/数据安全】对已完成转换的重试仍写 `.converting` 标记；取消/失败后世界被拒开，下次整库重跑复活已删记录

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`runOnPlayerDataWithContext` / `runOnDimensionWithContext` 的 `markConversionStarted` 与 `finishConversion` 调用）。
- **成因**：R72 引入了“已完成转换只重试 `.skipped` 清单键”的路径（`finishedBefore == true`，`fillRestriction` 限定可写键），但标记逻辑没变：两阶段仍在 `if (this.task == Task.TO_CESIUM)` 时调用 `CesiumMod.markConversionStarted(dbFile)`。对一个已完成的库（无标记、已有提交记录、清单非空）重试时就会写出新的 `.converting`；一旦用户在重试中取消、复制失败的异常发生后 `targetOpened == true`，`removeOrphanMarkerIfUnwritten` 直接返回、`finishConversion` 也因 cancelled/failed 不执行 → 标记残留。此后 `openRefusal` 以 `IN_PROGRESS` 拒绝打开完整数据库；再次重跑时 `isFinishedConversion` 因标记存在返回 false → 走完整 `FILL_MISSING`（`fillRestriction == null`），把游戏内已删除的区块/实体/POI/玩家记录从旧 Anvil 快照全部“补回”——正是 R72 §1.1 修掉的问题。
- **修改**：两阶段的 `markConversionStarted` 与 `finishConversion` 均改为 `if (this.task == Task.TO_CESIUM && !finishedBefore)`。R73 语义：重试只往已完成数据库里补清单键，任何时刻取消/失败后数据库本身仍完整可开；清单里未成功的键保持列出，下次（手动）转换继续按清单重试。首次/中断的完整转换仍写标记、仍由 `finishConversion` 在成功完成后移除。
- **验证**：`R73LogicProbe`（32/32）：先做一次完整转换（保留 3 条实体记录）→ 删除 2 条（模拟游戏内删）、写清单 `entity\t0,0`、放入一个数字溢出的 region 文件名使重试在目标已打开后确定性失败 → 重试失败但 `.converting` 不存在、打开守卫接受、下一次重试成功且只导入清单键（0,0 回来）、不在清单的已删记录（1,0）不复活、未动记录（2,0）保留、清单移除已导入键。

### 1.3 【中低】关闭（final flush）失败时仍按 `completed=true` 重写跳过清单，丢弃仍需保护的清单项

- **位置**：`maintenance/tasks/DatabaseConvert.java`（两阶段 `finally` 的 `persistSkippedManifest` / `removeOrphanMarkerIfUnwritten` 参数）。
- **成因**：`completed = !cancelled && !failed` 在 try-with-resources 体内、资源 `close()` 之前计算；若 `copyAllElements` 正常结束但 `_new.close()`（LMDB 最终 flush）抛异常，catch 里设置 `phaseFailure`，`finally` 仍调用 `persistSkippedManifest(dbFile, completed=true)`。`completed=true` 时旧清单被忽略、只写本次新跳过的键（或删除清单）：那些“清单里原有、本次刚被 stage 但未提交”的记录失去 MIRROR 保护。当前被 1.2 的标记残留掩盖（下次整库重跑）；修掉 1.2 后就是真实数据丢失路径（下一次 Cesium→Anvil 导出删除已修复的 Anvil 原记录）。
- **修改**：两个 `finally` 块计算 `final boolean completedCleanly = completed && phaseFailure == null;`，`persistSkippedManifest` 与 `removeOrphanMarkerIfUnwritten` 都改用 `completedCleanly`。close 失败时清单按 `completed=false` 合并（保留旧项 + 本次新跳过项），不会删清单；标记/孤儿清理语义不变（`targetOpened=true` 时本来也不会删标记）。
- **验证**：静态审计与 `R73LogicProbe` 的重试/失败场景回归（该分支需 close 故障注入，按代码路径复核）；四套服务端 E2E 正常停服/转换通过。

### 1.4 【低】`hasNothingToExport` 把残留 `.skipped` 清单或空 `.mca` 壳当成“有数据”，空单元的整世界导出失败

- **位置**：`CesiumMod.java`（`hasNothingToExport`）。
- **成因**：原条件把 `<db>.skipped` 的存在也算“不是空单元”，并且维度侧沿用 `hasVanillaAnvilData`（只看 `.mca` 是否存在）。R72 新增的“从未生成的维度可以跳过导出”因此对两种空单元失效：(a) 只有残留 `chunks.db.skipped` 而无库无原版数据（例如用户删了 db 文件留下的清单）→ guard 打开 Cesium 源抛 “There is no Cesium database at ...”，整次导出失败；(b) 维度只有 0 字节/全零的 `.mca` 壳而没有 Cesium 库 → 同上的失败，与 R72 自己在 `openRefusal` 里“空壳=无数据”的定义矛盾。
- **修改**：`hasNothingToExport` 去掉 `.skipped` 条件（清单本身不是可导出数据；真正的保护对象在 Anvil 文件里，若存在它们会让 `hasVanillaChunkRecords`/`hasVanillaAnvilData` 为真），维度改为 `return !hasVanillaChunkRecords(dbBasePath);`（与 `openRefusal` 的空壳判定一致），玩家侧仍用 `hasVanillaAnvilData`。有原版数据无库的单元仍返回 false，继续 fail-closed 拒绝导出。
- **验证**：`R73LogicProbe`：`hasNothingToExport(manifest-only)`、`(shell-only)` 为 true、`(real chunk)` 为 false；带“仅清单”和“仅空壳”两个注册维度的整次 TO_ANVIL 导出成功、真实维度正常导出、两个空单元未被创建任何 Cesium 库。

### 1.5 【低中】`--cesiumConvertTo anvil --recreateRegionFiles` 先跑完 TO_ANVIL 导出（改写 Anvil 文件）再拒绝

- **位置**：`mixin/convert_server/MixinMain.java`（`doConvert` 的前置拒绝条件）。
- **成因**：R71 把 `--recreateRegionFiles` 的拒绝合并进 `doConvert` 固定顺序，但前置条件和原来一样只看 `cesium$willConvertToCesium(...)`（显式 `cesium`，或 auto_convert 且需要转换）。对已是 Cesium 的世界使用 `--cesiumConvertTo anvil --recreateRegionFiles`：`willConvertToCesium` 为 false → 跳过前置拒绝 → `cesium$runCliConversion` 跑完 `DatabaseConvert(TO_ANVIL)` 的 MIRROR 导出（写/删 Anvil 文件），导出按设计保留 Cesium 数据库；随后 `cesium$refuseRecreateRegionFilesIfCesium` 仍看到 `isCesiumWorld == true` 才拒绝并报 “Nothing was changed”——前一句是假的，文件已被改写。
- **修改**：前置条件改为 `recreateRegionFilesRequested && (cesium$willConvertToCesium(...) || CesiumMod.isCesiumWorld(levelAccess))`。已是 Cesium 世界时任何方向的转换（包括 TO_ANVIL 导出）都不再执行；纯 Anvil 世界 + `--cesiumConvertTo anvil` 不加 `recreateRegionFiles` 不受影响；后置拒绝保留为兜底。
- **验证**：扩展 `e2e/r73/run_recreate_order_test.py`（**15/15** `R73_RECREATE_ALL_OK`）：新增用例把 `e2e/r62/fixtures/cesium261-world` 拷入临时服务端 + `--cesiumConvertTo anvil --recreateRegionFiles`，断言非零退出、出现拒绝信息、无 crash report、日志无 “Starting world conversion”/“World conversion”、且世界目录全部文件（除 `session.lock`）的 SHA-256 前后一致。对照：同一测试对 0.3.26 构建运行会失败（world files changed、出现 conversion 日志），证明测试能抓住旧行为。

### 1.6 【低中】0 字节 Cesium 数据库被 `committedRecordsState` 判为 UNREADABLE，守卫放行并在原版数据旁初始化全新空库

- **位置**：`CesiumMod.java`（`committedRecordsState`）。
- **成因**：0 字节的 `chunks.db`/`players.db`（创建后即崩溃、掉电截断、备份占位）不是有效的 LMDB 环境。只读检查 `Env.open(..., MDB_RDONLY_ENV)` 失败 → catch Throwable 返回 `UNREADABLE`；`databaseHasNoCommittedRecord` 只认 `EMPTY`，`openRefusal` 因此把“库存在、有原版数据、库读不出来”当成“有数据”直接放行（`null`），`needsFreshDatabase` 为 false（auto_convert 不修）。`LMDBInstance` 的构造器却把 `Files.size == 0` 当 `freshFile` 并 `setMapSize` 后以 RW 打开——LMDB 初始化出一个全新的空库：世界以空的 Cesium 库运行，旁边的 Anvil 数据被隐藏（新玩的内容再写进 Cesium）。在 0.3.26 上实测：0 字节 `chunks.db` + 已分配区块的 `r.0.0.mca` → `normalOpenRefusal` 返回 `null`、`worldNeedsConversion` 返回 `false`。
- **修改**：`committedRecordsState` 开头用 `Files.size(dbFile)` 判空：`0L` → `RecordState.EMPTY`；`NoSuchFileException` → `EMPTY`；其他 `IOException` → `UNREADABLE`（保持保守）。于是 0 字节库 + 真实原版数据 → `EMPTY_LEFTOVER` 拒绝且 `worldNeedsConversion == true`（auto_convert / 手动转换会补全）；0 字节库 + 空 `.mca` 壳 → 走 R72 空壳豁免，按“已完成的空转换”接受；0 字节库无原版数据 → 仍当作新世界接受。
- **验证**：`R73LogicProbe` 三个场景全部通过（0 字节库+已分配区块被拒且需要转换；+空壳被接受且不需要转换；+无原版数据被接受）。

### 1.7 【低：数据保护】原始 region 头部中已分配、但被原版 `RegionFile` 构造器清零的条目不计入跳过/清单

- **位置**：`maintenance/storage/impl/AnvilWorldStorage.java`（`AnvilData.RegionState`、`probeRegion`、新增 `readRawAllocatedSlots`、`get`）。
- **成因**：R72 让 `RegionFileStorageMixin.cesium$getBytes` 在 `regionFile.hasChunk(chunkPos)` 且流为 null 时抛 IOException（计入 skipped/清单）。但 vanilla `RegionFile` 构造器会在读入位置表后把无效项在内存副本里清零（`sector < 2` 与头部重叠、`numSectors <= 0`、`sector*4096 > 文件长度`，已用 26.1 字节码核对），`hasChunk`/`getChunkDataInputStream` 对它们回答“不存在”——此时 `occupiedSlots`（读原始 4096 字节位置表）却仍枚举出该 ChunkPos，转换便会在 `AnvilData.get` 得到 null，把它当作“无记录”：不计 skipped、不写清单，随后 MIRROR 导出可擦掉该原始头部项。
- **修改**：`RegionState` 增加 `java.util.BitSet rawAllocatedSlots`（`ABSENT` 为 `null`），`probeRegion` 调 `readRawAllocatedSlots(regionFile, size)` 读原始 4096 字节位置表（`size < 4096` 返回空集，读失败抛 IOException → 由 `get` 的外层包装为 RuntimeException）；`get()` 在 `cesium$getBytes` 返回 null 且 `region.rawAllocated(key)` 时抛带坐标、槽位与原因的 IOException（`Chunk ... is listed as allocated in the raw header ... but its offset entry is invalid`），使其走 `getRecordForCopy` 的“不可读→跳过”路径并写入 `.skipped` 清单。
- **验证**：`R73LogicProbe`（rawagent 提供旧 `cesium$getBytes`，检查位于 `AnvilData` 本身）：头部位表 slot 0 = 扇区 1/1 扇区（与头部重叠）的 8192 字节 `r.0.0.mca` → 转换完成且 `skippedRecords() == 1`、清单含 `chunk\t0,0`。Knot+Mixin `R73RawHeaderProbe`（真实 `RegionFileStorageMixin`）**3/3** 同样通过。

### 1.8 【低：守卫 fail-open】`looksLikeDimensionStorage` / `isCesiumWorld` 仍用非严格 `Files.exists` / `Files.isDirectory`

- **位置**：`CesiumMod.java`（`looksLikeDimensionStorage`、新增 `isDirectoryOrUnreadable`/`existsOrUnreadable`、`isCesiumWorld`）。
- **成因**：`looksLikeDimensionStorage` 用 `Files.isDirectory`/`Files.exists` 判断维度目录特征（region/poi/entities、`chunks*.db`、`.converting` 标记）；属性读取失败时全部返回 false，`allDimensionStoragePaths` 会把该维度从客户端预检列表中漏掉（integrated server 线程随后在真正守卫处抛异常，变成 crash report 而非可恢复界面）。`isCesiumWorld` 同样用 `Files.exists`（失败答“不是 Cesium 世界”），`--recreateRegionFiles` 的前置拒绝在属性失败时可被绕过（之后 `MixinWorldUpgrader` 的严格检查仍会失败升级，只是路径退化）。
- **修改**：`looksLikeDimensionStorage` 改用 `isDirectoryOrUnreadable`（`readAttributes`，仅 `NoSuchFileException` 为 false，其他 IOException 打 warn 并返回 true）与 `existsOrUnreadable`（`FileHelper.existsStrict`，`UncheckedIOException` → warn 并返回 true）；`isCesiumWorld` 改用 `FileHelper.existsStrict` 并在 `catch (UncheckedIOException)` 中打 warn 返回 **true**（假定是 Cesium 世界，fail-closed），其他 `Throwable` 仍返回 false。
- **验证**：静态审计与既有 R47/R48/R49/R51/R57 七版探针、四套服务端 E2E 回归（正常路径行为不变：存在→true、缺失→false）。

### 1.9 【低：数据完整性】`StringSerializer` 宽容解码畸形 UTF-8，损坏的统计/进度记录绕过隔离区并被新数据覆盖

- **位置**：`common/serializer/StringSerializer.java`（`deserialize`）。
- **成因**：`new String(input, UTF_8)` 把畸形字节序列替换为 `U+FFFD` 而从不抛错。`KVDatabase.getValue` 只在反序列化抛异常时隔离原始字节并抛 `CorruptDataException`；玩家 `statistics`/`advancements`（`UUID → String`）若因未压缩存储、旧的无校验 zstd 帧或磁盘损坏出现非法 UTF-8，解码“成功”返回带 `U+FFFD` 的字符串 → Gson 解析失败（仅日志）→ 下一次保存把空/新文档写回，原始损坏字节从未进入 `players.db.corrupt/`，唯一可恢复副本丢失。`CompoundTagSerializer` 对畸形 NBT 抛 `IOException` 走隔离，这一不对称即缺口。
- **修改**：用 `StandardCharsets.UTF_8.newDecoder().onMalformedInput(REPORT).onUnmappableCharacter(REPORT).decode(ByteBuffer.wrap(input))` 严格解码，捕获 `CharacterCodingException` 抛 `IOException("Invalid UTF-8 in string record (... bytes)")`。`KVDatabase.getValue` 的 `catch (Throwable)` 随即将解压后的原始字节写入 `<db>.corrupt/<spec>-<hexkey>-<sha>.bin` 并抛 `CorruptDataException`；`MixinPlayerAdvancements`/`MixinServerStatsCounter`/C2ME 层已有 `CorruptDataException` 兜底（回退空文档）。
- **验证**：`R73LogicProbe`：`StringSerializer.deserialize(0xC3 0x28)` 抛 `IOException`、合法 UTF-8 正常；用 `PlayerDatabaseSpecs.ADVANCEMENTS` 的 `stageChangeRaw` 写入非法 UTF-8 字节后经 `CesiumWorldStorage.PlayerStorage.advancements().get(uuid)` 读取抛 `CorruptDataException` 且 `players.db.corrupt/` 出现隔离文件。

### 1.10 【低】`LMDBInstance` 用 `Files.exists` 判定新库：属性失败时把已压实（compacted）的旧库当新库扩大映射

- **位置**：`common/lmdb/LMDBInstance.java`（构造器 `freshFile` 判定）。
- **成因**：`boolean freshFile = !Files.exists(databasePath);` 后面虽然有 `Files.size` 的 try/catch，但 `Files.exists` 在 `AccessDeniedException`/共享冲突/瞬时 I/O 错误时静默返回 false → `freshFile=true`；`!readOnly && freshFile && env.info().mapSize < resizeStep` 成立 → `env.setMapSize(resizeStep)` 把刚 Compact 过的数据库映射/文件扩回初始大小（例如 `chunks.db` 9 MiB），压实收益丢失。同层 R71 已把其他存在性探测全部换成 `existsStrict`。
- **修改**：`freshFile` 改用 `Files.readAttributes(databasePath, BasicFileAttributes.class).size() == 0L`：`NoSuchFileException` → true（新建）；其他 `IOException` → false（保持现有映射大小，不扩大）。`readOnly` 路径不受影响。
- **验证**：编译/静态审计与七版探针、服务端 E2E 回归（正常路径等价：不存在→true、0 字节→true、非空→false）。

### 1.11 【低】`ZSTDDictionary` 第二个原生字典构造或登记失败时泄漏已创建的 `ZstdDictCompress`

- **位置**：`common/zstd/ZSTDDictionary.java`（`loadDictionary`、新增 `closeQuietly`）。
- **成因**：`new ZstdDictCompress(...)` 与 `new ZstdDictDecompress(...)` 在两个都创建之后才 `state.add(...)` 登记（类注释自己写着“Registered before loading … must not leak” 但实际没做到）。若第二个构造抛错（原生内存不足/JNI 失败）或登记抛错，第一个原生对象不在 `state` 中，Cleaner/`close()` 都到不了它 → 泄漏一份字典原生内存（构造失败路径，进程通常中止，影响低）。
- **修改**：第二个字典创建失败时 `closeQuietly(dictCompress, secondFailure)` 后再抛；登记失败时依次 `closeQuietly(dictDecompress, ...)`、`closeQuietly(dictCompress, ...)`；`closeQuietly` 把关闭异常作为 suppressed 附加到主异常。
- **验证**：编译/静态审计与 ZSTD 相关探针（R72 池化/校验和、C2ME raw）回归。

### 1.12 【中：生命周期】`createLevels` 后段失败时 `ServerLevelLifecycle.closeOnFailure` 连已装入 `levels` 的层级数据库也关闭

- **位置**：`common/ServerLevelLifecycle.java`（新增 `Registered` owner 记录、`register(Object, LMDBInstance)`、`closeOnFailure(Predicate<Object>)` 及兼容重载）、`mixin/core/chunks/MixinServerLevel.java`（`register(this, opened)`）、`mixin/core/MixinMinecraftServer.java`（`closeOnFailure(this.levels::containsValue)`）。
- **成因**：vanilla `MinecraftServer.createLevels` 的字节码顺序是：构造 overworld `ServerLevel` → `levels.put` → `setInitialSpawn(...)`（会加载/生成出生点区块）→ 循环构造其余维度并 `put`。R71 的 `createLevels` 包装器在异常时调用 `closeOnFailure()` 关闭“本轮打开的全部数据库”。如果失败发生在上面的 `put` 之后（`setInitialSpawn` 的 worldgen 异常，或第二个维度的构造异常），已完全构造、已装入 `levels` 的 overworld（乃至先前维度）的数据库也被关闭；随后 vanilla 的失败处理/`stopServer` 保存并关闭这些活着的层级（`saveAllChunks` → `ChunkMap.saveAllChunks(true)` → `synchronize(true).join()`），对已关闭的库写入会被 `MixinIOWorker` 拒绝、`join` 抛异常并中断 `stopServer`，跳过剩余层级的关闭与会话锁释放。这正是 R71 §4 记录残余边界的另一面。
- **修改**：`ServerLevelLifecycle` 把追踪项从 `LMDBInstance` 换成 `(Object owner, LMDBInstance database)`；`register(Object owner, LMDBInstance)` 去重仍按 database 身份；`closeOnFailure(Predicate<Object> installed)` 在逆序关闭时对 `installed.test(owner)` 为真的项只打 warn（“Keeping ... open: its level is already installed ... closed by the server shutdown”）并跳过，其余照旧关闭并报告 `closeFlushFailed`/`teardownComplete`。`MixinServerLevel.initCesiumChunkStorage` 注册 `(this, opened)`（构造函数早段 `this` 即该 ServerLevel）；核心 `MixinMinecraftServer.cesium$wrapCreateLevels` 传 `this.levels::containsValue`。保留 `register(LMDBInstance)`（owner=null）与 `closeOnFailure()`（无条件关闭）两个重载以兼容旧调用/测试。
- **验证**：`R73LogicProbe`：`begin()` 注册 3 个真实 `LMDBInstance`（owner: installed/failed/plain），`closeOnFailure(owner -> "installed-owner".equals(owner))` 返回 null、installed 库仍打开、failed 与 plain 库已关闭且 `teardownComplete()`；随后 installed 库可正常 `flushChanges()` + `close()` 且 `!closeFlushFailed`。R71LogicProbe 经无参重载回归 9/9。

### 1.13 【中：生命周期】`stopServer` 在异常路径（保存/关闭循环抛错）不关闭剩余层级数据库

- **位置**：`mixin/core/MixinMinecraftServer.java`（`cesium$wrapStopServer` 的 finally、新增 `cesium$closeRemainingLevelDatabases()`，新增 `LMDBInstance` import）。
- **成因**：层级数据库只由 `ServerLevel.close()`（`MixinServerLevel.cesium$closeDatabase`）关闭，vanilla `stopServer` 的层级关闭循环在最后、且只捕获 `IOException`；前面的 `playerList.saveAll()`/停服 tick/`saveAllChunks(...)` 抛出的 `RuntimeException`/`Error` 不会被该循环吃掉，`stopServer` 直接以异常退出。包装器的 finally 只 shutdown `Cesium-Async-Save`，不关闭任何层级数据库：剩余层级的 LMDB 环境保持打开并映射、暂存写入未提交、`isAnyDatabaseOpenUnder` 为真（该世界的维护任务被永久拒绝），Windows 上文件锁到进程退出；integrated server 回到标题界面后仍泄漏。
- **修改**：`cesium$wrapStopServer` 的 finally 在 shutdown executor 之后调用 `cesium$closeRemainingLevelDatabases()`：遍历 `this.levels.values()`（空检查），对每个 `DatabaseSource.cesium$getStorage()` 非空的层级调 `storage.close()`（`LMDBInstance.close` 幂等：已关闭直接返回，因此正常停服时这是无害的二次调用），并记录 `closeFlushFailed`/`teardownComplete` 异常，单个层级失败只记录不抛出（保留原始异常）。
- **验证**：静态审计（`@Unique` 方法不参与 Mixin target 检查；七版 Mixin 静态 141×5 + 142×2 全过）、七版探针与四套服务端 E2E 的正常启动/停止回归；异常退出路径为故障注入型（需在 `stopServer` 中途抛异常），按字节码顺序与代码路径复核。

### 1.14 【低：生命周期】`DedicatedPlayerList` 构造失败（坏 ban JSON）时 `PlayerList.<init>` 已打开的玩家数据库不会被关闭

- **位置**：新增 `accessor/PlayerDatabaseHolder.java`；`mixin/core/players/MixinMinecraftServer.java`；`mixin/core/players/MixinPlayerList.java`。
- **成因**：`MixinPlayerList.initCesiumPlayers` 在 `PlayerList.<init>` 的 RETURN 处 `openPlayerDB` 并发布到 `OPEN_DATABASES`。`DedicatedPlayerList` 构造器先调 `super(...)`，随后 `loadUserBanList()`/`loadIpBanList()` 等；`StoredUserList.load` 用 Gson `fromJson`，畸形的 `banned-players.json`/`banned-ips.json` 抛 `JsonSyntaxException`（非受检），`loadUserBanList` 只捕 `IOException`（已核对 26.1/26.4 字节码），异常从构造器逸出，`setPlayerList` 从未被调用、`MinecraftServer.playerList` 为 null。失败后的 `stopServer` 中玩家 mixin 的 `finally` 看到 `playerList == null` 直接跳过，刚打开的玩家 LMDB 环境留在 `OPEN_DATABASES`（CLI 进程退出后释放；in-process/嵌入式场景一直泄漏，世界维护任务被拒绝）。
- **修改**：新增访问器接口 `PlayerDatabaseHolder { void cesium$setPendingPlayerDatabase(LMDBInstance); }`；`core.players.MixinMinecraftServer implements PlayerDatabaseHolder`，加 `@Unique LMDBInstance pendingPlayerDatabase` 字段并实现 setter；`MixinPlayerList.initCesiumPlayers` 在 `openPlayerDB` 后 `if (minecraftServer instanceof PlayerDatabaseHolder holder) holder.cesium$setPendingPlayerDatabase(this.database);`；`cesium$closePlayerStorage` finally 中优先取 `playerList` 的库，若 list 为 null 或库为 null 则用 `pendingPlayerDatabase`，之后清空暂存引用，再 `close()` 并按原逻辑报告 `closeFlushFailed`（同一实例 `close()` 幂等）。
- **验证**：静态审计与四套服务端 E2E 的正常玩家库打开/关闭回归；构造失败场景为故障注入型（畸形 ban 文件），按字节码顺序与代码路径复核。

### 1.15 审查中复核后未改/否定的候选

- **`never-generated` 维度导出相关 R72 判定**：R73 修改了 `hasNothingToExport` 的清单/空壳判定，但“有原版数据无库仍拒绝导出”的 fail-closed 语义保持不变，R72 的对照探针继续通过。
- **客户端 `MixinEditWorldScreen` / `MixinDebugScreenOverlay` / `MixinWorldOpenFlows` 与 `C2ME` 描述符**：C 路逐版本静态核对了全部目标类/方法/字段（26.1–26.4.1）；本轮未发现新问题。
- 其余候选（如 `allDimensionStoragePaths` 自身对 `dimensions` 根目录的 `Files.isDirectory`、`MixinPlayerList` 等）经复核属已知/不可达或代价高于收益，本轮未改。

## 2. 验证结果（0.3.27）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4（真实 26.4 官方服务端字节码 + 26.4.1 merged 补客户端类）**142 项 0 失败**、26.4.1 **142 项 0 失败**（`e2e/r73/logs/audit-*.log`，`R73_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r73/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r73/logs/probes-*.out`）。
- **逻辑探针**：`R69LogicProbe` 回归 **26/26**、`R70LogicProbe` **11/11**、`R71LogicProbe` **9/9**、`R72LogicProbe` **35/35**、`R73LogicProbe` **32/32** `R73_LOGIC_PROBE_ALL_OK`（`e2e/r73/logs/logic-probes.out`、`probe-R*LogicProbe-dist.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、`R72RegionGuardProbe`（复用，验证 R72 语义仍成立）**17/17**、`R73RawHeaderProbe` **3/3**（`e2e/r73/logs/knot-probes.out`、`probe-R*–knot.log`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **15/15** `R73_RECREATE_ALL_OK`（含新增 `--cesiumConvertTo anvil --recreateRegionFiles` 先拒绝不导出用例；对 0.3.26 对照失败，`e2e/r73/logs/recreate-0326-neg.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r73/logs/server-*.log`，`R73_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r73/logs/c2me-raw.out`）。
- **行尾**：`e2e/r73/check_eol_vs_r72.py` 对比 0.3.26 sources.jar：全部 Java 文件行尾风格保持不变（`R73_EOL_PRESERVED_OK`）。
- **交付**：`update_delivery_0327.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.27+26.4.1` | `cesium-26.4` / `mc/26.4` | `2160fd5`（0.3.27+26.4）→ `53dc36b`（0.3.27+26.4.1） |
| 26.4 | `0.3.27+26.4` | `cesium-26.4` / `mc/26.4` | `2160fd5` |
| 26.3 | `0.3.27+26.3` | `cesium-26.3` / `mc/26.3` | `7ee630e` |
| 26.2 | `0.3.27+26.2` | `cesium-26.2` / `mc/26.2` | `69b3b3b` |
| 26.1.2 | `0.3.27+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `921be7b` |
| 26.1.1 | `0.3.27+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `ecef628` |
| 26.1 | `0.3.27+26.1` | `cesium-26.1` / `mc/26.1` | `2e528f2` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.27+26.4.1` | 12,506,419 B / `09c26220873d0d3f48636bb265cac0fd93f82382ee1a10c8b18356875763c3f0` | 280,647 B / `91ab9b9bde58ce6adc9e2b7619b4825c6a1a4b1b5cb32856c57d7feac1da71ac` | `eebbe317bfb30668b6deb1fd9c893d107d5516e97433c209a121b432030df9a7` | `a0b9ec2c8ef6bd4c5fa3e079cf9ff12a690b07fb24a513d9f8cf93a9263482fe` |
| 26.4 | `0.3.27+26.4` | 12,506,418 B / `7896e5fdfc5a2f1724171f70eb0bc396dd3cd2f1722a7d84f22aee2d2978e44d` | 280,647 B / `91ab9b9bde58ce6adc9e2b7619b4825c6a1a4b1b5cb32856c57d7feac1da71ac` | `f83a4009a9f36933417959448b189b0451b18592744178f1c94d788e5814d123` | `6e31e29f6d26c1f46498db1ee1f391a2d6e14a58cbf9f7165d9c405068057024` |
| 26.3 | `0.3.27+26.3` | 12,506,381 B / `8882bd086915fc30583b3dfdb3d3a35a968519ce16122f70e9addd1d08a08930` | 280,368 B / `deda106f4936dd82453178051855dc3f6b509683a4fc3b61b2ed241277538d67` | `8028b483f2182b5575d0dc32af98d61563b7fbe8d2221f24700a4349e34ba6de` | `8ad9fc46cd7463a88f89a1c7a24492096c454221b12cf921fcd839ce5211c0cf` |
| 26.2 | `0.3.27+26.2` | 12,506,338 B / `73a14b5b176a775ef36903527f42529fa82281cd70f44037634f1b9883b26c36` | 279,718 B / `7619fc2b38f1320598b19eba2fa231e2a95befab97f6a62a6e03e633529abb96` | `d122adef2da3f3ebdfc0fa9e86d2d9ded31c3bf248e276d7de173dfb0ba2377a` | `fe490276b300503de77e99949c8c28823478d1587c421b2de900f474dfeabf9a` |
| 26.1.2 | `0.3.27+26.1.2` | 12,506,408 B / `639908fc61a1aeba19597ba7e4c0aac6456d72c829e1e17ed16cf7febeac1ee5` | 280,566 B / `e093bb4dea5747797e3a335c3cd51c42febf5b87afb3f5adcd8b0adfe8706194` | `318fb3ad5329521e2e5e3865f8bb986050d808708d47d1e92047c7750fe43dc9` | `7bc43c396363f431d03b94f54d93af4279b549aad9d268c4a0b330f4a84a0bb2` |
| 26.1.1 | `0.3.27+26.1.1` | 12,506,407 B / `d648a91612f8970ac1ba97f9f41d748e91ed682b2b4754aa9225448afed2e7a9` | 280,566 B / `e093bb4dea5747797e3a335c3cd51c42febf5b87afb3f5adcd8b0adfe8706194` | `260fd55b6ab0e1a603dcbd0d7173bd5d0fe36fae6d12989c4f736c6dcde0cd76` | `ab47d11b7e7614f71a5089431a239d132685ac66084fea4972b2bedaa3a5af11` |
| 26.1 | `0.3.27+26.1` | 12,506,404 B / `94193222dfd9b6c835bc1fade8fb063e6abbbb02c87ef04843f822f4db6bc410` | 280,566 B / `e093bb4dea5747797e3a335c3cd51c42febf5b87afb3f5adcd8b0adfe8706194` | `f65ef16bff4d0fb407a7d44535d9c268b23b61ff9300bad6747f7a17a57cd5a7` | `9616fa0ef5bfd949534267ac9979e0d4f892259d5624d99ebe341f75c36bc8f0` |

- 根文档：`USAGE.md` 41,168 B `4876952829a36f864a8e4195f2a1923c98181f822520e3903d2653f624b5cb45`；`README.md` 26,824 B `54cd7fc5576c0088a480764b521035a2876fc87e062727946eea6d7fedfd9e17`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `597b05d2be7e45719934866fbb36184054f300701055b64be680d85221b51974`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.27 七版（`e2e/r73/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.26` 的 70 个 Release / 280 个附件全部保留，合计 **77 个 Release / 308 个附件**。`e2e/r73/verify_github.py` 复核 77/308、0.3.27 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R73-AUDIT-FIX.md`（及 R67–R72）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r73/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.27+<mc>`（8 文件），原 `0.3.26` 归档为 `<mc>/0.3.26/`；每 MC 顶层 + `0.3.17/`–`0.3.26/` 十个归档 = 11 套，合计 **77 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r73/verify_f_final.py` 逐字节核对根 USAGE + 77×8 共 **617 项 0 不一致**（`0.3.23`/`0.3.24`/`0.3.25`/`0.3.26` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r73/check_f_sha256sum.py` 77/77 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r73/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r73/logs/f-backup-sync.log`）。
- **本轮同步情况**：本次 7 个 `0.3.26` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
- **本轮 F 验证插曲**：首次 `sync_f_backup.py`（10:18 启动）写入段正常完成（77 套全部就位），但 verify 阶段在 123云盘 provider 抖动下反复出现 60 个 archive `checksum` 假失败（除 26.1 外每个 MC 的 10 个归档）：实测 provider 异常后深层路径直接读会 `FileNotFoundError`、先 `os.listdir` 热身后再读即正确，且无节制的全量 purge 校验会自激读数串读。已停止该进程（留存 `e2e/r73/logs/f-backup-sync-attempt1.log`），给 `tools/sync_f_backup.py` 打补丁（`archive_fileset_ok` 先 `list_dir` 热身、SHA256SUMS 读最多 5 次退避重试、每文件 digest 最多 3 次退避重试；`verify_current_and_archives` 的顶层文件比较同样 3 次重试），重跑即 `F_BACKUP_SYNC_OK`（首轮全过，无 verify round 行；`e2e/r73/logs/f-backup-sync.log`）；随后 `verify_f_final.py` 617/617、`check_f_sha256sum.py` 77/77 均通过。
