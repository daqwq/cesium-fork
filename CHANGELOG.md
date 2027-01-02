# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.33+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.4.1) |
| **26.4** | `0.3.33+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.4) |
| **26.3** | `0.3.33+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.3) |
| **26.2** | `0.3.33+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.2) |
| **26.1.2** | `0.3.33+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.1.2) |
| **26.1.1** | `0.3.33+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.1.1) |
| **26.1** | `0.3.33+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.33+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.33+26.4.1（2027-01-02，R79）

- 版本号由 `0.3.32+26.4.1` 更新为 `0.3.33+26.4.1`（内容更新自动升版）。
- ① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。

## 0.3.33+26.4（2027-01-02，R79）

- 版本号由 `0.3.32+26.4` 更新为 `0.3.33+26.4`（内容更新自动升版）。
- ① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。

## 0.3.33+26.3（2027-01-02，R79）

- 版本号由 `0.3.32+26.3` 更新为 `0.3.33+26.3`（内容更新自动升版）。
- ① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。

## 0.3.33+26.2（2027-01-02，R79）

- 版本号由 `0.3.32+26.2` 更新为 `0.3.33+26.2`（内容更新自动升版）。
- ① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。

## 0.3.33+26.1.2（2027-01-02，R79）

- 版本号由 `0.3.32+26.1.2` 更新为 `0.3.33+26.1.2`（内容更新自动升版）。
- ① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。

## 0.3.33+26.1.1（2027-01-02，R79）

- 版本号由 `0.3.32+26.1.1` 更新为 `0.3.33+26.1.1`（内容更新自动升版）。
- ① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。

## 0.3.33+26.1（2027-01-02，R79）

- 版本号由 `0.3.32+26.1` 更新为 `0.3.33+26.1`（内容更新自动升版）。
- ① 玩家空库豁免要求真实非空数据库（低）：openRefusal 的 players 豁免改为仅在 databaseFileIsRegularNonEmpty(dbFile) 为真时放行；0 字节 players.db 或悬空 players.db 链接不再仅凭 worldHasCesiumData 绕过 EMPTY_LEFTOVER 并在打开时初始化全新空库、遮蔽仍待转换的原版玩家数据（转换留下的真实空 LMDB players.db 仍正常豁免）；② 拒绝通过悬空数据库链接打开/初始化（中）：新增 databasePathIsDangling / refuseDanglingDatabasePath，openDBLocked（含转换目标）与 openDBExclusive 在交给 LMDB 之前对悬空 chunks.db/players.db 抛出明确 IllegalStateException（LMDB 原会把它当 freshFile 并在链接目标父目录存在时新建空库，同时旧 .converted/.skipped 仍留在链接旁被新库继承）；markConversionStarted 在任何 marker 修改前拒绝悬空目标，失败不再删除 .converted/.skipped 导致后续恢复时重导入游戏内已删记录；③ 陈旧元数据清理仅针对真实零字节普通文件（低）：databaseFileMissingOrEmpty 改用 readAttributes，仅普通文件且 size==0 才触发 clearStaleConversionMetadata（目录等非普通条目打开失败时不再先删掉其 .converted/.skipped）。
