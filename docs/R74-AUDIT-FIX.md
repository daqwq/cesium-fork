# R74：第八轮缺陷复核与 0.3.28 修复报告

日期：2027-01-01
范围：在 R73 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/守卫/导出/界面；B：存储/编解码/配置；C：Mixin/C2ME/生命周期），候选逐条在源码与字节码上复核后修复，覆盖客户端预检把不可读错误吞成放行、进度清零顺序、跳过清单格式校验、维度目录严格过滤、导出空单元判定对残留标记的误判、压实替换目录 fsync、symlink 目录枚举为空、`traverseFilesSafe` 消费期异常消息、zstd 上下文池上限竞态、`scan` 根标签漏检、压缩块帧声明尺寸预分配、LMDB 提交失败根因丢失、损坏键长度原始 AIOOBE、世界升级器混合版本区域提前截断、`stopServer` 异常路径未排空 IOWorker；全部修复在六个仓库同步应用。
版本：七个交付号统一从 `0.3.27+<mc>` 升为 **`0.3.28+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.28+26.4` 与 `0.3.28+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【中：客户端预检 fail-open】`clientRefusalComponent` 用 catch-all 吞掉 R71/R73 严格守卫抛出的不可读错误，放行后由集成服务器崩溃

- **位置**：`CesiumMod.java`（`clientRefusalComponent` 的 `catch (Throwable)`；新增 `UncheckedIOException`/`IllegalStateException` 分支与语言键 `cesium.refusal.unreadable`），`assets/cesium/lang/{zh_cn,en_us}.json`。
- **成因**：R71/R73 把 `openRefusal` 的检查改成 fail-closed——`FileHelper.existsStrict` 对属性读取失败抛 `UncheckedIOException`，`committedRecordsState` 对只读检查环境关闭失败抛 `IllegalStateException`。但客户端预检 `clientRefusalComponent` 的外层 `catch (Throwable t) { LOGGER.warn(...); return null; }` 把这些抛出统一当作“无法判定、可以打开”返回 null。触发场景：某维度目录（如 `dimensions/minecraft/overworld`）属性读取被拒绝/占用——R73 的 `looksLikeDimensionStorage` 按 fail-closed 把它列入预检，`dimensionStoragePaths`/`refusalComponent` 调 `openRefusal` 时 `existsStrict` 抛 `UncheckedIOException` → 预检返回 null → 世界被“放行” → 集成服务器构造 `ServerLevel` 时 `openDBLocked` 在服务器线程再次抛出 → 原版 crash report + 客户端退出，而不是本应显示的可恢复拒绝界面。这正是预检存在的意义。
- **修改**：在 `catch (Throwable)` 之前新增两个分支：`UncheckedIOException` 与 `IllegalStateException` 不再返回 null，而是打 warn 并返回拒绝组件 `CesiumText.of("cesium.refusal.unreadable", "无法检查世界数据：%s。请检查世界目录的访问权限，或关闭占用该目录的其他程序后重试。", 异常消息)`；`lang/zh_cn.json`、`lang/en_us.json` 各新增 `cesium.refusal.unreadable` 文案。其他 `Throwable`（如 `levelAccess == null` 引起的 NPE，旧探针 S5e 依赖）仍按原逻辑返回 null。
- **验证**：R48/R49/R51 预检探针（含 `clientRefusalComponent(null)` 安全返回 null、空目录/标记/未转换各场景）与七版探针、四套服务端 E2E 回归；新分支为故障注入型（需要不可读路径），按代码路径复核。

### 1.2 【低：界面】跳过单元的提前返回把 `totalElements` 先清零再清 `currentElement`，一帧进度条越界

- **位置**：`maintenance/tasks/DatabaseConvert.java`（三处 R72 新增的提前返回：玩家阶段 `finishedBefore && retriedRecords == null`、维度阶段 `hasNothingToExport` 与 `finishedBefore` 分支）。
- **成因**：`copyAllElements` 里明确写着“必须先 `currentElement.set(0)` 再 `totalElements.set(...)`，否则渲染线程会看到旧的 completed / 新的 total”，三处提前返回却写成了 `totalElements.set(0); currentElement.set(0);`。阶段切换时渲染线程可能观察到 `current = N`（上一阶段的完成数）与 `total = 0`：`AbstractTask.percentage()` 得到 `N`（除数为 max(0,1)），进度行显示 `N / 0`，`CesiumWorkScreen` 的 `barEnd` 变成巨大坐标导致一帧进度条画错位。
- **修改**：三处统一改为 `currentElement.set(0)` 在前、`totalElements.set(0)` 在后（与 `copyAllElements` 一致）。
- **验证**：源码/字节码核对写入顺序；`R72LogicProbe`/`R73LogicProbe`/`R74LogicProbe` 的转换进度相关断言与服务端 E2E 回归通过。

### 1.3 【低：状态判定】`hasCompletedSkippedManifest` 把任意非空文本行当作“转换已完成”，空库 + 任意 `.skipped` 文件即绕过 `EMPTY_LEFTOVER`

- **位置**：`CesiumMod.java`（`hasCompletedSkippedManifest` 的逐行判断；新增 `isSkippedManifestEntry`），import `IWorldStorage`/`UUID`。
- **成因**：该函数只跳过空行与 `#` 注释，任何其他行都 `return true`；而 `DatabaseConvert.readSkippedManifest` 要求 `kind<TAB>key` 且 kind 属于六种已知类型、key 可解析（`x,z` 或 UUID）。于是空 `chunks.db`/`players.db` 旁放一个内容为 `garbage`、未知 kind、或畸形 key 的 `<db>.skipped` 文件，`openRefusal` 就把它当作“全跳过转换已完成”而放行——真实的 Anvil 数据（`hasVanillaAnvilData` 已为真）被隐藏在一个空 Cesium 库后面，服务器随后往空库里写新数据。两个清单读取者对“有效清单”的定义不一致。
- **修改**：`hasCompletedSkippedManifest` 对每个非空非注释行调用新增的 `isSkippedManifestEntry(trimmed)`：要求存在 `\t`；维度 kind（`chunk`/`entity`/`poi`）要求 key 为 `x,z` 且两段 `Integer.parseInt` 成功；玩家 kind（`player`/`advancements`/`statistics`）要求 `UUID.fromString` 成功；其余（未知 kind、缺逗号、解析失败）返回 false。任一合法条目即返回 true；不再接受任意文本。
- **验证**：`R74LogicProbe`（18/18）：空库 + `garbage`/`foo\t0,0`/`chunk\tnot-a-pos` 三种清单仍被 `EMPTY_LEFTOVER` 拒绝，合法 `chunk\t0,0` 仍豁免（对 0.3.27 对照失败，见 `probe-R74LogicProbe-against-0327.log`）。

### 1.4 【低：守卫 fail-open】`allDimensionStoragePaths`/`collectDimensionDirectories` 仍用非严格 `Files.isDirectory`/`Files::isDirectory`

- **位置**：`CesiumMod.java`（`allDimensionStoragePaths` 的 `dimensionsRoot` 判断与 `namespaces.filter(Files::isDirectory)`；`collectDimensionDirectories` 的 `children.filter(Files::isDirectory)`）。
- **成因**：R73 只把 `looksLikeDimensionStorage` 改成 `isDirectoryOrUnreadable`/`existsOrUnreadable`，但这两处目录过滤仍是 `Files.isDirectory`（属性读取失败返回 false）。不可读的 `dimensions` 根目录、命名空间目录或子目录会被静默从 `allDimensionStoragePaths` 丢掉：客户端预检看不到其中的未转换/带标记/格式不符的维度（同 1.1 的崩溃路径），`isCesiumWorld` 也可能漏掉这些目录里的 Cesium 库（`--recreateRegionFiles` 前置拒绝被绕过）。
- **修改**：三处改用 R73 已有的 `isDirectoryOrUnreadable`（`readAttributes`，仅 `NoSuchFileException` 为 false，其他 IOException 打 warn 并按“是目录”处理）：`!isDirectoryOrUnreadable(dimensionsRoot)`、`namespaces.filter(CesiumMod::isDirectoryOrUnreadable)`、`children.filter(CesiumMod::isDirectoryOrUnreadable)`。
- **验证**：正常路径行为不变（存在目录→true、缺失→false），R48/R51 预检探针与七版探针、服务端 E2E 回归通过；异常路径按代码复核。

### 1.5 【低：导出误失败】`hasNothingToExport` 把另一压缩格式的残留 `.converting` 标记当作“有数据”，空单元导出被计数守卫误报

- **位置**：`CesiumMod.java`（`hasNothingToExport` 的循环条件）。
- **成因**：`hasNothingToExport` 对 `dbFileName` 与 `otherDbFileName` 两个名字都检查了 `.converting` 标记；而导出守卫 `guardAgainstEmptyCesiumSource` 的标记循环和 `openRefusal` 只检查**当前配置格式**的标记。触发：用户以明文格式开始一次转换（写出 `chunks.uncompressed.db.converting`）后被杀，之后在配置里切回压缩格式；该单元没有库文件、也没有原版数据，只剩旧的明文标记。`hasNothingToExport` 因它返回 false（不是空单元）→ 守卫跳过该单元的计数 `continue` → 源计数调用 `openWorldDBForConversionSource`（找配置格式的库）抛 “There is no Cesium database at ...” → `guardCountingFailed` 把整次 Cesium→Anvil 导出以“Could not count the records ...”中止，且报告完全不提真正的残留标记。
- **修改**：`hasNothingToExport` 只把“两种格式的数据库文件存在”视为可导出（去掉两处 `existsStrict(conversionMarker(base))` 条件），并更新注释：配置格式的 `.converting` 标记由导出守卫在最前面统一检查并拒绝（`IN_PROGRESS`）；单独一个（任何格式的）标记没有可导出数据，不算可导出单元。
- **验证**：`R74LogicProbe`：仅含 `chunks.uncompressed.db.converting` 的维度 `hasNothingToExport == true`（0.3.27 为 false），带该维度与真实维度的 TO_ANVIL 导出现在成功（0.3.27 报 “Could not count the records ...”，见对照日志）。

### 1.6 【低：断电耐久性】`FileHelper.atomicReplace`（压实替换数据库）未对父目录 fsync

- **位置**：`FileHelper.java`（`atomicReplace`；import `FileChannel`/`StandardOpenOption`）。
- **成因**：R72 已在 `DatabaseCompact` 对 `.copy` 文件 `force(true)`，但 `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)` 之后没有强制父目录——掉电发生在重命名元数据写回之前时，新的目录项可能不持久（文件内容已强刷也无济于事）。本模组的其他原子替换（跳过清单、Anvil 玩家文件、转换标记）都做了 best-effort 父目录 force，这里漏了。
- **修改**：`atomicReplace` 在移动（含非原子回退分支）之后对 `target.getParent()` 做 best-effort 目录 fsync：`FileChannel.open(parent, READ).force(true)`，`IOException | RuntimeException` 静默忽略（Windows 不能打开目录通道）；内容此前已由调用方强制。
- **验证**：压实任务由 R69/R70 逻辑探针与七版无头探针回归；断电语义按代码复核。

### 1.7 【中：数据安全】`FileHelper.traverseFiles` 对 symlink（符号链接）目录返回空流：整批记录静默漏转

- **位置**：`FileHelper.java`（`traverseFiles` 的 `Files.walk(searchPath, 1)` → `Files.list(searchPath)` + 急切收集）。
- **成因**：R73 的目录预检用 `Files.readAttributes`（跟随链接）把 symlink 指向的目录认作目录，但随后 `Files.walk(searchPath, 1)` 没有 `FOLLOW_LINKS`：JDK 的 `FileTreeWalker` 以 `NOFOLLOW_LINKS` 读根条目，看到的是一符号链接（`isDirectory()==false`），于是只产出链接本身、不进入目录；`isRegularFileStrict`（跟随链接）把该链接判为“非普通文件”过滤掉 → 整个流为空。用户把 `region/`、`poi/`、`entities/` 或玩家 `data/stats/advancements` 符号链接到别的磁盘时，转换枚举到 0 个键：不报错、不计 skipped、不写清单，转换“成功”但该子库的全部记录永远缺失（且 R72 之后已完成转换不会重转补齐）；MIRROR 导出同样枚举不到该目录的目标键。注：Windows 目录 junction 在本环境实测 `Files.walk` 可正常进入（`isSymbolicLink=false`），问题影响真实的符号链接（Linux/macOS 服务器、具备权限的 Windows）。
- **修改**：改用 `Files.list(searchPath)` 枚举直接子项（与 `walk(...,1)` 同深度，且 `Files.list` 打开目录本身会跟随根链接），子项再经同样的 `isRegularFileStrict`/`.db`/规则过滤与 map；用 try-with-resources 关闭目录流。
- **验证**：本环境以 junction 实测 `Files.list` 与 `Files.walk` 结果一致（`[a.txt]`），符号链接语义按 JDK 文档与 `FileTreeWalker` 行为复核；R74 逻辑探针/七版探针/服务端 E2E 的转换路径回归通过。

### 1.8 【低：错误信息】`traverseFilesSafe` 只包住初始打开，消费惰性流时的 `UncheckedIOException` 不带调用方 `onError` 信息

- **位置**：`FileHelper.java`（`traverseFiles` 在方法内急切收集；`traverseFilesSafe` 不变）。
- **成因**：`traverseFiles` 返回惰性 `Files.walk` 流，`isRegularFileStrict`（`filter` 内）与目录遍历本身的属性读取失败发生在调用方消费流（`toList`/`forEach`）时，表现为 `UncheckedIOException`，不是 `traverseFilesSafe` 捕获的 `IOException`；调用方的本地化 `onError`（例如 “Could not resolve regions from directory, aborting.”）永远不会出现，而是把原始 `UncheckedIOException` 冒泡为泛化的阶段失败。fail-closed 本身不受影响（异常仍中止复制）。
- **修改**：在 1.7 的同一改动中把过滤+映射在 `traverseFiles` 内急切 `collect` 成 List 再返回 `list.stream()`，并在内部 `catch (UncheckedIOException)` 后抛出其 `IOException` 原因（若无原因则重新抛出 `UncheckedIOException`）；于是 `traverseFilesSafe` 的 `catch (IOException)` 会以 `new RuntimeException(onError.get(), i)` 包装，错误信息与设计一致。
- **验证**：`R74LogicProbe`/七版探针/服务端 E2E 的正常枚举路径回归；异常消息路径按代码复核。

### 1.9 【中：原生内存】zstd 原生上下文池 `MAX_IDLE_CONTEXTS` 上限存在竞态（check-then-push 非原子）

- **位置**：`common/zstd/ZSTDCompressor.java`（`idleContexts` 字段与 `releaseContext`；import 改为 `ArrayBlockingQueue`）。
- **成因**：`releaseContext` 用 `if (idleContexts.size() >= MAX_IDLE_CONTEXTS) close else push`。`ConcurrentLinkedDeque.size()` 是 O(n) 的弱一致遍历，检查与 `push` 非原子：C2ME 兼容路径在大量虚拟线程上同时归还上下文时，众多线程都可能看到 size < 上限并各自 push，池里长期滞留远超 `MAX_IDLE_CONTEXTS` 的原生上下文（每个上下文含原生压缩/解压句柄）——正是 R72 引入池化要约束的问题。池大后每次归还还要 O(n) 遍历。
- **修改**：`idleContexts` 改为 `ArrayBlockingQueue<ZSTDContext>(MAX_IDLE_CONTEXTS)`；`acquireContext` 仍 `poll()`；`releaseContext` 改为 `if (!this.idleContexts.offer(context)) context.close();`——容量约束由队列原子保证。
- **验证**：`R74LogicProbe`：64 线程用 `CyclicBarrier` 同步后进行并发压缩/解压突发，往返全部正确，反射读取 `idleContexts.size() <= max(4, 2×cores)`（R72 的 8000 次虚拟/平台线程往返与创建上下文上限断言继续通过）。

### 1.10 【低：损坏检测】`CompoundTagSerializer.scan` 对 HALT 根标签的 1 字节非 compound 记录予以接受

- **位置**：`common/serializer/CompoundTagSerializer.java`（`scan` 开头新增根标签检查）。
- **成因**：`NbtIo.parse` 在 `StreamTagVisitor` 对根条目返回 `HALT` 时立即停止；`CollectFields.visitRootEntry` 对非 compound 根返回 `HALT`（已核对 26.4.1 字节码）。因此存储值为单字节 `[0]`（或任意单字节非 compound 类型）时，解析只消耗了这一字节，`stream.available()==0`，尾字节检查通过——`scan` 把它当作合法的空结构记录静默接受；而同一字节串在 `deserialize` 里被 `NbtIo.read` 以 “Root tag must be a named compound tag” 拒绝。损坏记录因此绕过隔离区，同一数据在读取与扫描（结构检查）两条路径上判定不一致。
- **修改**：`scan` 在解析前检查 `input.length >= 1 && (input[0] & 0xFF) == 10`（NBT compound 类型 ID），否则抛 `IOException("Root tag must be a named compound tag (found ...)")`；与 `NbtIo.read`/`deserialize` 一致。根为 compound 后，`CollectFields` 只在更深层返回 `BREAK`（结束当前 compound），不会 HALT，尾字节检查保持有效。
- **验证**：`R74LogicProbe`：`scan(new byte[]{0}, new CollectFields())` 抛 `IOException`（0.3.27 静默接受，对照失败）；类型 1 的非 compound 根同样抛 `IOException`；合法 `CompoundTag` 序列化后 `scan` 正常通过。

### 1.11 【中：内存 DoS】压缩块帧的声明内容大小仅做上限判断：微小伪造帧可先强制分配 256 MiB

- **位置**：`common/zstd/ZSTDCompressor.java`（新增 `STREAMING_ABOVE_BYTES = 8 MiB`、`decompress` 分派、新增 `decompressWithDeclaredSize`）。
- **成因**：对包含压缩块的帧，`validateContentSize` 只能校验 `knownDecompressedBytes`（raw/RLE 块）这个下界——压缩块的真实输出未知。一个 13 字节的伪造帧（single-segment + 4 字节 FCS = 0x10000000，一个 1 字节的假压缩块）通过全部校验（`frameSize > MAX_CONTENT_SIZE` 对“等于 256 MiB”为 false，known=0 ≤ frameSize），随后原代码 `new byte[(int) frameSize]` 先分配 256 MiB，zstd 才在解压时报错。`KVDatabase.getValueRaw` 虽捕获 OOM 并隔离，但并发读取多条损坏记录时可造成分配风暴/堆耗尽（R23S-8 遗留）。
- **修改**：当 `frame.hasCompressedBlock() && frameSize > STREAMING_ABOVE_BYTES` 时不再一次性分配，改走新增的 `decompressWithDeclaredSize(input, dictId, expectedSize)`：用 `ZstdInputStreamNoFinalizer` 流式解压，输出缓冲从 64 KiB 起按需翻倍、上限为声明大小；解码产生的字节少于或多于声明大小都抛异常（`... streaming decode produced N` / `... stream produced more`），`IOException` 包装为 `RuntimeException("Failed to stream-decompress a zstd frame with a declared content size", e)`。合法的大压缩块帧（>8 MiB）逐步增长到声明大小并通过精确长度校验返回；不超过阈值或来自无声明大小帧的路径不变。
- **验证**：`R74LogicProbe`：13 字节伪造帧以含 "stream" 的异常失败（0.3.27 先分配 256 MiB 后由 zstd 报 `Data corruption detected`，对照失败）；9 MiB 全零数据经 zstd 压缩（314 字节）后再解压由流式路径完整还原（9,437,184 字节逐字节相等）。

### 1.12 【低：错误信息】`LMDBInstance` 事务提交三次失败后抛出无原因的 `RuntimeException("Could not commit transactions!")`

- **位置**：`common/lmdb/LMDBInstance.java`（`flushChangesInternal` 的提交重试循环）。
- **成因**：非 `MapFullException` 的 `LmdbException`（`MDB_EIO`、磁盘满、`MDB_BAD_TXN` 等）重试 3 次后，原代码只在 INFO 日志里记录，最后抛 `new RuntimeException("Could not commit transactions!")` 且丢失 `l` 作为 cause；并且最后一次尝试前还会打印误导性的 “trying again (3/3)”。调用方（转换/界面/CLI/层级 close）的失败链里没有 OS/LMDB 原因，难以定位。
- **修改**：在 catch 中处理：非 `MapFull` 且 `attempts == MAX_COMMIT_ATTEMPTS` 时直接 `throw new RuntimeException("Could not commit transactions!", l)`（保留原消息文本，附加 LMDB 异常为 cause）；其余尝试才记录 “trying again (n/3)”。原循环后的独立 `if (attempts == MAX_COMMIT_ATTEMPTS) throw ...` 随之删除。
- **验证**：编译/静态审计与 R69–R74 逻辑探针、七版探针、四套服务端 E2E 回归（正常提交路径行为不变）；失败路径按代码复核。

### 1.13 【低：损坏键】键反序列化不校验长度：损坏的短键以原始 `ArrayIndexOutOfBoundsException` 逃逸

- **位置**：`common/serializer/ChunkPosSerializer.java`、`UUIDSerializer.java`（`deserialize` 长度检查），`common/lmdb/SerializingCursor.java`（`next()` 包装为 `CorruptDataException`）。
- **成因**：LMDB 页无校验和，键也不受 R72 值校验和保护；`ChunkPosSerializer.deserialize` 直接 `readInt(input,0/1)`（8 字节）、`UUIDSerializer` 直接 `readLong`（16 字节），损坏/截断的短键在 `readInt` 里抛 `ArrayIndexOutOfBoundsException`。`SerializingCursor.next()` 不包装，`CesiumWorldStorage.collectKeys` 只再包一层 “Could not iterate on cursor.” —— 导出/升级/`getAllKeys` 以泛化 AIOOBE 失败，无法识别为损坏数据。
- **修改**：两个键序列化器先校验长度（`!= 8` / `!= 16` 抛 `IllegalArgumentException("A ChunkPos/UUID key must be exactly ...")`）；`SerializingCursor.next()` 捕获键反序列化的 `RuntimeException`，抛 `CorruptDataException("A stored key could not be decoded (N byte(s): ...)", malformedKey)`，与损坏值走同样的“损坏数据”语义。
- **验证**：`R74LogicProbe`：`ChunkPosSerializer`/`UUIDSerializer` 对 3 字节输入抛 `IllegalArgumentException`（0.3.27 为 AIOOBE，对照失败）；在真实 LMDB 的 `chunks` 子库里插入 3 字节键后 `getIterator()` 迭代抛 `CorruptDataException`（0.3.27 为 AIOOBE，对照失败）。

### 1.14 【中：数据完整性】世界升级器把同一区域的全部键放进一个 `FileToUpgrade`，混合版本区域在第一个“无需修复”区块后提前停止（后续旧区块不被升级）

- **位置**：`mixin/core/upgrader/MixinWorldUpgrader.java`（`cesiumGetChunks` 的分组逻辑）。
- **成因（已用 26.1 字节码核对）**：vanilla `RegionStorageUpgrader.upgrade()` 对每个 `FileToUpgrade.chunksToUpgrade()` 循环时，用一个布尔标志（局部变量 6）短路：只要有一次 `processOnePosition(...)` 返回 false，同一 `FileToUpgrade` 内后续区块就不再调用 `processOnePosition`。`tryProcessOnePosition` 仅当 `needFix || recreateRegionFiles` 时写入并返回 true——任何已是当前 `DataVersion` 的正常区块都会返回 false。Cesium 的 `cesiumGetChunks` 把同一区域（`regionX.regionZ`）的**所有** LMDB 键放进一个 `FileToUpgrade`，而游标按序列化键序而非数据版本序返回：混合版本区域中一旦先遇到当前版本区块，该区域其后的旧版本区块永远不会被 `processOnePosition` 处理（`upgradeTag`/写回/缓存擦除都跳过），而 `upgradeProgress` 仍以 FINISHED 结束、`addTotalChunks` 统计了它们——状态与 `converted + skipped < totalChunks` 不一致。`--forceUpgrade`/界面「优化世界」因此可能对混合区域只做局部数据升级。
- **修改**：不再按区域分组：`cesiumGetChunks` 直接把游标返回的全部 `ChunkPos` 收集为 `allChunks`，每个键生成一个 `new FileToUpgrade(null, List.of(chunkPos))`。这样每个区块拥有独立的短路标志，前一个无需修复的区块不再影响后面的区块；`addTotalFileFixOperations(upgraded.size())` 与 `addTotalChunks(countChunks(upgraded))` 均等于区块数，进度计数一致（`recreateRegionFiles` 对 Cesium 世界在升级器入口已被拒绝，null `file()` 的 `onFileFinished`/`getPath` 路径已有守卫）。
- **验证**：字节码核对 `RegionStorageUpgrader.upgrade`/`tryProcessOnePosition` 的短路语义；R69/R67 Knot 升级器生命周期探针 14/14、6/6 与服务端 E2E 的 `s7-force-upgrade` 场景回归通过；混合版本区域场景按代码/字节码复核。

### 1.15 【中低：关服清理】R73 的 `stopServer` 异常路径直接关闭层级数据库，未先排空 IOWorker 队列

- **位置**：`mixin/core/MixinMinecraftServer.java`（`cesium$closeRemainingLevelDatabases`）。
- **成因**：`cesium$wrapStopServer` 的 finally 在 `stopServer` 抛异常（`saveAllChunks`/`savedDataStorage.saveAndJoin` 失败等，早于原版的层级关闭循环）时调用 `cesium$closeRemainingLevelDatabases()` 直接 `storage.close()`。`LMDBInstance.close()` 先 `sealStaging()` 再最终提交；而被跳过的 `ServerLevel.close()` 原本会通过 `ChunkMap.close()`/`EntityStorage`/`PoiManager` 排空各自 IOWorker 的队列（`IOWorker.close()` 会等待写入完成），这些仍在排队、尚未进入 `KVDatabase` 暂存的异步区块/POI/实体写入会被封口拒绝并丢失；C2ME 的 key-tail 工作线程也会对着已封口的数据库继续运行。
- **修改**：`cesium$closeRemainingLevelDatabases()` 遍历 `levels` 时：`storage == null` 跳过；`storage.closed()` 跳过（原版正常停服已关，或其 close 的 finally 已关）；对仍未关闭的层级先尝试 `level.close()`（依次排空 IOWorker、再由 `MixinServerLevel.cesium$closeDatabase` 的 finally 关闭数据库），失败则打 error 并在其未关闭时回退为直接 `storage.close()`；随后照旧检查 `closeFlushFailed`/`teardownComplete`。正常停服路径所有库已关，新逻辑为无操作。
- **验证**：静态审计（Mixin 141×5/142×2）与四套服务端 E2E 的正常启动/停止回归；异常停服路径为故障注入型，按字节码顺序核对（`stopServer` 的 `saveAllChunks(false,true,false)` 仅调度不刷盘、层级关闭循环在 `saveAllChunks` 之后、`ServerLevel.close` → `ChunkMap.close` → `IOWorker.close`）。

### 1.16 复核后未改/已知项

- **C2ME `rewrites.chunkio` 关闭但 `chunk-serializer` 仍开启时的 raw 路径（C 路候选 C-2）**：C2ME 的 chunk serializer 会经 `IDirectStorage.setRawChunkData` 直接写 `RegionFile`，绕过 Cesium 的 `IOWorker.runStore` 拦截；Cesium 的 C2ME mixin 只挂在 `C2MEStorageVanillaInterface`（仅 `rewrites.chunkio` 开启时存在）。这是 R66 §4 已记录的 deferred 项（非默认配置，需手动同时关 chunkio 重写并保留 chunk serializer）；本轮复核确认机制仍存在，但没有不依赖 C2ME 内部类版本的干净修复，维持 deferred（配置规避：同时启用 `rewrites.chunkio`，或关闭 chunk serializer）。
- **其余 OK 复核**（三路已逐项核对未发现新问题）：`DatabaseConvert` 的 finished/重试/清单/标记生命周期；`AnvilWorldStorage` 原始头位集与扇区对齐守卫；`KVDatabase` 暂存/提交/回滚/隔离/世代计数；`ZSTDCompressor` 帧解析/字典/窗口/流式无声明大小路径；`KVDatabase` 之外的 `SerializingCursor` 线程绑定与关闭；`CesiumConfig` 读写/隔离/规范化；`MixinMain` 顺序与退出码；客户端三个界面 Mixin；`ServerLevelLifecycle`/`PlayerDatabaseHolder`/升级器生命周期；七版全部 Mixin 目标/描述符/局部变量序（26.1–26.4.1 javap 核对）；`C2MEStorageVanillaInterface` 默认路径。

## 2. 验证结果（0.3.28）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4（真实 26.4 官方服务端字节码 + 26.4.1 merged 补客户端类）**142 项 0 失败**、26.4.1 **142 项 0 失败**（`e2e/r74/logs/audit-*.log`，`R74_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r74/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r74/logs/probes-*.out`）。
- **逻辑探针**：`R69LogicProbe` **26/26**、`R70LogicProbe` **11/11**、`R71LogicProbe` **9/9**、`R72LogicProbe` **35/35**、`R73LogicProbe` **32/32**、`R74LogicProbe` **18/18** `R74_LOGIC_PROBE_ALL_OK`（`e2e/r74/logs/logic-probes.out`；同一 R74 探针在 0.3.27 上运行 10 项失败，见 `probe-R74LogicProbe-against-0327.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、`R72RegionGuardProbe` **17/17**、`R73RawHeaderProbe` **3/3**（`e2e/r74/logs/knot-probes.out`，`R74_KNOT_PROBES_ALL_OK`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **15/15** `R74_RECREATE_ALL_OK`（`e2e/r74/logs/recreate-order.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r74/logs/server-*.log`，`R74_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r74/logs/c2me-raw.out`）。
- **行尾**：`e2e/r74/check_eol_vs_r73.py` 对比 0.3.27 sources.jar：全部 Java 文件行尾风格保持不变（`R74_EOL_PRESERVED_OK`）。
- **交付**：`update_delivery_0328.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.28+26.4.1` | `cesium-26.4` / `mc/26.4` | `ac7f5f2`（0.3.28+26.4）→ `053c2e5`（0.3.28+26.4.1） |
| 26.4 | `0.3.28+26.4` | `cesium-26.4` / `mc/26.4` | `ac7f5f2` |
| 26.3 | `0.3.28+26.3` | `cesium-26.3` / `mc/26.3` | `39644c1` |
| 26.2 | `0.3.28+26.2` | `cesium-26.2` / `mc/26.2` | `a094aa0` |
| 26.1.2 | `0.3.28+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `ead23cd` |
| 26.1.1 | `0.3.28+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `e0148c6` |
| 26.1 | `0.3.28+26.1` | `cesium-26.1` / `mc/26.1` | `b009582` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.28+26.4.1` | 12,509,342 B / `3c2068a90006f69060aa82197caac09409b55f6cce13f7e0d411ef7312393eba` | 284,212 B / `900326f43646091a099d2e101a4a288c7d5bc5c940ffdf95da5ad8104178ab6f` | `b611276ff9478d6d7ab3d4e7d21ace593d09dd8b556d190d639e615b960bde4c` | `a0b9ec2c8ef6bd4c5fa3e079cf9ff12a690b07fb24a513d9f8cf93a9263482fe` |
| 26.4 | `0.3.28+26.4` | 12,509,341 B / `c3e493987167b4e4cb159720f4e2ef38828376ca921addd951e3f73ca6eaa1f4` | 284,212 B / `900326f43646091a099d2e101a4a288c7d5bc5c940ffdf95da5ad8104178ab6f` | `8ffbf3c00c2e5b80a746b0cc7b083043462ba19d3b7a08a6aece7571bb34556a` | `6e31e29f6d26c1f46498db1ee1f391a2d6e14a58cbf9f7165d9c405068057024` |
| 26.3 | `0.3.28+26.3` | 12,509,304 B / `094237525f5ab76de1acebbc476847a1281a7ea7389bef1cca9f749a6052a3d9` | 283,933 B / `38473e8f45f6085a03fbbb7e8b4199923c987d4968bcba1cd75bd77c2f0431f0` | `2ad859259ded20fb965b292c7d0cd994f74dd6cc0cacd7ef531c842155941e14` | `8ad9fc46cd7463a88f89a1c7a24492096c454221b12cf921fcd839ce5211c0cf` |
| 26.2 | `0.3.28+26.2` | 12,509,261 B / `69f828c1427578dfe582f9a1d514e35f733cd24f73088e657995ea68d7634a2e` | 283,283 B / `25b98068479c6cfdecb7d530fe066c551edf118f37b722903f20c88cbbfef5e8` | `e4c3a21af555943facd6d0f6b10636c6aa452879ae681b7b1611cd8e71555cbb` | `fe490276b300503de77e99949c8c28823478d1587c421b2de900f474dfeabf9a` |
| 26.1.2 | `0.3.28+26.1.2` | 12,509,329 B / `a90e84b18c5df9b2d65e9930d61e63650a5c6e85b47708c768d2eca743070e4e` | 284,162 B / `59ff2f71b95fbc6db87c9894005d718da9ffdd6529387dfb95997b43bb458368` | `3a36d4218968bbb6fd4773127b910229e8993eb94c789351343470ee43e78966` | `7bc43c396363f431d03b94f54d93af4279b549aad9d268c4a0b330f4a84a0bb2` |
| 26.1.1 | `0.3.28+26.1.1` | 12,509,328 B / `b68f617f14d374593fea2251dc6c519d8c50e0032a34c86ee7bee577cbd82d8f` | 284,162 B / `59ff2f71b95fbc6db87c9894005d718da9ffdd6529387dfb95997b43bb458368` | `7008d1a93f0d7aea1156cc588c8938f239a8e1e297fd98a4f804daaf4dfda070` | `ab47d11b7e7614f71a5089431a239d132685ac66084fea4972b2bedaa3a5af11` |
| 26.1 | `0.3.28+26.1` | 12,509,326 B / `3837900b2d98ea400a2a52dc9508ac2a7b4d94289cd572c642264706d469aacf` | 284,162 B / `59ff2f71b95fbc6db87c9894005d718da9ffdd6529387dfb95997b43bb458368` | `0f36b6819862a3a1877f1c441d2f74955e7da2bcf9994cc3b91c3d23570af2f2` | `9616fa0ef5bfd949534267ac9979e0d4f892259d5624d99ebe341f75c36bc8f0` |

- 根文档：`USAGE.md` 44,903 B `43b2269f1ad9148b7a328fdf4d153d15763d1c1410854d755e6e731435d45a04`；`README.md` 30,581 B `ef4e735c7ef633cb819828df106647773757e0b0eb019d94beae81dc28e0ad23`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `2231eb69b65ea5938c341910e8f95f6ed869ac66c7131a761648dd9f31f802bd`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.28 七版（`e2e/r74/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.27` 的 77 个 Release / 308 个附件全部保留，合计 **84 个 Release / 336 个附件**。`e2e/r74/verify_github.py` 复核 84/336、0.3.28 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R74-AUDIT-FIX.md`（及 R67–R73）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r74/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.28+<mc>`（8 文件），原 `0.3.27` 归档为 `<mc>/0.3.27/`；每 MC 顶层 + `0.3.17/`–`0.3.27/` 十一个归档 = 12 套，合计 **84 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r74/verify_f_final.py` 逐字节核对根 USAGE + 84×8 共 **673 项 0 不一致**（`0.3.23`–`0.3.27` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r74/check_f_sha256sum.py` 84/84 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r74/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r74/logs/f-backup-sync.log`）。
- **本轮同步情况**：本次 7 个 `0.3.27` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
- **本轮 F 同步事故与恢复**：R74 的 `tools/sync_f_backup.py` 首次运行（2027-01-01 16:29）在 123云盘挂载返回瞬时列目录错误时，把已存在且填满的顶层版本目录误判为“新目录”（`Path.exists()`/`os.listdir()` 假阴性、旧 `current_version` 返回 None），旧 `ensure_dir` 随即对已存在目录再次 `mkdir`——123云盘将该目录重建并丢弃其全部子目录，7 个 MC 的 `0.3.17`–`0.3.27` 共 **77 个历史归档目录被清空**（顶层随后被写入 0.3.28 的 8 文件；事故日志留存 `e2e/r74/logs/f-backup-sync-incident.log`）。恢复：历史字节在 GitHub Releases（84/336）完好；先从本地源组装 **53 个** release.zip（`e2e/r69/old-zips` 42 个 + 123云盘 MountCache 备份 `D:/123pan/123MountProvider/data_cache.bak-r69*` 中按 `_0.._N`+`_t` 分块拼接并逐个校验 SHA-256 的 0.3.23 + `release/` 镜像中的 0.3.24–0.3.27+26.2；汇总到 `e2e/r74/recover-zips/`），其余 **24 个**（0.3.24–0.3.27 × 6 个非 26.2 版本）经 GitHub API 资产端点（`/releases/assets/{id}` + `Accept: application/octet-stream`，本网络直连 github.com 超时/不可达）8 路并行断点续传下载并逐个 SHA-256 校验（`e2e/r74/download_missing_zips.py` → `DOWNLOAD_MISSING_ZIPS_OK` 24/24）；`e2e/r74/restore_f_archives.py` 分两阶段（53 + 24）以加固后的安全协议（永不 `mkdir` 已存在目录：仅父目录列举多次确认不存在后创建一次；`xb` 新建 + settle；逐字节校验）重建 77 个归档目录（`RESTORE_F_ARCHIVES_OK archives=77 missing=0`，两阶段日志 `restore-f-archives-a/b.log`）。
- **`tools/sync_f_backup.py` 安全加固（事故后）**：新增 `list_dir_or_none`/`child_exists`（子目录存在性由父目录列举判定，带重试；父目录列不出则中止而非猜“新”）；`ensure_dir` 仅在父目录列举多次确认不存在后 `mkdir(exist_ok=False)` 一次，已存在但暂时列不出的目录改为等待、绝不 `mkdir`；`current_version` 改用带重试的列目录、列目录成功但无 jar 时多次间隔重试，不把瞬时失败当“无 jar”；`snapshot_and_archive` 改用 `child_exists` 判定存在性并对完整性检查做 5 次重试。
- **事故后复验**：恢复 77 个归档后 `e2e/r74/verify_f_final.py` **673/673** 逐字节 0 不一致（`f-verify-final.log`）；`e2e/r74/check_f_sha256sum.py` **84/84** 目录 `sha256sum -c` 通过（`f-sha256sum-all.log`）；再用加固后的 `tools/sync_f_backup.py` 幂等复验输出 `F_BACKUP_SYNC_OK`（无 verify round 修复行、无 WARN/冲突副本，`e2e/r74/logs/f-backup-sync.log`）。
