# R78：第十二轮缺陷复核与 0.3.32 修复报告

日期：2027-01-02
范围：在 R77 之后对六条源码线（`26.1/26.1.1/26.1.2/26.2/26.3/26.4`，公共源码一致）做三路只读审查（A：转换/守卫/导出/界面；B：存储/编解码/配置；C：Mixin/C2ME/生命周期），重点回归复核 R77 改动并复核候选缺陷，修复覆盖 `.skipped` 清单豁免要求非空数据库、悬空数据库链接不再触发陈旧转换元数据清理、已完成转换重试的进度保留，以及交付同步工具对全新空目标与顶层版本瞬时不可读的处理；全部模组修复在六个仓库同步应用，同步工具在 `tools/sync_f_backup.py` 应用。C 路审查未发现新的 Mixin/C2ME/生命周期缺陷。
版本：七个交付号统一从 `0.3.31+<mc>` 升为 **`0.3.32+<mc>`**（`tools/bump_version.py`；`cesium-26.4` 同时产出 `0.3.32+26.4` 与 `0.3.32+26.4.1`）。
规则：继续遵守用户规则——**所有 `PUBLISHING.md` 未修改、未删除**（根 `PUBLISHING.md` SHA-256 仍为 `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`）。

## 1. 本轮发现并修复的缺陷

### 1.1 【低：守卫 fail-open】有效 `.skipped` 清单在数据库为 0 字节或悬空链接时仍豁免 `EMPTY_LEFTOVER`，打开后生成空库掩盖 Anvil 数据

- **位置**：`CesiumMod.java`（`openRefusal` 的清单豁免分支、`hasCompletedConversionMarker` 数据库校验；新增 `databaseFileIsRegularNonEmpty`）。
- **成因**：R76 起 `openRefusal` 对“空数据库 + 有效 `.skipped` 清单 + 仍有原版 Anvil 数据”直接返回 `null`（证明转换已完成但全部源记录不可读）。该豁免只检查了清单本身，没有检查数据库文件是否真实存在且非空：若 `chunks.db`/`players.db` 是 0 字节文件，或是指向缺失目标的悬空链接，`committedRecordsState` 都按 `EMPTY`/无记录处理，而 `hasVanillaAnvilData` 为真；打开时 `LMDBInstance` 会把 0 字节文件初始化为全新的空数据库，或悬空链接打开失败/异常路径，世界被空库遮蔽而转换不会恢复。`hasCompletedConversionMarker` 对数据库只做 `Files.size(dbFile) > 0`（悬空链接/目录边界依赖异常），与 R77 完成标记“普通非空文件”的严格化不一致。
- **修改**：新增 `databaseFileIsRegularNonEmpty(Path)`：`Files.readAttributes(dbFile, BasicFileAttributes.class)` 要求 `isRegularFile() && size() > 0`（`NoSuchFileException`/`IOException` 返回 false，后者告警并保守拒绝）。`openRefusal` 的清单豁免改为 `databaseFileIsRegularNonEmpty(dbFile) && hasCompletedSkippedManifest(dbFile)`；`hasCompletedConversionMarker` 的数据库部分同样改用该 helper，统一拒绝 0 字节文件、目录和悬空链接。
- **验证**：`R78LogicProbe`：0 字节 `chunks.db` + 有效 `.skipped` + 已分配 `region/r.0.0.mca` → `normalOpenRefusal` 返回 `EMPTY_LEFTOVER` 拒绝、清单保留、`isFinishedConversion == false`（0.3.31 对照返回 `null`，失败）；悬空 `chunks.db` junction + 有效 `.skipped` + Anvil 数据同样被拒（0.3.31 对照 `null`，失败）；回归项：真实非空数据库（9 MB LMDB）+ 有效 `.skipped` 仍被接受（`null`）。R76/R77 相关空库/清单探针回归通过。

### 1.2 【低：数据保护】悬空数据库链接被当作“数据库缺失”，`openDBLocked` 删除有效的 `.converted`/`.skipped` 元数据

- **位置**：`CesiumMod.java`（`databaseFileMissingOrEmpty` 的 `NoSuchFileException` 分支）。
- **成因**：R77 在 `openDBLocked` 中对“缺失或 0 字节”的目标库调用 `clearStaleConversionMetadata` 清理残留 `.converted`/`.skipped`。`databaseFileMissingOrEmpty` 只执行 `Files.size(dbFile)`：悬空符号链接/junction 抛 `NoSuchFileException` 就被当作“缺失”返回 true，于是删除同目录下属于真实（暂时不可达）数据库的有效 `.converted`/`.skipped`，之后打开才失败/或重建空库，丢失元数据保护。`FileHelper.existsStrict`/`hasDanglingLinkEntry` 已能识别悬空链接。
- **修改**：`databaseFileMissingOrEmpty` 在 `NoSuchFileException` 分支调用 `FileHelper.hasDanglingLinkEntry(dbFile)`：悬空链接（或位于悬空链接之后）视为“存在但不可解析”，返回 `false`，不再触发陈旧元数据清理；`hasDanglingLinkEntry` 自身抛 `UncheckedIOException` 时保守返回 `false`。真正缺失的普通路径仍返回 true。
- **验证**：`R78LogicProbe` 用 `openWorldDBForConversion`（`CONVERSION_TARGET`，跳过 `openRefusal` 直达 `openDBLocked`）打开悬空 `chunks.db` junction：数据库打开失败（LMDB `EIO`）而非静默新建，且 `.converted`、`.skipped` 均保留；0.3.31 对照两项元数据都被删除（`sentinel=false manifest=false`，失败）；`normalOpenRefusal` 对悬空库同样保留两文件。R77 新库清理元数据的 0 字节用例探针回归通过。

### 1.3 【低：进度显示】已完成转换的重试中，过滤后 0 个元素的尾部单元把全局进度清零为 `0 / 0`

- **位置**：`maintenance/tasks/DatabaseConvert.java`（`copyAllElements` 计数器初始化）。
- **成因**：`copyAllElements` 无条件执行 `currentElement.set(0); totalElements.set(elementCount)`。已完成转换的重试（`finishedBefore`）只在 `skippedRecordsToRetry` 非空时进入复制阶段；若该单元的清单键在源存储 `getAllKeys()` 中一个也不存在（例如清单条目对应的 Anvil 源记录已不存在，或空 Anvil 源上带清单键的维度），`elementCount == 0`。此时前一单元（玩家/维度）已累计的 `current/total` 被覆盖为 `0/0`，完成界面/CLI 报告整轮 0/0。R76 只修复了 `retriedRecords == null` 的提前返回分支，未覆盖非空清单但过滤结果为 0 的路径。
- **修改**：仅当 `elementCount > 0 || this.totalElements.get() == 0` 时重置 `currentElement`/`totalElements`（先 current 后 total 的既有顺序不变）：未触碰任务仍从 0/0 开始，已有进度的任务遇到 0 元素过滤单元时保留此前计数。
- **验证**：`R78LogicProbe`：world 含两个维度，alpha 源有 1 条 entity 记录（首次转换成功复制），beta 为已完成转换（非空 Cesium 库、无 Anvil 数据）且 `chunks.db.skipped` 仅列出 `chunk\t99,99`（过滤后 `elementCount == 0`）→ 任务成功且 `currentElement()==1 && totalElements()==1`（0.3.31 对照 `current=0 total=0`，失败）。R72/R75/R76/R77 转换/进度/标记探针回归通过。

### 1.4 【中：交付工具/新建目标不可用】R77 空列表保守防护把全新空目标当成“父目录持续空”，无法向新建/空目录同步；且仍存在重复 mkdir 风险

- **位置**：`tools/sync_f_backup.py`（`child_exists`、`ensure_dir`、`main`；补丁脚本 `e2e/r78/patch_sync_f_safety.py`）。
- **成因**：R77 的 `child_exists` 将任何空的父目录列表都视为 123云盘瞬态响应并永久重试（空列表重置计数）。`main` 对新建目标 `ensure_dir(TARGET)` 后，TARGET 初始确实为空，随后每个 `sync_version` 的 `child_exists(TARGET/<mc>)` 都会连续得到空的真实列表并 30 次后 `SystemExit`，首次向全新 F:/mod/cesium-fork（或用户新建的空目录）同步必然失败。同时 `ensure_dir` 若在父目录为本次新建且为空时被再次调用，旧逻辑仍可能走到 `mkdir(exist_ok=False)` 对已存在目录发 mkdir（123云盘会重建并清空）。
- **修改**：新增模块级 `CREATED_DIRS`（`dir_key` 规范化路径）记录本进程 `ensure_dir` 成功创建的目录：`child_exists` 对本进程创建的目录直接返回 True；若父目录在 `CREATED_DIRS` 中，连续 3 次空列表即判定子项不存在（新父目录按构造为空）；`ensure_dir` 开头对 `CREATED_DIRS` 中的目标直接返回 False（绝不再发 mkdir），父目录为 `CREATED_DIRS` 时确认循环允许空列表确认并 `sleep 0.35`；新增 `--allow-create-in-empty-parent` 显式允许**已存在但空**的父目录走同样逻辑（默认仍 fail-closed，保持 R77 对已有挂载目录的保护）。
- **验证**：`e2e/r78/test_sync_tool_r78.py`（本地临时目录，不触碰 F: 盘）**16/16** 通过：全新目标 `ensure_dir` → 7 个 MC 子目录可创建、再次 `ensure_dir` 不 mkdir 且目录完整；默认模式对已存在空父目录中止；`--allow-create-in-empty-parent` 允许创建；非空父目录的存在/缺失判定保持正确。

### 1.5 【中：交付工具/数据丢失】`snapshot_and_archive` 把顶层版本瞬时不可读（`None`）当成“顶层已升级”，跳过不完整归档的重建

- **位置**：`tools/sync_f_backup.py`（`snapshot_and_archive`）。
- **成因**：`if current_version(top) != old_ver: print("... top is already ..."); return` 使用无重试结果的单次比较：`current_version` 在顶层目录列表瞬时失败/多 jar 时返回 `None`，`None != old_ver` 为真，于是脚本误认为顶层已被新版本更新、保留不完整/损坏的旧版归档并直接返回；随后 `sync_version` 写入新版本覆盖顶层，旧版本归档未重建，历史版本丢失。
- **修改**：先取 `top_now = current_version(top)`；若为 `None` 则 `raise SystemExit` 中止本次同步（无法确认当前 F 顶层版本时拒绝继续）；仅当 `top_now` 明确等于其他版本时才保留现有归档并返回。
- **验证**：`e2e/r78/test_sync_tool_r78.py` 用例 6：不完整归档 + `current_version(top)` 返回 `None` → `snapshot_and_archive` 抛出 `SystemExit`（不继续）；`top_now == 0.3.32+26.1`（明确已升级）→ 输出 `keeping existing historical copy` 并返回。R77 的 `child_exists` 空列表防护探针（`child_exists` 默认模式对已存在空父目录中止）回归通过。

### 1.6 复核后未改/已知项

- C2ME `rewrites.chunkio` 手动关闭而 `chunk-serializer` 开启时 raw 路径绕过 Cesium：维持 R66 起的 deferred（配置规避：同时启用 `rewrites.chunkio` 或关闭 chunk serializer）。
- `DatabaseConvert.copyAllElements` 进度计数在取消/失败路径的既有语义、`isUnfinishedConversion` 未使用死代码、`AnvilWorldStorage` 直接探针 region 路径等按 A/B/C 复核清单复核，无新增真实缺陷或已由 R76/R77 防护覆盖，不改动。
- R78 三路审查确认无 Mixin 目标/描述符/注入顺序、C2ME 兼容或生命周期方面的新缺陷；C 路不产生改动。

## 2. 验证结果（0.3.32）

- **静态 Mixin 审计**：26.1/26.1.1/26.1.2/26.2/26.3 各 **141 项 0 失败**；26.4（真实 26.4 官方服务端字节码 + 26.4.1 merged 补客户端类）**142 项 0 失败**、26.4.1 **142 项 0 失败**（`e2e/r78/logs/audit-*.log`，`R78_AUDITS_ALL_OK`）。
- **C2ME 描述符矩阵**：7 个构建全部 `methods=13 missing=[]`、`C2ME_MATRIX_AUDIT_OK`（`e2e/r78/logs/audit-c2me-matrix.log`）。
- **七版无头回归探针**：26.1/26.1.1/26.1.2/26.2/26.3/26.4/26.4.1 各 7 个、共 198 断言 0 失败（`e2e/r78/logs/probes-*.out`）。
- **逻辑探针**：R69LogicProbe **26/26**、R70LogicProbe **11/11**、R71LogicProbe **9/9**、R72LogicProbe **35/35**、R73LogicProbe **32/32**、R74LogicProbe **18/18**、R75LogicProbe **11/11**、R76LogicProbe **24/24**、R77LogicProbe **17/17**、R78LogicProbe **12/12** `R78_LOGIC_PROBES_ALL_OK`（`e2e/r78/logs/logic-probes.out`；同一 R78 探针在 0.3.31 上运行 **4 项失败**，见 `probe-R78LogicProbe-against-0331.log`）。
- **Knot+Mixin 探针**：`R69UpgradeLifecycleProbe` **14/14**、`R67AnvilUpgradeProbe` **6/6**、R72RegionGuard **17/17**、R73RawHeader **3/3**（`e2e/r78/logs/knot-probes.out`，`R78_KNOT_PROBES_ALL_OK`）。
- **recreate 顺序专项**：`run_recreate_order_test.py` **15/15** `R78_RECREATE_ALL_OK`（`e2e/r78/logs/recreate-order.out`）。
- **官方服务端 9 场景**：26.1 无 C2ME **32/32**、26.1 同装 C2ME **32/32**、26.4.1 **32/32**、26.2 **32/32**（`e2e/r78/logs/server-*.log`，`R78_SERVER_SUITES_ALL_OK`）。
- **C2ME raw 路径**：`C2ME_RAW_OK`（`e2e/r78/logs/c2me-raw.out`）。
- **源行尾**：`e2e/r78/check_eol_vs_r77.py` 对比 0.3.31 sources.jar：全部 Java 文件行尾风格保持不变（`R78_EOL_PRESERVED_OK`）。
- **F 同步工具本地测试**：`e2e/r78/test_sync_tool_r78.py` **16/16** `SYNC_TOOL_R78_TEST_ALL_OK`。
- **交付**：`update_delivery_0332.py` + `finalize_all.py` `FINALIZE_ALL_OK`；7 个目录 `sha256sum -c` / zip 内部校验全部通过；PUBLISHING 冻结未动。

## 3. 源码提交与版本

| 版本 | 模组版本 | 源码仓 / 分支 | 提交 |
|---|---|---|---|
| 26.4.1 | `0.3.32+26.4.1` | `cesium-26.4` / `mc/26.4` | `6aaaaf1`（0.3.32+26.4）→ `9dfa322`（0.3.32+26.4.1） |
| 26.4 | `0.3.32+26.4` | `cesium-26.4` / `mc/26.4` | `6aaaaf1`（0.3.32+26.4） |
| 26.3 | `0.3.32+26.3` | `cesium-26.3` / `mc/26.3` | `a659254` |
| 26.2 | `0.3.32+26.2` | `cesium-26.2` / `mc/26.2` | `79ad5c3` |
| 26.1.2 | `0.3.32+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `ddc998c` |
| 26.1.1 | `0.3.32+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `bf0ebd8` |
| 26.1 | `0.3.32+26.1` | `cesium-26.1` / `mc/26.1` | `87f61d0` |

## 4. 产物与最终哈希（finalize_all 后，PUBLISHING.md 未改动）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.32+26.4.1` | 12,514,913 B / `2238721a875184c92be64922a0ae975b21e1d0a0d5a8e9580f24103cc610c0d2` | 291,233 B / `5e204d50e72b3839da84a227dd7d8c8a3d411666983e3ebab51e8217a44f49c7` | `9b11bec4f1c903e7b93fca2990b4881c24c93d269ec238b244986b6c8097c73e` | `a2f4388efd73b9c23863dd4e5fb43706d0b499b98b16d7f1cfb310a704c97992` |
| 26.4 | `0.3.32+26.4` | 12,514,912 B / `fc9fd4e9ff1eb3b532734ceb942edcccb0cdf31d3f2513098280e9bcecf79b7e` | 291,233 B / `5e204d50e72b3839da84a227dd7d8c8a3d411666983e3ebab51e8217a44f49c7` | `24a2d6e6849482d9f3481ac7078f79aae9934e1f708d07006ab55cde5e55da71` | `152d7ea74472cbdc3fe56d369c8777d561d53722a660c6ef200c519feb4f3278` |
| 26.3 | `0.3.32+26.3` | 12,514,874 B / `0603c2d4ab9f1ad6771c98f4024fd132c02af3e78303380b1398c3ddf619c108` | 290,954 B / `3752de3b9592b2544cb1042ece0dfd29d7d0d742d54ac22d0e2a22439029a5ed` | `aa1580180d2030f3e7fcf91e9ee92ccac34b2eb134d15491e8a1a36abd038b24` | `4bbba35926c16d0b143f17720cfb177b40a2108593a263f19d21569616dbafe2` |
| 26.2 | `0.3.32+26.2` | 12,514,831 B / `e76520117c40ff68a8480735e536cd81c0b71d78455deb678c3762701bcebb39` | 290,304 B / `6c2eac28d548f7125cc8a14c2775db0081987ab1452524beeebf974f3b0831a1` | `073be03e7b92a9234937b4a6e307f501b3357d710e3c298b8526925b36b20925` | `841d1217609fa46aa5eca718e34d61dd4bce6bd1de91e011ea0c8069430ce2ac` |
| 26.1.2 | `0.3.32+26.1.2` | 12,514,899 B / `07231c2ae4441b9acdfbb17202a4ae1fba8329ad368d42740eb82baa47b9e514` | 291,182 B / `06116eacaa2ceaddac193adca41a7cee901eaddb9123f153eb08920285907201` | `4114778d929cfb79593141f30967e5efa27e48c80512a0412bba22c2e30d89eb` | `ea5fc9f79e5e7d5957cd283d16d8d7d0c1fc31e1448d76884acd81dc578535e6` |
| 26.1.1 | `0.3.32+26.1.1` | 12,514,897 B / `2c82f591e77a7ea1bcc191d3b28eb20f608b5b4d2ce8d0837f9e5edff92ab8a6` | 291,182 B / `06116eacaa2ceaddac193adca41a7cee901eaddb9123f153eb08920285907201` | `c40f079e6ccafa3ec0548762ef6f7c38a2e21fc1b4637a1f86bbd484ff323b56` | `ac85689454b9c28953247181f67e11d1b112919981e9ce4c138ce7625049ec90` |
| 26.1 | `0.3.32+26.1` | 12,514,895 B / `64002e3bfd5abafb043aa9511c965e44fc0f852152384a4248ed2db5dae92a40` | 291,182 B / `06116eacaa2ceaddac193adca41a7cee901eaddb9123f153eb08920285907201` | `1e1d9ebbb3a0bd9df143ce2bb470559932f72e5db1dde455782634ff1f86e409` | `79990beea9aa75d9733759e489eeb008c7173b25c5a3be6cd12f61618f899e18` |

- 根文档：`USAGE.md` 52,763 B `5ab70282b53796b823743b21e656c7a9519a6addc0aa52c3f03416b167f4b717`；`README.md` 38,477 B `d4d07ef5bd3d2e617a369089277f7075003e6a7a5318f7657a50cd56424b8df9`；**冻结保留** `PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；`MOD-DESCRIPTION.md` 132 行 `4f86389c9af0804e37ab89d2827a69cb465dd2e34842cc61af2e6f7d7dbbacd3`。
- 全部 `PUBLISHING.md` 内容未改；`SHA256SUMS.txt` 按实际文件重算（含 PUBLISHING 文件本身；26.2 含 history/ 全部历史文件）。

## 5. GitHub 与 F 盘备份

- **GitHub 发布**：`tools/publish_github.py` 发布 0.3.32 七版（`e2e/r78/logs/publish-github.log` `PUBLISH_GITHUB_OK`），每版 4 附件（jar、sources.jar、release.zip、SHA256SUMS.txt），新增 7 个 Release / 28 个附件；历史 `0.3.17`–`0.3.31` 的 105 个 Release / 420 个附件全部保留，合计 **112 个 Release / 448 个附件**。`e2e/r78/verify_github.py` 复核 112/448、0.3.32 七版全部附件 digest 与桌面一致、7 个源码分支 HEAD 与 7 个标签均与本地发布仓一致；`main` 分支 `docs/R78-AUDIT-FIX.md`（及 R67–R77）、`USAGE.md`、`CHANGELOG.md` 可访问（HTTP 200），`MOD-DESCRIPTION.md`、`PUBLISHING.md` 未上传（HTTP 404）；`VERIFY_GITHUB_OK`（`e2e/r78/logs/verify-github-1.log`；本节补全推送后再次复核见 `verify-github-2.log`）。
- **F 盘备份**（`F:\mod\cesium-fork`）：7 个 MC 目录顶层为 `0.3.32+<mc>`（8 文件），原 `0.3.31` 归档为 `<mc>/0.3.31/`；每 MC 顶层 + `0.3.17/`–`0.3.32/` 十五个归档 = 16 套，合计 **112 套目录**；每套恰好 8 文件且不含 `PUBLISHING.md`/`USAGE.md`；根 `USAGE.md` 与桌面一致。`e2e/r78/verify_f_final.py` 逐字节核对根 USAGE + 112×8 共 **897 项 0 不一致**（`0.3.23`–`0.3.32` 归档的 release.zip 先核对 GitHub 资产 SHA-256 digest 一致，再展开校验其余成员）；`e2e/r78/check_f_sha256sum.py` 112/112 目录 `sha256sum -c` 通过 `F_SHA256SUM_ALL_OK`（`e2e/r78/logs/f-sha256sum-all.log`）；`tools/sync_f_backup.py` 复核 `F_BACKUP_SYNC_OK`（`e2e/r78/logs/f-backup-sync.log`）。
- **本轮同步情况**：本次 7 个 `0.3.31` 归档目录均一次创建成功，未出现 `(1)` 冲突副本。同步仍遵循“删除→等待 15 秒→`xb` 新建→settle→校验”的规则。
