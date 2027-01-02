# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.32+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.4.1) |
| **26.4** | `0.3.32+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.4) |
| **26.3** | `0.3.32+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.3) |
| **26.2** | `0.3.32+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.2) |
| **26.1.2** | `0.3.32+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.1.2) |
| **26.1.1** | `0.3.32+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.1.1) |
| **26.1** | `0.3.32+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.32+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.32+26.4.1（2027-01-02，R78）

- 版本号由 `0.3.31+26.4.1` 更新为 `0.3.32+26.4.1`（内容更新自动升版）。
- ① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。

## 0.3.32+26.4（2027-01-02，R78）

- 版本号由 `0.3.31+26.4` 更新为 `0.3.32+26.4`（内容更新自动升版）。
- ① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。

## 0.3.32+26.3（2027-01-02，R78）

- 版本号由 `0.3.31+26.3` 更新为 `0.3.32+26.3`（内容更新自动升版）。
- ① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。

## 0.3.32+26.2（2027-01-02，R78）

- 版本号由 `0.3.31+26.2` 更新为 `0.3.32+26.2`（内容更新自动升版）。
- ① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。

## 0.3.32+26.1.2（2027-01-02，R78）

- 版本号由 `0.3.31+26.1.2` 更新为 `0.3.32+26.1.2`（内容更新自动升版）。
- ① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。

## 0.3.32+26.1.1（2027-01-02，R78）

- 版本号由 `0.3.31+26.1.1` 更新为 `0.3.32+26.1.1`（内容更新自动升版）。
- ① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。

## 0.3.32+26.1（2027-01-02，R78）

- 版本号由 `0.3.31+26.1` 更新为 `0.3.32+26.1`（内容更新自动升版）。
- ① 跳过清单豁免要求数据库真实非空（低）：openRefusal 仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时接受有效 .skipped 清单豁免；0 字节 chunks.db/players.db 或悬空数据库链接不再借清单绕过 EMPTY_LEFTOVER 拒绝，hasCompletedConversionMarker 也统一要求普通非空数据库文件（0 字节库 + 有效清单 + Anvil 数据重新被拒绝且清单保留）；② 悬空数据库链接不再破坏转换元数据（低）：databaseFileMissingOrEmpty 对 NoSuchFile 检查 hasDanglingLinkEntry，悬空链接视为存在而非缺失，openDBLocked 不再清除有效的 .converted/.skipped，转向真实打开失败而不是新建空库掩盖数据；③ 已完成转换重试不再清零进度（低）：DatabaseConvert.copyAllElements 在过滤后 elementCount == 0 时保留此前单元的 current/total 计数（仅未触碰任务 total == 0 时初始化 0/0）；④ F 备份同步工具加固（tools/sync_f_backup.py，非模组运行时）：跟踪本次创建的 CREATED_DIRS 以支持全新空目标的正常创建，新增 --allow-create-in-empty-parent 显式允许已存在的空父目录（默认仍 fail-closed），ensure_dir 对已登记目录绝不重复 mkdir；snapshot_and_archive 在 current_version(top) 为 None 时中止而不是误判顶层已更新而跳过归档重建。
