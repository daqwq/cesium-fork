# R80：第十四轮缺陷复核与 0.3.34 修复报告

日期：2027-01-02
范围：在 R79 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/守卫/导出/界面；B：存储/编解码/配置；C：Mixin/C2ME/生命周期），重点回归复核 R79 改动并验证候选：修复悬空/非普通数据库路径未纳入共享 `openRefusal` 与客户端/专用服务端预检、`isFinishedConversion` 把悬空/目录/0 字节数据库误判为已完成、转换目标在失败前删除既有 `.skipped` 保护清单，以及玩家导出原子替换破坏符号链接；全部模组修复在六个仓库同步应用。C 路审查未发现新的 Mixin/C2ME/生命周期缺陷。
版本：七个交付号统一从 `0.3.33+<mc>` 升为 **`0.3.34+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.34+26.4` 与 `0.3.34+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【高：守卫不一致/崩溃】悬空或非普通数据库路径未纳入共享 `openRefusal`/客户端/服务端预检，且 `isFinishedConversion` 在无原版数据时误判为已完成

- **位置**：`CesiumMod.java`（`openRefusal` 入口、新增 `RefusalKind.INVALID_DATABASE` 与 `databasePathIsNonRegular`、`normalOpenRefusal`/`refusalComponent` 消息、`clientRefusalComponent` 自定义维度提示、`needsFreshDatabase`、`isFinishedConversion`）。
- **成因**：`FileHelper.existsStrict(dbFile)` 对悬空链接故意返回 `true`（`hasDanglingLinkEntry`），`openRefusal` 因而把悬空数据库当成已存在库；当没有原版 Anvil 数据时（正常已转换世界的状态）直接 `return null`（空 `.mca` 壳/目录/悬空 `players.db` 同样落入放行分支）。R79 的 `refuseDanglingDatabasePath` 只放在 `openDBLocked`/`openDBExclusive`，客户端 `clientRefusalComponent`、专用服务端预检 `normalOpenRefusal`、`worldNeedsConversion` 都看不到该拒绝：客户端预检放行后在集成服务器线程抛出 `IllegalStateException` 变成崩溃报告/客户端退出，而不是可恢复的拒绝界面；专用服务端也是预检通过后启动期才失败。此外 `isFinishedConversion` 在 `existsStrict(dbFile)` 为真且 `!hasVanillaAnvilData` 时直接 `return true`，悬空链接、目录、0 字节文件都会被报告为“转换已完成”，`Anvil -> Cesium` 因此跳过不可用数据库并报告成功。
- **修改**：
  - `openRefusal` 在方法入口检测 `databasePathIsDangling(dbFile) || databasePathIsNonRegular(dbFile)`，返回新 `RefusalKind.INVALID_DATABASE`；`databasePathIsNonRegular` 用 `readAttributes` 判断 `!isRegularFile()`（目录、特殊条目、指向目录的链接；缺失/不可读返回 false 交给后续逻辑）。
  - `normalOpenRefusal` 新增英文拒绝文案（path 是悬空符号链接/目录或其他非普通条目，不是可用数据库；恢复链接目标，或备份后移动/删除该条目）；`refusalComponent` 新增 `cesium.refusal.invalid_database` 中文可翻译组件；`clientRefusalComponent` 对自定义维度同样优先展示该具体提示（不再落入“未转换/数据包已移除”的泛化文案而建议删除整个目录）。
  - `needsFreshDatabase` 排除 `INVALID_DATABASE`，`worldNeedsConversion`/auto_convert 不再把不可用路径当成需要转换的库（避免自动转换反复失败；已尝试的转换仍由 R79 的 `markConversionStarted` 兜底拒绝）。
  - `isFinishedConversion` 在 `existsStrict(dbFile)` 之后、`!hasVanillaAnvilData` 快捷返回之前要求 `databaseFileIsRegularNonEmpty(dbFile)`；悬空链接、目录、0 字节文件返回 false，真实非空 LMDB 数据库（包括合法空库）仍返回 true。
- **验证**：`R80LogicProbe`：悬空 `chunks.db`（无原版数据）`normalOpenRefusal` 返回含 `not a usable database file` 的拒绝，反射调用的客户端 `refusalComponent` 返回含“不是可用”的组件，`isFinishedConversion == false`；悬空 `chunks.db` + 已分配 `region/r.0.0.mca` 分类为 `INVALID_DATABASE`、`.converted`/`.skipped` 保留、`worldNeedsConversion == false`；空 `.mca` 壳旁的悬空 `chunks.db` 仍被拒；目录 `chunks.db`（无原版数据）返回 `INVALID_DATABASE` 且 `isFinishedConversion == false`（0.3.33 对照这 8 项失败：5 项返回 `null`/`EMPTY_LEFTOVER`、`isFinishedConversion` 返回 true、`worldNeedsConversion` 为 true）。

### 1.2 【中：数据保护】转换目标打开时删除既有 `.skipped` 保护清单，失败/取消的重新导入丢失未重访记录的导出保护

- **位置**：`CesiumMod.java`（`openDBLocked` 的 `clearStaleConversionMetadata` 调用；`clearStaleConversionMetadata` 增加 `preserveSkippedManifest` 参数）。
- **成因**：R77 让 `openDBLocked` 在非只读模式下对缺失/0 字节数据库调用 `clearStaleConversionMetadata` 删除残留 `.converted` 与 `.skipped`，用于防止正常打开的新库继承被删除旧库的元数据。但 `DatabaseConvert` 的 `CONVERSION_TARGET` 路径也走 `openDBLocked`：当上一次转换已经写出 `.skipped` 清单（列出了不可读的 Anvil 记录）但目标数据库缺失或 0 字节（例如用户按提示删除空库重转、或上次在写入 DB 前失败），重新转换先调用 `markConversionStarted` 写入 `.converting`，随后打开目标时 `clearStaleConversionMetadata` 把既有 `.skipped` 清单删掉。若本次转换在重新访问所有记录前失败/取消，`persistSkippedManifest(completed=false)` 本应合并旧清单，但旧清单已不存在，只能写入部分新跳过项；之后 `Cesium -> Anvil` MIRROR 导出按残缺清单判断保护集，可能删除清单里原本保护、本次尚未重访的不可读 Anvil 记录（唯一副本）。
- **修改**：`openDBLocked` 改为 `clearStaleConversionMetadata(dbFile, mode == OpenMode.CONVERSION_TARGET)`；`clearStaleConversionMetadata(dbFile, preserveSkippedManifest)` 始终删除陈旧 `.converted` 标记，仅在 `preserveSkippedManifest == false`（`NORMAL` 正常打开新库）时删除 `.skipped` 清单。`CONVERSION_TARGET` 保留既有 `.skipped`：成功完成的转换由 `persistSkippedManifest(completed=true)` 用本次完整结果替换清单；失败/取消的转换由 `persistSkippedManifest(completed=false)` 合并旧清单，保护项不丢失。`CONVERSION_SOURCE` 仍不清理任何元数据。
- **验证**：`R80LogicProbe`：缺失 `chunks.db` + 陈旧 `.converted` + 有效 `.skipped` 调用 `openWorldDBForConversion` 建库后，`.skipped` 内容保持原样，`.converted` 被清理（0.3.33 对照 `.skipped` 被删除，1 项失败）；回归项：`NORMAL` 模式 `openWorldDB` 新建数据库仍清理陈旧 `.skipped`（R77 行为保持）。R77 新建库元数据清理探针回归通过。

### 1.3 【低中：数据保护/链接语义】玩家导出 `writeAtomically` 原子替换符号链接本身并固定 `.tmp` 名，目标文件未更新且可能被预置临时链接劫持

- **位置**：`maintenance/storage/impl/AnvilWorldStorage.java`（`writeAtomically`、新增 `resolveSymlinkTarget`、`PATTERN_TEMP`）。
- **成因**：`writeAtomically` 在 `target.resolveSibling(name + ".tmp")` 写临时文件，然后 `Files.move(temp, target, REPLACE_EXISTING, ATOMIC_MOVE)`。若玩家的 `players/data/<uuid>.dat`、`stats/<uuid>.json` 或 `advancements/<uuid>.json` 是指向另一磁盘/目录的符号链接（或 Windows 重解析点），POSIX `rename` 覆盖的是链接条目本身，而不是链接目标：导出后链接被普通本地文件替换，真实目标保持旧数据；同时固定 `<uuid>.dat.tmp` 临时名若已存在符号链接会被 `writer` 跟随写入（或替换），造成意外写入/旧临时文件残留。
- **修改**：新增 `resolveSymlinkTarget(Path)`（循环 `Files.isSymbolicLink`/`readSymbolicLink`，相对目标按链接所在目录解析，最多 8 层；悬空链接解析到目标路径以便重建目标并保留链接，读取链接失败或链过长抛 `IOException` 而不是破坏链接）；`writeAtomically` 先解析 `realTarget`，在 `realTarget.getParent()`（缺失则报错）创建目录，并用 `Files.createTempFile(parent, realTarget.getFileName() + ".", ".tmp")` 生成唯一临时文件，写入/force 后原子移动到 `realTarget`，最后 force 真实父目录；失败清理临时文件。`PATTERN_TEMP` 放宽为匹配旧 `<uuid>.(dat|json).tmp` 与新的 `<uuid>.(dat|json).<digits>.tmp`，`deleteStaleTempFiles` 仍能清理旧/新残留。
- **验证**：`R80LogicProbe`：当前 Windows 账户无创建文件符号链接权限（`FileSystemException`，与 R76/R77 环境限制相同），符号链接导出 4 项在探针中跳过，修复按代码路径复核（`resolveSymlinkTarget` 逻辑与 `CesiumConfig.resolveConfigTarget` 同类且链过长/不可读 fail-closed）；可执行的回归检查通过：`PATTERN_TEMP` 清理旧固定 `.tmp` 与新唯一 `.tmp` 文件，0.3.33 对照新唯一名不被清理（1 项失败）；R73/R76/R79 玩家存储与临时文件探针回归通过。

### 1.5 【低中：发布工具】`publish_github.py` 把完整 RELEASE-NOTES 作为 curl `-d` 命令行参数，Windows 报 WinError 206 导致发布中断

- **位置**：`tools/publish_github.py`（`curl`）。
- **成因**：`sync_releases` 把整个 `RELEASE-NOTES.md` 放入 Release JSON 的 `body`，`curl()` 用 `-d <json>` 作为进程参数传递；RELEASE-NOTES 随版本持续累积（26.4 已超过 32 KB），本轮发布 0.3.34+26.4 时触发 Windows `CreateProcess` `FileNotFoundError: [WinError 206] 文件名或扩展名太长`。前 5 个版本（0.3.34+26.1 至 +26.3）已上传，后 2 个中断；脚本按 digest/已有 Release 幂等，可直接重跑续传。
- **修改**：`curl()` 在 `body is not None` 时把 JSON 写入 `e2e/r60/tmp/request.json`，改用 `--data-binary @<file>` 传给 curl，命令行长度不再随 Release 正文增长；token 仍走 Authorization header，附件上传保持 `--data-binary @file`。
- **验证**：首轮失败日志 `e2e/r80/logs/publish-github-attempt1.log`；修复后重跑 `python tools/publish_github.py` 补齐 0.3.34+26.4 与 0.3.34+26.4.1 两个 Release / 8 个附件，输出 `PUBLISH_GITHUB_OK`（`e2e/r80/logs/publish-github.log`），随后 `verify_github.py` 126/504 全部附件 digest 一致。

### 1.6 复核后未改/已知项

- C 路审查确认无 Mixin 目标/描述符/注入顺序、C2ME 兼容、ServerLevelLifecycle/PlayerDatabaseHolder、IOWorker hooks、世界升级器、MixinMain 或客户端界面的新缺陷（C2ME 13 个描述符在 7 个构建均存在；R79 改动路径回归正常）；C2ME `rewrites.chunkio` 关而 `chunk-serializer` 开时 raw 路径绕过 Cesium 维持 R66 起 deferred（配置规避）。
- R79 玩家豁免非空校验、悬空链接 openDBLocked/openDBExclusive 拒绝、`markConversionStarted` 保留证明、`databaseFileMissingOrEmpty` 严格 `isRegularFile`，以及 R77 元数据顺序/空源导出按 kind/压实别名/R78 重试进度等复核无回归；B 路对 LMDB 红线、ZSTD 帧解析/内存上限、序列化器、配置读写/隔离均未发现新问题。
- `committedRecordsState` 对悬空链接的 `Files.size` `NoSuchFileException` 仍返回 `EMPTY`，但所有调用方（`openRefusal` 顶部 `INVALID_DATABASE`、`isFinishedConversion` 的 `databaseFileIsRegularNonEmpty`）现已在到达该状态前拒绝，无需额外改动。

## 2. 验证结果（0.3.34）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4（真实 26.4 官方服务端字节码 + 26.4.1 merged 补客户端类）**142 项 0 失败**、26.4.1 **142 项 0 失败**（`e2e/r80/logs/audit-*.log`，`R80_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r80/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r80/logs/probes-*.out`）。
- **逻辑探针**：R69LogicProbe **26/26**、R70LogicProbe **11/11**、R71LogicProbe **9/9**、R72LogicProbe **35/35**、R73LogicProbe **32/32**、R74LogicProbe **18/18**、R75LogicProbe **11/11**、R76LogicProbe **24/24**、R77LogicProbe **17/17**、R78LogicProbe **12/12**、R79LogicProbe **15/15**、R80LogicProbe **14/14** `R80_LOGIC_PROBES_ALL_OK`（`e2e/r80/logs/logic-probes.out`；同一 R80 探针在 0.3.33 上运行 **10 项失败**，见 `probe-R80LogicProbe-against-0333.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、R72RegionGuard **17/17**、R73RawHeader **3/3**（`e2e/r80/logs/knot-probes.out`，`R80_KNOT_PROBES_ALL_OK`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **15/15** `R80_RECREATE_ALL_OK`（`e2e/r80/logs/recreate-order.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r80/logs/server-*.log`，`R80_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r80/logs/c2me-raw.out`）。
- **源行尾**：`e2e/r80/check_eol_vs_r79.py` 对比 0.3.33 sources.jar：全部 Java 文件行尾风格保持不变（`R80_EOL_PRESERVED_OK`）。
- **交付**：`update_delivery_0334.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。
- **发布工具**：`tools/publish_github.py` 修复 JSON 请求体命令行长度（见 §1.5）：首轮在 `0.3.34+26.4` 处 WinError 206 中断（`publish-github-attempt1.log`），改 `--data-binary @e2e/r60/tmp/request.json` 后重跑补齐剩余 2 个 Release/8 附件 `PUBLISH_GITHUB_OK`（`publish-github.log`）；`e2e/r80/verify_github.py` 复核 **126 Releases / 504 assets**、0.3.34 七版 digest 一致。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.34+26.4.1` | `cesium-26.4` / `mc/26.4` | `06ef657`（0.3.34+26.4）→ `7ea99af`（0.3.34+26.4.1） |
| 26.4 | `0.3.34+26.4` | `cesium-26.4` / `mc/26.4` | `06ef657`（0.3.34+26.4） |
| 26.3 | `0.3.34+26.3` | `cesium-26.3` / `mc/26.3` | `32d9a33` |
| 26.2 | `0.3.34+26.2` | `cesium-26.2` / `mc/26.2` | `200bfc3` |
| 26.1.2 | `0.3.34+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `29dd421` |
| 26.1.1 | `0.3.34+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `88afb5f` |
| 26.1 | `0.3.34+26.1` | `cesium-26.1` / `mc/26.1` | `fc3f261` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.34+26.4.1` | 12,516,357 B / `bf41e00c9c13f58098ed56109a8d66e56e5892a4fdab89b5b18638be8b34afbd` | 293,820 B / `ae9346ac65103612464f6abebb50f4fb5a4a5ca8a978599d5355b9fb30e9202d` | `a3be54488ed8c6d08972c9df603d8c4c911cee67702026ffc7cbde84f435c568` | `a2f4388efd73b9c23863dd4e5fb43706d0b499b98b16d7f1cfb310a704c97992` |
| 26.4 | `0.3.34+26.4` | 12,516,356 B / `067004faf480ea9471732d63633586e600a03e10214c932307496935d5e62b09` | 293,820 B / `ae9346ac65103612464f6abebb50f4fb5a4a5ca8a978599d5355b9fb30e9202d` | `de010c719f5b2bacfe2f9d4a70e2580cce1541c205545f755f7c7506f03fd175` | `152d7ea74472cbdc3fe56d369c8777d561d53722a660c6ef200c519feb4f3278` |
| 26.3 | `0.3.34+26.3` | 12,516,318 B / `0f998a2d2f621a83d4507a5a5ea367cc822840c218019f9c788c92d01e982518` | 293,541 B / `464d76a16dfb75a16a0143edaeed5c1dda17330dff2a9d4e28f837b30149884b` | `5012bd10af30dd705f6faea785eac15e5a43cf44692e94c5da47e5f441f0464c` | `4bbba35926c16d0b143f17720cfb177b40a2108593a263f19d21569616dbafe2` |
| 26.2 | `0.3.34+26.2` | 12,516,275 B / `340be82bbc045f17ac704b256ddd44dd3cce5f5b27bb4452d6ecf65d9d3b0089` | 292,891 B / `6b19c61d48e97d6557ac803234f218540483fb5f511e6a87f9f5a87469284d3e` | `7d5f14cac12a2b01b56340988b3ed3df4d6f94ac27f5457cfb6bda35e5be5db5` | `841d1217609fa46aa5eca718e34d61dd4bce6bd1de91e011ea0c8069430ce2ac` |
| 26.1.2 | `0.3.34+26.1.2` | 12,516,343 B / `30d24cba248309026e20c5202135f65e10b774e1243b0b353c15a0c5087a658f` | 293,798 B / `3c85c3096a982a5a586441c5d65a17cc401701d2395a77231b9d810f00698a3b` | `63a96f8d2c1d5f2720548fe167457a2ede89ed90109a4aa2de9efd73eb634e10` | `ea5fc9f79e5e7d5957cd283d16d8d7d0c1fc31e1448d76884acd81dc578535e6` |
| 26.1.1 | `0.3.34+26.1.1` | 12,516,342 B / `59aad37618fb4916eba90066df7401aa5c27f2aa15c87c5f2f730ef2a4382c5c` | 293,798 B / `3c85c3096a982a5a586441c5d65a17cc401701d2395a77231b9d810f00698a3b` | `88a2852e783a831c3133b223820712480993432e8382fa3cbb2671507d8bd1d9` | `ac85689454b9c28953247181f67e11d1b112919981e9ce4c138ce7625049ec90` |
| 26.1 | `0.3.34+26.1` | 12,516,340 B / `c4753425363f673760b62c717dfa9f660ef7ca58dbc740a08a34e8f2270148bb` | 293,798 B / `3c85c3096a982a5a586441c5d65a17cc401701d2395a77231b9d810f00698a3b` | `65bb2ea1aa75b0ecc74eb2d3bb62c9285229ece3f5d114fd44cb9403b2fb8bf3` | `79990beea9aa75d9733759e489eeb008c7173b25c5a3be6cd12f61618f899e18` |

- 根文档：`USAGE.md` 55,881 B `85448e181aa328be38216faabb2f4a62439e5119ce44c33430aee445849e76b3`；`README.md` 41,595 B `e6e383cce78eb246a8d868d1763a3332d62557b4c0a9defdaeaa1fedd9e0b3dd`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `04d8e60afd9e23c5584d24338499d227361631584aeff2a2dbe678a7844d5bcf`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.34 七版（`e2e/r80/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.33` 的 119 个 Release / 476 个附件全部保留，合计 **126 个 Release / 504 个附件**。`e2e/r80/verify_github.py` 复核 126/504、0.3.34 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R80-AUDIT-FIX.md`（及 R67–R79）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r80/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.34+<mc>`（8 文件），原 `0.3.33` 归档为 `<mc>/0.3.33/`；每 MC 顶层 + `0.3.17/`–`0.3.33/` 十七个归档 = 18 套，合计 **126 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r80/verify_f_final.py` 逐字节核对根 USAGE + 126×8 共 **1009 项 0 不一致**（`0.3.23`–`0.3.33` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r80/check_f_sha256sum.py` 126/126 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r80/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r80/logs/f-backup-sync.log`）。
- **本轮同步情况**：本次 7 个 `0.3.33` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
