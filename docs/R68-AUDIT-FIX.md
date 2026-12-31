# R68：第二轮缺陷复核与 0.3.22 修复报告

日期：2026-12-30
范围：对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致，26.3/26.4 仅保留版本接口差异）继续复核 R67 后的实现，重点处理 R67 报告 §4 记录的边界项及相邻的并发/失败语义；全部修复在六个仓库同步应用。
版本：七个交付号统一从 `0.3.21+<mc>` 升为 **`0.3.22+<mc>`**（`tools/bump_version.py`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【中】两个不同世界的维护任务并发时共享静态跳过清单与 MIRROR 保护集

- **位置**：`maintenance/storage/IWorldStorage.java`（`SKIPPED_BY_KIND`/`MIRROR_PROTECTED`/`isMirrorProtected`）、`maintenance/tasks/DatabaseConvert.java`。
- **成因**：`MaintenanceGuard.register` 只拒绝**同一世界**的重复任务，不同世界可以并发；但跳过的记录按 kind/key 写入进程级静态 `SKIPPED_BY_KIND`，MIRROR 的保护集也是静态 `MIRROR_PROTECTED`。任务 A 的跳过键可能被任务 B 的 `persistSkippedManifest` 排进 B 的清单；任务 B 执行 `prepareMirrorProtection` 会覆盖 A 的保护集，导致 A 导出时丢失对不可读 Anvil 记录的保护（或保护到错误世界的键）。
- **修改**：`IWorldStorage` 新增任务级 `ConversionContext`（跳过计数、按 kind 的跳过集合、MIRROR 保护集），并保留原有静态字段/方法作为无上下文时的兼容回落；`DatabaseConvert` 为每个任务创建一个独立上下文，在 `runOnPlayerData` / `runOnDimension` 的 worker 线程与 `copyBetween` 的每个后台拷贝线程安装/退出上下文（ThreadLocal）。`getRecordForCopy`/`getTargetRecordForFill`/清单持久化与 MIRROR 判定都使用当前上下文。
- **验证**：`R68LogicProbe` 4 项上下文隔离检查全部通过（同线程 A 与另一线程 B 的 skip 集合、保护键互不可见）；R47 跳过清单探针及全部 7 套探针/服务端转换回归通过。

### 1.2 【中】跳过记录清单读取/写入失败仍 fail-open，可能删掉受保护的 Anvil 坏记录

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`readSkippedManifest`、`persistSkippedManifest`）。
- **成因**：
  1. `readSkippedManifest` 捕获读异常后返回空映射并只告警；MIRROR 导出会把空保护集当作“没有要保留的记录”，删除清单本应保护的不可读 Anvil 文件。零字节/被截断的清单（旧版本崩溃残留）会被当成合法空清单。
  2. `persistSkippedManifest` 捕获写异常后仅告警，TO_CESIUM 仍删除 `.converting` 标记并报告成功；之后导出同样会删掉未被记录的坏记录。
- **修改**：`readSkippedManifest` 读取失败或文件为零字节时抛 `IllegalStateException`（仍保留对**单行格式错误**的容忍——R47 探针明确要求，单行坏行继续跳过并告警）；`persistSkippedManifest` 写清单失败时记录错误并抛异常使转换阶段失败，`.converting` 标记与任务失败状态保留，可重跑修复后完成。`prepareMirrorProtection` 读清单失败也会在任何导出写入前终止。
- **验证**：`R68LogicProbe` 2 项（坏行仍被容忍且好行生效；零字节清单 fail-closed）；R47 跳过清单探针 C1–C5 全过（含 C5 malformed 容忍）。

### 1.3 【中】FILL_MISSING 读取目标失败时把任意 RuntimeException 当“缺失”覆盖目标记录

- **位置**：`maintenance/storage/IWorldStorage.java`（`getTargetRecordForFill`）。
- **成因**：原实现 `catch (Throwable)` 只重抛 `Error` 与非 `Exception`，其余 `Exception`（包括实现错误、意外运行时状态）统一降级为“目标没有记录”，随后用 Anvil 旧快照 `set` 覆盖目标 Cesium 记录，并把损坏掩盖为成功转换。
- **修改**：仅捕获 `CorruptDataException`（数据库层对损坏值统一抛出的异常，原始字节已隔离）并视为缺失让 Anvil 修复；其它 RuntimeException 原样传播中止任务（`Error` 仍原样传播）。现在 `KVDatabase.getValue/getValueRaw/scan` 的损坏路径都已被包成 `CorruptDataException`。
- **验证**：`R68LogicProbe` 2 项：损坏目标抛 `CorruptDataException` → 返回 null；意外 `IllegalStateException` → 原样抛出；R48 核心探针全过。

### 1.4 【低中】数据库关闭后 `getStagedValue`/`scanStaged` 仍返回残留 pending 值

- **位置**：`common/lmdb/KVDatabase.java`。
- **成因**：`getValue`/`scan` 在读取 committed 路径会检查 `database.closed()` 并返回无数据，但 staged 快路径在 `storage.closed()` 后仍可读出 `pending`/`snapshot`（例如最终 flush 失败后 `rollbackCommit` 把批次放回 `pending`，或 close 封口期间尚未来得及清空的数据）；同一关闭数据库可能对同一 key 返回不一致（staged 有值、committed 无值），且把未持久化的写入当成可用数据。
- **修改**：`getStagedValue` 与 `scanStaged` 在开头检查 `this.storage.closed()`：前者返回 `StagedValue(false, null)`、后者返回 false，由后续 committed 路径一致回答“无数据”。
- **验证**：静态审查/编译；R66 staged/cursor 专项探针与七版探针通过（关闭前 staged 可见语义不变）。

### 1.5 【低中】`worldHasCesiumData` 把带 `.converting` 标记的半成品库当作“已完成转换”；`openWorldDBExclusive` 未检查同文件 live 实例

- **位置**：`CesiumMod.java`（`worldHasCesiumData`、`openDBExclusive`）。
- **成因**：
  1. `openRefusal` 对“玩家库为空但原版 `.dat` 存在”的特殊豁免依据 `worldHasCesiumData` 只看是否存在 `chunks.db`；若该库仍带 `.converting` 标记（转换中断），仍然返回 true，使空玩家库被放行。原实现还用 `Files.walk(...).toList()` 一次性物化全部文件。
  2. `openWorldDBExclusive` 不进 `OPEN_DATABASES` 也不等待 teardown；若同文件存在 live/未完成 teardown 的实例（例如异常路径遗留或直接 API 调用），会在旧 Env 仍映射/提交时用 `MDB_NOLOCK` 再开一个 Env。
- **修改**：
  1. `worldHasCesiumData` 改为流式 `anyMatch`：找到 `chunks.db`/`chunks.uncompressed.db` 后检查其 `.converting` 兄弟文件不存在才算已转换数据。
  2. `openDBExclusive` 在格式护栏前检查 `OPEN_DATABASES` 同文件条目，若 `!live.teardownComplete()` 则抛 `IllegalStateException("... still open or being torn down; close it before compacting.")`；完全关闭（`teardownComplete`）的旧条目允许并继续原逻辑。
- **验证**：`R68LogicProbe` 4 项：带 marker 不计已转换、无 marker 计已转换、exclusive 在 live 实例时拒绝、关闭后可独占打开。

### 1.6 【低】`auto_convert` 的世界信息检查异常会落入 `Main.main` catch-all 并以退出码 0 结束

- **位置**：`mixin/convert_server/MixinMain.java`（`cesium$runAutoConvert`）。
- **成因**：`MCHelper.createWorldInfo(registryAccess, levelAccess)` 未在 try 内；若读取 level stem/注册表失败（损坏 level.dat/datapack 等），异常从注入点冒泡到 `Main.main` 的最外层 `catch (Throwable)`，原版只打印 "Failed to start the minecraft server" 并正常返回（exit 0），与 R40/R52 已确立的“启动失败必须非零退出”相反。
- **修改**：捕获 `Throwable`，`LOGGER.error("Could not inspect the world for auto_convert; refusing to start ...")` 后 `System.exit(1)` 并 return；不再落入主线程的 exit 0 兜底。
- **验证**：静态审计与 26.1/26.4.1 服务端 9 场景（auto_convert 正常路径 s2）通过。

### 1.7 【低】IOWorker 挂载窗口的字段可见性与 NPE 防护

- **位置**：`mixin/core/storage/MixinIOWorker.java`。
- **成因**：`database` / `databaseSpec` 两个 `@Unique` 字段非 volatile，由构造线程写入后由 IO/C2ME worker 线程读取；且 `cesium$read` / `cesium$scanChunk` 只判 `database` 不判 `databaseSpec`，在 `setStorage` 与 `setSpec` 之间的窄窗口并发读会以 null spec 调用 `getDatabase(null)` 造成 NPE（而非走无数据分支）。
- **修改**：两个字段改 `volatile`；读取/扫描分支追加 `this.databaseSpec == null` 视为已关闭/无数据（写入分支上一轮已判空）。
- **验证**：编译、静态审计、26.1（无/同装 C2ME）与 26.4.1 服务端 9 场景回归通过。

### 1.8 【低】C2ME `parseRaw` 未拒绝 NBT 之后的尾部多余字节

- **位置**：`mixin/compat/c2me/MixinC2MEStorageVanillaInterface.java`（`cesium$parseRaw`）。
- **成因**：`NbtIo.read` 只消费一个 NBT 根标签，读取后不检查 `DataInputStream.available()`；正常 `CompoundTagSerializer.deserialize` 明确拒绝尾部多余字节，两条路径对损坏/截断 raw chunk 数据接受度不一致。
- **修改**：`cesium$parseRaw` 读取后若 `input.available() != 0` 抛 `IOException`（包装为 `UncheckedIOException` 使 store future 失败）。
- **验证**：C2ME 同装服务端 9 场景 32/32；`e2e/r68/run_c2me_raw.py`（C2ME `gcFreeChunkSerializer=true` raw 路径）`C2ME_RAW_OK`（setblock/summon 跨重启读出、0 `.mca`、dbverify PASS）。

### 1.9 【文档】R67 后的 HANDOFF-2026-12-30 中仍有旧示例与旧报告名

- **位置**：`HANDOFF-2026-12-30.md`（§3.1/§3.2 的 0.3.20 示例、§5.1 的“最近报告 R66”/R57–R66、§6 规则9、§7 索引）。
- **修改**：同步更新为 R68 当前示例/报告名/顶层与归档版本；并修正 §5.3 目录布局检查脚本里 `files[-1] == "SHA256SUMS.txt"` 的大小写排序误判（改为 `"SHA256SUMS.txt" in files`）。

## 2. 验证结果（0.3.22）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **144 项 0 失败**；26.4/26.4.1 各 **145 项 0 失败**（`e2e/r68/logs/audit-*.log`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r68/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4.1/26.4 各 7 个、共 198 断言 0 失败（`e2e/r68/logs/probes-*.log`）。
- **R68 专项探针**：`R68LogicProbe` **10/10** `R68_LOGIC_PROBE_ALL_OK`（上下文隔离 2、清单 fail-closed 2、目标读取异常语义 2、`worldHasCesiumData` marker 2、exclusive open 2；日志 `e2e/r68/logs/probe-R68LogicProbe.log`）。
- **官方服务端 9 场景**：26.1 无 C2ME `R62_SERVER_ALL_OK` 32/32、26.1 同装 C2ME `R63_C2ME_SERVER_ALL_OK` 32/32、26.4.1 `R58_SERVER_ALL_OK` 32/32、26.2 `R59_SERVER_ALL_OK` 32/32（`e2e/r68/logs/server-*.log`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r68/logs/c2me-raw.log`）。
- **交付**：`finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.22+26.4.1` | `cesium-26.4` / `mc/26.4` | `b099e91`（0.3.22+26.4）→ `964efd4`（0.3.22+26.4.1） |
| 26.4 | `0.3.22+26.4` | `cesium-26.4` / `mc/26.4` | `b099e91` |
| 26.3 | `0.3.22+26.3` | `cesium-26.3` / `mc/26.3` | `3b9ac56` |
| 26.2 | `0.3.22+26.2` | `cesium-26.2` / `mc/26.2` | `e4198f6` |
| 26.1.2 | `0.3.22+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `c07c055` |
| 26.1.1 | `0.3.22+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `d2f0365` |
| 26.1 | `0.3.22+26.1` | `cesium-26.1` / `mc/26.1` | `441a486` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.22+26.4.1` | 12,482,950 B / `f42c8cd6dfce0b62f4e4c47ebe77809fdb4646cdf1d7479544fa529c5d8aff30` | 258,663 B / `365c093d2aaf1ffcb3e4af3caaa6db3197bcd9466e48d19752d2e6927ee17390` | `481d87cb9d83bd8412f44b0c5098146d554f9fa6cba75504599691f01853cd52` | `c15f00fb0d7d1dc0d85fa320e270cb1d2b9fcf6e1c361b32e68e2175c1a1c774` |
| 26.4 | `0.3.22+26.4` | 12,482,949 B / `dc48cccd135b605271ab07b035fae6c0ca33e2af0f86db79ed7ebe9e29317466` | 258,663 B / `365c093d2aaf1ffcb3e4af3caaa6db3197bcd9466e48d19752d2e6927ee17390` | `9b1017b5ac9e5b118b057b4444048f8b2e1ff7c5382ddf8d7311764ad45a4e7b` | `60375dec4a097a8f7309712e1e53e8ee2f0957a2bb1f8360f7f5def4ff2d01fb` |
| 26.3 | `0.3.22+26.3` | 12,482,904 B / `1c180f4e83b0367d76a9a885bf766bc33ff1819059b4bd61b024c0acf3a01a4a` | 258,377 B / `9d110e287de9f7907662018a75993d9b5c3edd082a293e480b4dd849d06feba4` | `316780bbad900084ceb64fac118e612d6bdefa55b8d1913e2137fbb0d87c6e86` | `809481539074bd0a498db682bb2658b68e303a7c171a62929b56b8b8b6d7ed85` |
| 26.2 | `0.3.22+26.2` | 12,482,849 B / `88b56c26de74e374084ac70ce0eead615196f5d742a473d61716c9c129a3a172` | 257,716 B / `8cac6b94b6cd065c8a087612f0179ec33931b57cd7cb7fc351a2732184db4136` | `393b3be08e3d734917497015f2bf2e34ceec83e5075cfe5d3a32c294747c7d42` | `f93767f7ba7cb2c2c99372827e639bb9a0b5ed6a597248fa45f7bf2b33acf07c` |
| 26.1.2 | `0.3.22+26.1.2` | 12,482,919 B / `469411b7986b0457702b49b7ac5dfb6b63a2395aef06f400cb51ea3c6eb6889e` | 258,483 B / `9cfb8544cc68f5e20089475395be1cacb3751522a12ebd93c89c634e32a71cd4` | `8a44c9a3e1b8d35baa05b683dedae05054a33516e589e7e437c5a38b73aec966` | `a21b352ee494f116c2ba5452a4859906279dbb09561164a6617ac9f68765008c` |
| 26.1.1 | `0.3.22+26.1.1` | 12,482,917 B / `58057d12eee0c6e83f8c1d31c17f6b81b8d5909cbc9148d1417e2acde531079a` | 258,483 B / `9cfb8544cc68f5e20089475395be1cacb3751522a12ebd93c89c634e32a71cd4` | `5a2aa036bb48aa9496e9b6d29094ef3e1bbabb914d8df6ba6338b4616f5b04be` | `f00dceabc45c7d39cf2212630d18709756a5a4c3363dffadd9a42f9e4fdfdea2` |
| 26.1 | `0.3.22+26.1` | 12,482,915 B / `947f68858230cb0e0df42d9e4baaf054f4bf052533f3f5d27474f99f82e2aa96` | 258,483 B / `9cfb8544cc68f5e20089475395be1cacb3751522a12ebd93c89c634e32a71cd4` | `0826f8bc775f02bd619a2fc364500e029a771c21715dfb4cf5245ef6d00dd1a0` | `1178ba1a6cb1e5df4da946710a8218126f47a60397a44bb048a11136ace27f1e` |

- 根文档：`USAGE.md` `128da614aa595d4d872bdd7b0091a63847e8ce17461d695bc00b6cd5fe1cbde2`；`README.md` `479ced76f0023a49e05eb53d78bdbae9cd4b88a5a3935d1e9b8c9f42ba36187b`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `8aa43f8003576e178b88f16998e4f291360ef416d86075bb404a8c7cde4f5cd1`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身）。

## 5. GitHub 与 F 盘备份

- **GitHub**（`daqwq/cesium-fork`，2026-12-30）：共 **42 个 Release、168 个附件**（历史 0.3.17–0.3.21 各 7 共 35 个全部保留，新建 7 个 `0.3.22` Release 各 4 附件）；0.3.22 的 28 个附件 sha256 digest 与桌面/本地文件全部一致；7 个分支 HEAD 与本地发布仓一致；7 个 0.3.22 标签指向正确提交（`mc/26.4` 双提交 `0.3.22+26.4` / `0.3.22+26.4.1`）；`main` 含 `docs/R68-AUDIT-FIX.md`、`docs/R67-AUDIT-FIX.md`、`USAGE.md`、`CHANGELOG.md`，`MOD-DESCRIPTION.md` 与 `PUBLISHING.md` 为 404（`e2e/r68/verify_github.py` → `e2e/r68/logs/verify-github.log`，`VERIFY_GITHUB_OK`）。
- **发布过程说明**：本轮 GitHub HTTPS git 传输在对 tag 做 force push 时持续 `Connection was reset` / 300 s timeout（API/curl 正常）；分支（含 main）已先推送成功，7 个 0.3.22 标签改用 GitHub API 创建并核对 sha，随后执行 `python tools/publish_github.py --skip-git-push` 完成后 6 个 Release 资产上传与重试后的 `0.3.22+26.4.1` 上传（`e2e/r68/logs/publish-github-releases*.log`，`PUBLISH_GITHUB_OK`）。`tools/publish_github.py` 新增 `--skip-git-push` 选项供 git 传输异常时使用。
- **F 盘备份**（`F:\mod\cesium-fork`）：`tools/sync_f_backup.py` 输出 `F_BACKUP_SYNC_OK`（`e2e/r68/logs/f-backup-sync3.log`（脚本最终补丁后再次运行 `e2e/r68/logs/f-backup-sync-final.log` 仍为 `F_BACKUP_SYNC_OK`））；七个 MC 目录顶层为 `0.3.22+<mc>` 的 8 文件，原 `0.3.21` 已归档为 `<mc>/0.3.21/`（每个 MC 目录现有顶层 + `0.3.17`–`0.3.21` 共 6 套，合计 **42 套目录**）；根 `USAGE.md` 与桌面一致；全部 42 个目录 `sha256sum -c SHA256SUMS.txt` 通过、每套恰好 8 文件且无 `PUBLISHING.md`/`USAGE.md`、当前版本 49 个文件与桌面逐字节 SHA 一致（`ALL_F_SHA256_OK`、`F_CURRENT_MATCH_DESKTOP OK sets 42`）。
- **同步脚本加固**：本轮 123 云盘在并发上传繁忙时出现 `OSError [Errno 22]`、空部分归档目录以及 4 个 `SHA256SUMS.txt` 上传后读回全 `0x00`；`tools/sync_f_backup.py` 已改为：空/不完整归档目录（当前顶层仍是旧版）可移除重建、SHA256SUMS 始终用**桌面字节**计算（不再读 F 可能为全 0 的字节）、增加 8 轮 8–12 s settle 校验与 6 轮最终校验修复、写/读/校验重试；清理空目录后重跑 `F_BACKUP_SYNC_OK`。
