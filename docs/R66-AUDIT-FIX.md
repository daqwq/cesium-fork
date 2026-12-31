# R66：全量 bug 排查与数据安全/C2ME 并发修复（0.3.20）

日期：2026-12-30
范围：使用三个独立只读子审查代理分别审查「LMDB/zstd 存储核心」「维护转换/玩家/升级 Mixin」「C2ME 兼容层与交互」，主线同时审查配置/GUI/工具类并补充回归。
版本：七个版本统一从 `0.3.19+<mc>` 升为 **`0.3.20+<mc>`**（`tools/bump_version.py`）。
用户规则：本次起所有更新**不修改、不删除任何 `PUBLISHING.md`**；已确认根目录与七个子目录的 `PUBLISHING.md` 保持原内容（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`），`e2e/r59/finalize_all.py` 也已改为跳过 `PUBLISHING.md`。

## 1. 找到并已修复的真实 Bug

### 1.1 Cesium → Anvil 导出不拒绝带 `.converting` 标记的不完整源库（高危，已实测复现数据被删）

- **位置**：`maintenance/tasks/DatabaseConvert.java` 的 `guardAgainstEmptyCesiumSource` 原先只把玩家库+各维度源记录数相加，
  只要合计非 0 就放行 MIRROR 导出，不检查 `.converting` 标记。MIRROR 对源缺失且不在 `.skipped` 保护集里的目标键执行删除。
- **实测复现（0.3.19）**：给 Cesium 源库加上 `chunks.db.converting` 标记后执行 `--cesiumConvertTo anvil`，
  旧版打印 `World conversion finished successfully`，9 个 Anvil `.mca` 文件中 **5 个被删除、全部 9 个被改动**（剩余 4 个），随后才在普通启动护栏处拒绝打开
  （`e2e/r66/test_export_marker.py`、日志 `export-marker-0.3.19_26.1.repro.log` 输出 `R66_EXPORT_MARKER_BUG_REPRODUCED`）。
- **修复与验证（0.3.20）**：`guardAgainstEmptyCesiumSource` 在计数/复制之前逐一检查玩家库与各维度 Cesium 源库的
  `*.converting` 标记，存在即抛出 `IllegalStateException`（提示先重跑 Anvil→Cesium 续转或从完整备份恢复），在写任何 Anvil 文件前终止。
  0.3.20 实测 `R66_EXPORT_MARKER_OK`：导出未完成（`completed=False`）、`Refusing Cesium -> Anvil export` 出现在日志中、
  Anvil 文件 **9/9 完全不变**、marker 保留、无 crash-report。

### 1.2 非 C2ME 的区块/POI/实体与玩家数据/统计/进度读取不查 KVDatabase 待提交 staged 值（高危，回档）

- **位置**：`MixinIOWorker.cesium$read`/`cesium$scanChunk` 以及 `MixinPlayerDataStorage`、`MixinServerStatsCounter`、
  `MixinPlayerAdvancements` 都调用 `KVDatabase.getValue`/`scan`（只读已提交 LMDB）。
- **触发**：vanilla `IOWorker` 在 `runStore` 前把键从 `pendingWrites` 移除再 `stageChange` 到 KVDatabase，而 LMDB
  `flushChanges()` 在后台异步线程执行（高负载或前一提交未完时会跳过 tick）；窗口内重新加载区块/POI/实体，或玩家断线保存后
  在 flush 前重连（stats/advancements 缓存已从 Map 移除），都会读到上一次提交的旧值或 `null`（新区块按种子重生成、新玩家回出生点）。
- **修复**：在 `KVDatabase.getValue` 开头先查 `getStagedValue`（pending 与提交中 snapshot 均可见，删除返回 null），
  `scan` 先查 `scanStaged`（已暂存则直接扫描/跳过删除并返回）。所有 `getValue`/`scan` 调用方（普通 IOWorker、玩家三存储、
  C2ME 兼容读路径）自动获得一致逻辑可见性；只读转换源没有 pending 不受影响。

### 1.3 LMDB MapFull 扩容固定小步长×64 次封顶，大批次提交失败可能丢数据

- **位置**：`LMDBInstance` `growMap()` 每次只加 `resizeStep`（玩家库三 spec 合计 384 KiB），最多 64 步（约 24 MiB）；
  Compact 后 map 紧贴数据，大服一次大批次（积压重试 / 关服最终 flush）超过预算即抛异常，`close()` 只记 `closeFlushFailed` 后关闭环境丢数据。
- **修复**：几何扩容 `step = max(resizeStep, oldSize/4, 4 MiB)`（防 `Long` 溢出），64 步预算可覆盖极大增量。
- 同时把 `for (txn : databases) txn.prepareCommit()` 移入 `commitFailure` 的 `try` 块内，避免多库 `prepareCommit` 中途抛异常（如 OOM）
  导致部分库卡在 `committing=true` / `snapshot` 状态。

### 1.4 C2ME 兼容写入链与关闭语义的一组并发问题

1. **单全局写链在链内 `.join()` 序列化 future 造成队头阻塞**：原先 `setRawChunkData(Future)` 在全局串行链内 `.join()`，
   某位置慢 future 会卡住该 worker 所有其它位置的写入、`synchronize` 与 `close`。
   **修复**：改为按 `ChunkPos` 的独立 FIFO 写链（`Map<ChunkPos, CompletableFuture<Void>>`，在 `synchronized(this)` 内链接并自动清理），
   同一位置的写入严格按提交顺序，不同位置互不阻塞；`setRawChunkData(Future)` 使用 `thenApplyAsync` **非阻塞组合**，绝不 `.join()`。
   同时消除了「inflight map 登记与入链两把锁分离」导致的同 key 乱序问题。
2. **关闭不封闭入口且丢弃写入仍返回假成功**：`stageTag` 在数据库关闭/封口时只打日志 return，`close()` 只排空当前链尾，迟到写被丢弃却返回成功 future。
   **修复**：新增 `KVDatabase.tryStageChange` 返回 `boolean` 并在封口/关闭时返回 `false`（原 `stageChange` 保持原有非抛错行为）；C2ME mixin
   `cesium$stageTagChecked` 遇到关闭/拒绝直接抛异常（future 异常完成）。`close()V` 先置 `closedFlag` 封闭新写入，排空当前所有位置链尾并
   `flushChanges()`，用共享 `closeFuture` 让并发/重复 close 都等待同一排空完成。`loadAsync`/`scanChunk`/`synchronize` 在 worker 关闭后按 C2ME/vanilla 语义
   返回 `CancellationException`/`RejectedExecutionException` 异常 future（worker 关闭、LMDB 仍开的阶段读按原安全语义处理）。
3. **读回调在写链线程内联执行可能导致写链卡顿/自死锁**：原先 `inflight.whenComplete`（非 async）在写任务线程里 `result.complete`，
   调用方非 async 回调在该线程运行，若再 `store(...).join()`/`synchronize().join()` 会自死锁。修复：`loadAsync`/`scanChunk` 用
   `cesium$chainAfterKey` 链在该 key 尾部之后，通过 `Thread::startVirtualThread` 在独立虚拟线程执行读/扫描（并对调度异常 `completeExceptionally`）。

### 1.5 其它已修复边界问题

- **`C2MEMixinPlugin` 插件启用条件**：原先强制要求外层聚合包 `id="c2me"`，但 `c2me-rewrites-chunkio` 子模块只依赖 `c2me-base`，
  独立安装子模块时兼容层不生效而 C2ME 继续写 `.mca`。现改为只要求 `c2me-rewrites-chunkio` 加载且目标类存在。
- **`MaintenanceGuard.canonical`**：路径尚不存在时原先回退到未解析符号链接/别名的绝对路径，与创建后第二次解析的 `toRealPath` 不同，
  导致同一 LMDB 文件两个缓存键/两个 Env（`MDB_NOLOCK`）。现改为解析**最近存在祖先的 realPath** 再拼接缺失后缀。
- **`SerializingCursor` 跨线程 close 泄漏读锁**：非持有读锁线程 close 时先置 `closed=true`、关 txn 再在 unlock 抛
  `IllegalMonitorStateException`，原线程永远无法再解锁，导致 flush/close 永久卡死。现 `close()` 先检查线程亲和性，非打开线程直接抛
  `IllegalStateException` 而不改变状态；打开线程随后仍可正常 close。
- **`Cesium-Async-Save` 非 daemon 线程**：`stopServer` 若中途抛异常跳过 TAIL 关闭 executor，JVM 无法退出。现设为 daemon。

## 2. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.20+26.4.1` | `cesium-26.4` / `mc/26.4` | `2fa1880`（0.3.20+26.4）→ `52dfeda`（0.3.20+26.4.1） |
| 26.4 | `0.3.20+26.4` | `cesium-26.4` / `mc/26.4` | `2fa1880` |
| 26.3 | `0.3.20+26.3` | `cesium-26.3` / `mc/26.3` | `1680cd1` |
| 26.2 | `0.3.20+26.2` | `cesium-26.2` / `mc/26.2` | `9d2aa4f` |
| 26.1.2 | `0.3.20+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `ebe2e9b` |
| 26.1.1 | `0.3.20+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `7bcd0ca` |
| 26.1 | `0.3.20+26.1` | `cesium-26.1` / `mc/26.1` | `3a242fa` |

## 3. 验证结果

- Vanilla Mixin 静态核对：26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 各 **145 项 0 失败**；26.4 / 26.4.1 各 **146 项 0 失败**
  （`e2e/r66/audit-<ver>.log`）。
- C2ME 描述符审计：8 个注入描述符对 7 个 C2ME 构建全部 `methods=13 missing=[]`（`e2e/r66/audit-c2me-matrix.log`，`C2ME_MATRIX_AUDIT_OK`）。
- 七版无头探针套件：各 7 探针、共 198 断言全部 0 失败（`e2e/r66/probes-<ver>.log`）。
- 专项探针：
  - `R66StagedAndCursorProbe`（7/7）：`getValue` 在 flush 前读到 staged 值与 staged 删除、跨线程 cursor close 被拒绝且不泄漏锁，
    `R66_STAGED_CURSOR_PROBE_ALL_OK`（`e2e/r66/probe-R66StagedAndCursorProbe.log`）。
  - `R66MapGrowProbe`（3/3）：45×1MiB 非压缩随机 NBT 大批次写入小初始 map 一次 flush 成功且提交读回，`R66_MAP_GROW_PROBE_ALL_OK`
    （`e2e/r66/probe-R66MapGrowProbe.log`）。
  - 不完整源导出护栏对比测试：0.3.19 复现 5 个 `.mca` 被删（`R66_EXPORT_MARKER_BUG_REPRODUCED`），0.3.20 拒绝且 9/9 原文件不变（`R66_EXPORT_MARKER_OK`）。
- 官方服务端 9 场景回归（各 32 检查）：
  - 26.1 无 C2ME `R62_SERVER_ALL_OK`、同装 C2ME `R63_C2ME_SERVER_ALL_OK`
  - 26.1.1 `R61_SERVER_ALL_OK`、26.1.2 `R59_SERVER_ALL_OK`、26.3 `R57_SERVER_ALL_OK`、26.4 `R58_SERVER_ALL_OK`、26.4.1 `R58_SERVER_ALL_OK`
  - 26.2：使用原生 26.2 转换夹具跑同套 9 场景 `32/32`（`e2e/r66/server-26.2.log`，`R59_SERVER_ALL_OK`；26.2 实例在这台机器上每个启动约 100–160s）。
- 无 C2ME 矩阵：七版删除 `.mca` 夹具启动写入全过（26.4.1 首轮日志出现外部 Mojang `discovery.minecraftservices.com` 网络超时告警被错误过滤器计入，
  与 Cesium 无关，单独重跑 26.4.1 为 `STANDALONE_MATRIX_ALL_OK`，错误 0）。
- 与 C2ME 同装矩阵：七版在修正测试夹具 `NoGravity` 后全部 OK（此前测试里 y=100 召唤的猪从高处坠落摔死或单区块 force-load 不满足实体 tick 票导致假阴性，非模组缺陷）。
- 不做 `save-all` 直接 `stop` 的关闭刷盘测试：七版（扩大 forceload 保证实体 tick）全部 `CLOSE_FLUSH_OK`、方块与实体跨重启读回、0 `.mca`、dbverify PASS。

## 4. 本轮刻意保留、未改的边界项（低概率/需特定配置，已在报告说明）

- **多世界并发 API 任务共享静态跳过清单状态**（`IWorldStorage.SKIPPED_BY_KIND` / `MIRROR_PROTECTED`）：标准 GUI/CLI 为串行单任务；
  维护护栏本身允许不同世界并发注册任务，若未来开放多任务并发 API，应改为任务实例级上下文。本轮未改共享存储接口签名。
- **C2ME 配置手动关闭 `rewrites.chunkio` 但保留 `chunk-serializer` 开启**：此时 C2ME 在普通 `IOWorker` 上注入的 raw 路径直写 RegionFile 绕过 Cesium。
  C2ME 默认配置 `rewrites.chunkio` 为开启；如自定义关闭 C2ME chunk-IO rewrite，请勿同时开启 C2ME 的 raw chunk serializer。
- **客户端优化世界（`--forceUpgrade`）多维度 init 后某一维度中途失败**：当前 wrapper 只关闭当前维度 storage，未执行 upgrade 的后续已 init 维度 storage 可能需重启客户端才完全释放（CLI 路径随后 `System.exit` 兜底）。
- `CompoundTagSerializer.scan` 与 `deserialize` 的尾部字节差异：未贸然加 `available()==0` 检查，因为 `StreamTagVisitor` 允许提前终止扫描，正常合法记录也可能留下未读字节。

## 5. 产物与最终哈希（最终 `finalize_all.py` 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.20+26.4.1` | 12,474,604 B / `b29fbe4ec6c9a54e47314f3ada482b9c1a94bfb9856b1df8a25e798ea550d0b4` | 251,996 B / `5b074f59bd351530f087cdf42c86989bb270d1ac695d8e4cd1bd1949aa7b7c5c` | `6da648d8952e385bb7169a623685b53ff5914f4c1db8de9b60adf3fe7e5284d6` | `48890330b364c1ada61e21bbe3c073223e76e727b05b4430a082d57425a7e00a` |
| 26.4 | `0.3.20+26.4` | 12,474,603 B / `d8be53ccbd8db1e0bda34991463929b0319fe46cc485547d49522e4cd8cdadce` | 251,996 B / `5b074f59bd351530f087cdf42c86989bb270d1ac695d8e4cd1bd1949aa7b7c5c` | `940459f001d6d05994cb8a88edcfcf1f39e14c721837e0316f82e6e01b0d3f25` | `490c1133e6f759c758862cbf818e1ac067d9af173cff609ed25cc89124eaaff5` |
| 26.3 | `0.3.20+26.3` | 12,474,533 B / `d3d13bfa61fd883f00a86cfd6c9a73a0c68b57e7e6e78bd93165c79f8475f374` | 251,623 B / `a3b9583314c3b00b6bb7308db2ce2d1387d13922b88871fc487806f77d2e9e76` | `ec1090c701318507b9e2635d68ac0757d0e217d2ab9f3284653ce7b8581b5514` | `2b53956cac43130b2450f7720fc0eb3a41037865f9f3b7cbe58e6e9d6ad01f4d` |
| 26.2 | `0.3.20+26.2` | 12,474,478 B / `d52fca38e16f6d0d44c11fb0fecda5d911d91afa400973e49591f19f136faa57` | 250,962 B / `4cd3b35add11085fec980bd51ee4c1909b4f6b14c48dc0ac30bece567b18fd8e` | `3a19fda0ecbee5e0133aa08a087d72a7e9127fbb5e9f42878a4c9fba729fe34f` | `85e739f1babfd3998320cad691e5da08414337ede46e268fb51bf491df1d2d26` |
| 26.1.2 | `0.3.20+26.1.2` | 12,474,549 B / `f13c21c9e8ef23b584bcd626f54310c3aa63a9dd9ff8b176601f77c8e7d13b17` | 251,737 B / `cdadf8f9316a216940337fa4abb20791c6c46d52b5bd1f4dfecc98394161f4e2` | `818001bf129427e1daaf6352d7ff6776edb06990f76b45888cbdc61987ef8a53` | `5c81ce5f7ada6134bc231ed2152e31ec7941d5dd9829bc944e70dd304ffd8865` |
| 26.1.1 | `0.3.20+26.1.1` | 12,474,547 B / `c6e2c4355262fc3523c864a10e017891f48a1b4cc0e9ea7a3a2c963add1b07c9` | 251,737 B / `cdadf8f9316a216940337fa4abb20791c6c46d52b5bd1f4dfecc98394161f4e2` | `f44f7f4c71b326eca75c6e9704fdba8161b48211b8731cf9813a37af79fedde8` | `7298ce47f5caac88010e732fa606139b0a0b5dab0951c7d62f28073b23f1edb8` |
| 26.1 | `0.3.20+26.1` | 12,474,545 B / `a05f05dbc609a75f6a3604e92930f9a31f4579516bd3a2c0504c7da8fd371be9` | 251,737 B / `cdadf8f9316a216940337fa4abb20791c6c46d52b5bd1f4dfecc98394161f4e2` | `4fb86da607b5c1b2ce1d555583775a1a973c43e3019b9c577992553ff06846e6` | `ab73fa8ff1ed510201a95c00a5465373ca71b1c2320cd127a9122e18292dd713` |

- 根文档：`USAGE.md` `43972478dcb28a8bd9d29261214d5c816d8c58c9b14bb9b19786bc2a54ca42d4`、`README.md` `5ab1c74f9c6afa72af8ad35afb14c19f8eef4403cd5983b0cc2bee3391f50dc8`；**冻结保留**的 `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；
  `MOD-DESCRIPTION.md` 132 行 `8200cdfee8b33d16363b1b69b241701832e80166a6df41953395da1b2ca34480`。
- 所有 PUBLISHING.md 内容未变，仍作为文件列入各目录 `SHA256SUMS.txt`（SHA256SUMS 本身因新 jar/文档而更新，不影响 PUBLISHING.md 文件内容）。
- **GitHub 发布验证（2026-12-30）**：GitHub API 确认共 **28 个 Release**（历史 0.3.17 / 0.3.18 / 0.3.19 共 21 个全部保留，新建 7 个 `0.3.20` 各 4 附件）；0.3.20 的 28 个附件 `digest`(sha256) 与本地文件全部一致；7 个分支 HEAD 与本地发布仓一致；7 个 `0.3.20` 标签指向正确提交；`main` 含 README/USAGE/CHANGELOG 与 `docs/R66-AUDIT-FIX.md`；`MOD-DESCRIPTION.md` 为 404（`e2e/r66/verify-github.log`）。
