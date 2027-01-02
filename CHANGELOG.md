# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.34+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.4.1) |
| **26.4** | `0.3.34+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.4) |
| **26.3** | `0.3.34+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.3) |
| **26.2** | `0.3.34+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.2) |
| **26.1.2** | `0.3.34+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.1.2) |
| **26.1.1** | `0.3.34+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.1.1) |
| **26.1** | `0.3.34+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.34+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.34+26.4.1（2027-01-02，R80）

- 版本号由 `0.3.33+26.4.1` 更新为 `0.3.34+26.4.1`（内容更新自动升版）。
- ① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。

## 0.3.34+26.4（2027-01-02，R80）

- 版本号由 `0.3.33+26.4` 更新为 `0.3.34+26.4`（内容更新自动升版）。
- ① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。

## 0.3.34+26.3（2027-01-02，R80）

- 版本号由 `0.3.33+26.3` 更新为 `0.3.34+26.3`（内容更新自动升版）。
- ① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。

## 0.3.34+26.2（2027-01-02，R80）

- 版本号由 `0.3.33+26.2` 更新为 `0.3.34+26.2`（内容更新自动升版）。
- ① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。

## 0.3.34+26.1.2（2027-01-02，R80）

- 版本号由 `0.3.33+26.1.2` 更新为 `0.3.34+26.1.2`（内容更新自动升版）。
- ① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。

## 0.3.34+26.1.1（2027-01-02，R80）

- 版本号由 `0.3.33+26.1.1` 更新为 `0.3.34+26.1.1`（内容更新自动升版）。
- ① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。

## 0.3.34+26.1（2027-01-02，R80）

- 版本号由 `0.3.33+26.1` 更新为 `0.3.34+26.1`（内容更新自动升版）。
- ① 悬空/非普通数据库路径纳入共享守卫与拒绝界面（高）：CesiumMod 新增 RefusalKind.INVALID_DATABASE 与 databasePathIsNonRegular，openRefusal 入口对悬空符号链接/目录等非普通数据库路径返回 INVALID_DATABASE；normalOpenRefusal 与客户端 cesium.refusal.invalid_database 给出明确恢复提示（自定义维度也展示具体路径提示），clientRefusalComponent 与专用服务端预检不再放行后在服务器线程崩溃；needsFreshDatabase 排除 INVALID_DATABASE 避免 auto_convert 误触发；isFinishedConversion 在无原版数据快捷返回前要求 databaseFileIsRegularNonEmpty，悬空链接/目录/0 字节文件不再被当作已完成转换；② 转换目标保留 .skipped 保护清单（中，数据保护）：openDBLocked 的 clearStaleConversionMetadata(dbFile, preserveSkippedManifest) 对 CONVERSION_TARGET 仅清理陈旧 .converted、保留 .skipped 清单，失败/取消的重新导入 persistSkippedManifest(completed=false) 仍能合并保护不可读 Anvil 记录，成功完成后替换清单；NORMAL 新库仍清理两者；③ 玩家导出保留符号链接目标（低中）：AnvilWorldStorage.writeAtomically 新增 resolveSymlinkTarget 解析叶符号链接链（最多 8 层，不可解析则报错），在真实目标旁用 Files.createTempFile 创建唯一临时文件并原子替换，保留链接并更新目标文件（避免 POSIX/重解析点 rename 覆盖链接本身）；PATTERN_TEMP 同时匹配旧固定名与新唯一临时名以便清理。
