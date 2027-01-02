# R79：第十三轮缺陷复核与 0.3.33 修复报告

日期：2027-01-02
范围：在 R78 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/守卫/导出/界面；B：存储/编解码/配置；C：Mixin/C2ME/生命周期），重点回归复核 R78 改动并验证候选：修复玩家空库豁免未校验数据库文件、悬空数据库链接被 LMDB 当作新文件初始化并继承旧转换元数据、转换启动阶段在悬空目标失败前删掉 `.converted`/`.skipped` 证明，以及陈旧元数据清理误伤非普通数据库条目；全部模组修复在六个仓库同步应用。C 路审查未发现新的 Mixin/C2ME/生命周期缺陷。
版本：七个交付号统一从 `0.3.32+<mc>` 升为 **`0.3.33+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.33+26.4` 与 `0.3.33+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【低：守卫 fail-open】`openRefusal` 的玩家空库豁免未校验数据库文件是否真实非空，0 字节或悬空 `players.db` 可绕过 `EMPTY_LEFTOVER`

- **位置**：`CesiumMod.java`（`openRefusal` 的 `"players"` 豁免分支）。
- **成因**：R71 为“转换跳过不可读玩家后留下的空 players.db”添加了玩家豁免：只要 `"players".equals(dbName) && worldHasCesiumData(dbBasePath.getParent())` 就放行。R78 给 `.skipped` 清单豁免加上了 `databaseFileIsRegularNonEmpty(dbFile)` 校验，却没有覆盖紧随其后的玩家豁免分支。0 字节 `players.db`（或悬空链接）在 `databaseHasNoCommittedRecord` 中被视为 EMPTY（`Files.size` 返回 0 或 `NoSuchFileException`），`worldHasCesiumData` 为真（任意维度已有 chunks.db）时 `openRefusal` 返回 `null`；随后 `openDBLocked` 清理旧 `.converted`/`.skipped` 并由 LMDB 创建全新的空 `players.db`，原版 `players/data/*.dat` 被静默忽略，所有玩家数据丢失。转换真正留下的“空库”是合法初始化过的非空 LMDB 文件，而不是 0 字节文件/悬空链接。
- **修改**：玩家豁免改为 `databaseFileIsRegularNonEmpty(dbFile) && "players".equals(dbName) && worldHasCesiumData(dbBasePath.getParent())`；有效的空 LMDB players.db 仍正常豁免，0 字节/目录/悬空链接返回 `EMPTY_LEFTOVER` 拒绝并保留 `.converted`/`.skipped`。
- **验证**：`R79LogicProbe`：0 字节 `players.db` + 有效 `.converted`/`.skipped` + 原版 `players/data/*.dat` + 已转换维度（`worldHasCesiumData == true`）→ `normalOpenRefusal` 返回 `EMPTY_LEFTOVER` 且两个元数据文件保留；悬空 `players.db` junction 同样被拒（0.3.32 对照两者均返回 `null`，2 项失败）；回归项：真实空 LMDB `players.db` 仍返回 `null`。

### 1.2 【中：数据保护/fail-open】悬空数据库链接被 LMDB 当作新库初始化，并继承链接旁保留的旧 `.converted`/`.skipped`

- **位置**：`CesiumMod.java`（新增 `databasePathIsDangling`/`refuseDanglingDatabasePath`；`openDBLocked` 与 `openDBExclusive` 调用）。
- **成因**：R78 为避免删除暂时不可达目标旁的转换元数据，让 `databaseFileMissingOrEmpty` 对悬空链接返回 `false`，跳过 `clearStaleConversionMetadata`。但随后 `LMDBInstance` 的 `freshFile` 判断仅用 `Files.readAttributes(...).size()`：悬空链接抛 `NoSuchFileException` 被当成 `freshFile = true`；在 POSIX 上 symlink 目标父目录存在时 LMDB `mdb_env_open` 会沿链接创建全新的空数据库文件，`.converted`/`.skipped` 仍留在链接旁，新库（已非空）随即被 `hasCompletedConversionMarker`/`hasCompletedSkippedManifest` 当成已完成转换的数据库而继承旧语义，空库会掩盖真实数据；`openDBExclusive`/转换目标路径同样没有在打开前拦截悬空链接。
- **修改**：新增 `databasePathIsDangling(dbFile)`（`readAttributes` 抛 `NoSuchFileException` 时用 `FileHelper.hasDanglingLinkEntry` 判断，探测失败保守返回 `true`）与 `refuseDanglingDatabasePath(dbFile, action)`；在 `openDBLocked` 调用 `normalOpenRefusal` 之后、R77 元数据清理与 `new LMDBInstance` 之前，以及 `openDBExclusive` 的 `normalOpenRefusal` 之后、`ensureDirectory`/`new LMDBInstance` 之前调用，对悬空数据库链接抛出带路径的 `IllegalStateException`（"is a dangling symbolic link or lies behind one; refusing to ..."），不创建链接目标、不删除元数据。真实缺失的普通路径仍按 fresh 库处理；链接目标恢复后再次打开正常。
- **验证**：`R79LogicProbe`：悬空 `chunks.db` junction + 有效 `.converted`/`.skipped`：`openWorldDBForConversion`（`CONVERSION_TARGET`）与 `openWorldDBExclusive`（无原版数据维度）均抛出包含 `dangling symbolic link` 的 `IllegalStateException`，链接目标未被创建，元数据保留（0.3.32 对照两条路径均落到 `LmdbNativeException ... EIO`，2 项失败；在 POSIX 上旧代码还会创建目标空库）。

### 1.3 【中：证明丢失/数据复活】`markConversionStarted` 在悬空目标最终打不开之前删除 `.converted`，恢复后整库重转复活已删记录

- **位置**：`CesiumMod.java`（`markConversionStarted` 开头新增 `refuseDanglingDatabasePath` 检查）。
- **成因**：R79 §1.2 场景下，`isFinishedConversion` 对悬空数据库链接因 `hasCompletedConversionMarker` 要求数据库为真实非空普通文件而返回 `false`；自动转换/`Anvil -> Cesium` 因而认为该单元未完成并调用 `markConversionStarted`。旧实现先写 `.converting` 再删除旧 `.converted`，随后打开转换目标时才因悬空链接失败（`EIO`）；`removeOrphanMarkerIfUnwritten` 只清理本次新建的 `.converting`，`.converted` 已经被删。等链接目标（例如移动硬盘）恢复后，世界失去了“转换已完成、空库是游戏内删光记录的结果”的证明，`isFinishedConversion` 为 `false`，`openRefusal` 返回 `EMPTY_LEFTOVER`，再次续转会走整库 `FILL_MISSING`，把游戏内已经删除的记录从旧 Anvil 快照全部复活（与 R72/R76 的 `.converted` 目标相反）。
- **修改**：`markConversionStarted` 第一行调用 `refuseDanglingDatabasePath(dbFile, "start a conversion that could not open its target")`，在读取/写入任何 marker 之前拒绝悬空数据库链接；`.converted`、`.skipped` 完整保留，也不产生新的 `.converting`。正常缺失目标（有待新建的数据库）仍走 R77 的“先持久化 `.converting` 再删旧 `.converted`”流程。
- **验证**：`R79LogicProbe`：悬空 `chunks.db` + `.converted`/`.skipped` 调用 `markConversionStarted` 抛出包含 `dangling symbolic link` 的 `IllegalStateException`，两个元数据文件均存在且无 `.converting`（0.3.32 对照成功调用并删除 `.converted`、留下 `.converting`，3 项失败）；回归项：普通缺失 `chunks.db` 的 `markConversionStarted` 仍写入 `.converting` 并清除旧 `.converted`。

### 1.4 【低：数据保护】`databaseFileMissingOrEmpty` 把目录等非普通条目当作“空文件”，打开失败前先删掉其 `.converted`/`.skipped`

- **位置**：`CesiumMod.java`（`databaseFileMissingOrEmpty` 改用 `Files.readAttributes` 并检查 `isRegularFile()`）。
- **成因**：R77/R78 的 `databaseFileMissingOrEmpty` 用 `Files.size(dbFile) == 0L` 判断新库。目录在部分平台（含 Windows NTFS 常见实现）`Files.size` 返回 0：`openDBLocked` 会先调用 `clearStaleConversionMetadata(dbFile)` 删除目录旁的 `.converted`/`.skipped`，然后 `new LMDBInstance` 打开目录才失败（`EIO`），元数据在失败前被无谓删除；其他特殊文件也可能有同样问题。
- **修改**：`databaseFileMissingOrEmpty` 改为 `Files.readAttributes(dbFile, BasicFileAttributes.class)`：仅当 `attributes.isRegularFile() && attributes.size() == 0L` 才返回 `true`（真正会被初始化的 0 字节文件）；`NoSuchFileException` 分支维持 R78 的悬空链接判断；目录、junction 指向目录、特殊文件等返回 `false`，不再触发清理，让随后的打开失败保留元数据。
- **验证**：`R79LogicProbe`：以同名目录 `chunks.db` + 有效 `.converted`/`.skipped` 调用 `openWorldDBForConversion`：打开失败（与旧版一致），但新实现保留两个元数据文件（0.3.32 对照元数据均被删除，1 项失败）。

### 1.5 复核后未改/已知项

- C 路审查确认无 Mixin 目标/描述符/注入顺序、C2ME 兼容、ServerLevelLifecycle/PlayerDatabaseHolder、IOWorker hooks、世界升级器、MixinMain 或客户端界面的新缺陷；R78 改动路径回归正常；C2ME `rewrites.chunkio` 关而 `chunk-serializer` 开时 raw 路径绕过 Cesium 维持 R66 起 deferred（配置规避）。
- R78 进度计数条件、R77 按 kind 导出保护/压实别名选择/`traverseFiles` 异常包装、玩家 Java/NBT/JSON 重定向与 C2ME 13 个描述符等逐项复核无回归；未发现其他需要修改的真实缺陷。

## 2. 验证结果（0.3.33）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4（真实 26.4 官方服务端字节码 + 26.4.1 merged 补客户端类）**142 项 0 失败**、26.4.1 **142 项 0 失败**（`e2e/r79/logs/audit-*.log`，`R79_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r79/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r79/logs/probes-*.out`）。
- **逻辑探针**：R69LogicProbe **26/26**、R70LogicProbe **11/11**、R71LogicProbe **9/9**、R72LogicProbe **35/35**、R73LogicProbe **32/32**、R74LogicProbe **18/18**、R75LogicProbe **11/11**、R76LogicProbe **24/24**、R77LogicProbe **17/17**、R78LogicProbe **12/12**、R79LogicProbe **15/15** `R79_LOGIC_PROBES_ALL_OK`（`e2e/r79/logs/logic-probes.out`；同一 R79 探针在 0.3.32 上运行 **8 项失败**，见 `probe-R79LogicProbe-against-0332.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、R72RegionGuard **17/17**、R73RawHeader **3/3**（`e2e/r79/logs/knot-probes.out`，`R79_KNOT_PROBES_ALL_OK`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **15/15** `R79_RECREATE_ALL_OK`（`e2e/r79/logs/recreate-order.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r79/logs/server-*.log`，`R79_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r79/logs/c2me-raw.out`）。
- **源行尾**：`e2e/r79/check_eol_vs_r78.py` 对比 0.3.32 sources.jar：全部 Java 文件行尾风格保持不变（`R79_EOL_PRESERVED_OK`）。
- **交付**：`update_delivery_0333.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.33+26.4.1` | `cesium-26.4` / `mc/26.4` | `09a7ff6`（0.3.33+26.4）→ `2549c0f`（0.3.33+26.4.1） |
| 26.4 | `0.3.33+26.4` | `cesium-26.4` / `mc/26.4` | `09a7ff6`（0.3.33+26.4） |
| 26.3 | `0.3.33+26.3` | `cesium-26.3` / `mc/26.3` | `66912d6` |
| 26.2 | `0.3.33+26.2` | `cesium-26.2` / `mc/26.2` | `b8eee03` |
| 26.1.2 | `0.3.33+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `d98d151` |
| 26.1.1 | `0.3.33+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `2905863` |
| 26.1 | `0.3.33+26.1` | `cesium-26.1` / `mc/26.1` | `c1e7fc8` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.33+26.4.1` | 12,515,305 B / `6505181f0da21fb31f8b7d683095a54c25d775b989bf46fba163b26e52b3a68d` | 292,231 B / `a5898afcf4776a4ba7c6551c0a2a9c1e1841647266471ef31cf677d2364af076` | `827aa3622c149fef7ce8f18424d807b7f12fd54666457010fce40eb19429804e` | `a2f4388efd73b9c23863dd4e5fb43706d0b499b98b16d7f1cfb310a704c97992` |
| 26.4 | `0.3.33+26.4` | 12,515,304 B / `121a1a86917005a2bb7685a505d1048d78463f1ef6ef5168525e6132212b0ff3` | 292,231 B / `a5898afcf4776a4ba7c6551c0a2a9c1e1841647266471ef31cf677d2364af076` | `4aa2aaead92973f53700e64f8ca0165b2a710388ebfcded1267856dafa328ec5` | `152d7ea74472cbdc3fe56d369c8777d561d53722a660c6ef200c519feb4f3278` |
| 26.3 | `0.3.33+26.3` | 12,515,266 B / `6ba7828a4b7fca4093f599feeda61cd92ead7ea66edc9215b28f27633e9b7dfe` | 291,952 B / `e5b625d00988437c07d6578f1b8bd4036050781868f1301f6466c72d29f83ece` | `afe445ac7f7ada9b31d7da815123db9ad9ae5acae9a4fb18bc01d9b7c40fcc94` | `4bbba35926c16d0b143f17720cfb177b40a2108593a263f19d21569616dbafe2` |
| 26.2 | `0.3.33+26.2` | 12,515,223 B / `88bc57d0b73d749525f13d09c7cde91c42fa5c8b0addefc3759593d55eb85de3` | 291,302 B / `15103388c2033c35e88f92938d32ddd10d228b3f971f4e6f7d6693d0475f2038` | `951aa7694454b2be781553638ca144b60b0311442072e4176dd1136bcdf7eadd` | `841d1217609fa46aa5eca718e34d61dd4bce6bd1de91e011ea0c8069430ce2ac` |
| 26.1.2 | `0.3.33+26.1.2` | 12,515,291 B / `f4cc6e2e332f4863f8b3f8e5bb6cd3dbb986be498c3f3796ed4322a7314dd37a` | 292,195 B / `1593779de40852fa1fae8e457f1c707e97cb4613cf86888481438a1045653be1` | `7e11b1f8e14fb45ed42acf19159edd79a743f837c09af1f024d736bca9c9d705` | `ea5fc9f79e5e7d5957cd283d16d8d7d0c1fc31e1448d76884acd81dc578535e6` |
| 26.1.1 | `0.3.33+26.1.1` | 12,515,289 B / `4471bf16a16a5164f96c0c72cc2009c410e82f346b50ff9a659782cc7f223f70` | 292,195 B / `1593779de40852fa1fae8e457f1c707e97cb4613cf86888481438a1045653be1` | `c1bbec76f0447030e74fdf54d1e313e8c5852062f48453904220b23ce0a3a2f1` | `ac85689454b9c28953247181f67e11d1b112919981e9ce4c138ce7625049ec90` |
| 26.1 | `0.3.33+26.1` | 12,515,287 B / `64840a4fed777c152bcb689116c48edcab6f2b157ae19c466884f97c5eb3814c` | 292,195 B / `1593779de40852fa1fae8e457f1c707e97cb4613cf86888481438a1045653be1` | `0be606bb8f4b9d2f89771ef9a50366135ba3f3ef50289955a09ae23b35b35e59` | `79990beea9aa75d9733759e489eeb008c7173b25c5a3be6cd12f61618f899e18` |

- 根文档：`USAGE.md` 54,175 B `99b6ca162bc6e1b949bd24774370a6cae09d749d772773de357a684fb8cd4cef`；`README.md` 39,889 B `16b2ad7c3f47f7d4328f7b57de22c8c0454eb842c08fb7bf52e921d1837fec5e`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `50f65280521641970be40c407027dc1a92295db13cfe60fb3a4e2484d9832f50`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.33 七版（`e2e/r79/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.32` 的 112 个 Release / 448 个附件全部保留，合计 **119 个 Release / 476 个附件**。`e2e/r79/verify_github.py` 复核 119/476、0.3.33 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R79-AUDIT-FIX.md`（及 R67–R78）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r79/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.33+<mc>`（8 文件），原 `0.3.32` 归档为 `<mc>/0.3.32/`；每 MC 顶层 + `0.3.17/`–`0.3.32/` 十六个归档 = 17 套，合计 **119 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r79/verify_f_final.py` 逐字节核对根 USAGE + 119×8 共 **953 项 0 不一致**（`0.3.23`–`0.3.32` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r79/check_f_sha256sum.py` 119/119 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r79/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r79/logs/f-backup-sync.log`）。
- **本轮同步情况**：本次 7 个 `0.3.32` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
