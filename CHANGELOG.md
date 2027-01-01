# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.30+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.4.1) |
| **26.4** | `0.3.30+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.4) |
| **26.3** | `0.3.30+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.3) |
| **26.2** | `0.3.30+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.2) |
| **26.1.2** | `0.3.30+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.1.2) |
| **26.1.1** | `0.3.30+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.1.1) |
| **26.1** | `0.3.30+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.30+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.30+26.4.1（2027-01-01，R76）

- 版本号由 `0.3.29+26.4.1` 更新为 `0.3.30+26.4.1`（内容更新自动升版）。
- ① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。

## 0.3.30+26.4（2027-01-01，R76）

- 版本号由 `0.3.29+26.4` 更新为 `0.3.30+26.4`（内容更新自动升版）。
- ① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。

## 0.3.30+26.3（2027-01-01，R76）

- 版本号由 `0.3.29+26.3` 更新为 `0.3.30+26.3`（内容更新自动升版）。
- ① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。

## 0.3.30+26.2（2027-01-01，R76）

- 版本号由 `0.3.29+26.2` 更新为 `0.3.30+26.2`（内容更新自动升版）。
- ① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。

## 0.3.30+26.1.2（2027-01-01，R76）

- 版本号由 `0.3.29+26.1.2` 更新为 `0.3.30+26.1.2`（内容更新自动升版）。
- ① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。

## 0.3.30+26.1.1（2027-01-01，R76）

- 版本号由 `0.3.29+26.1.1` 更新为 `0.3.30+26.1.1`（内容更新自动升版）。
- ① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。

## 0.3.30+26.1（2027-01-01，R76）

- 版本号由 `0.3.29+26.1` 更新为 `0.3.30+26.1`（内容更新自动升版）。
- ① 最终 drain 取消窗口（中低）：DatabaseConvert.copyAllElements 改为返回“全部元素已派发且副本全部完成”的布尔值，两个阶段 completed 改为 copyAllElements(...) && !failed（取消在最后一批 join 期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免 IN_PROGRESS 拒绝与续转整库 FILL_MISSING 复活已删记录）；② 转换完成标记（中低）：markConversionFinished 先写入并 fsync <db>.converted 完成标记、force 父目录，再删除 .converting；markConversionStarted 清理旧完成标记；openRefusal 对空库按完成标记放行，isFinishedConversion 对 EMPTY 且有标记返回 true（已转换库被游戏内删空后不再被 EMPTY_LEFTOVER 拒绝或整库重转复活记录；0 字节数据库仍按 R73 保守拒绝）；③ 全跳过世界导出（低）：guardAgainstEmptyCesiumSource 统计 Anvil 目标时扣除该单元 .skipped 清单保护键（mirrorProtectedKeys），全部目标键被清单保护时放行安全 no-op 导出（不再 DELETE_GUARD 循环提示；清单损坏仍 fail-closed）；④ 进度计数保持（低）：移除 3 处提前返回的 currentElement/totalElements 清零，尾随跳过单元不再把之前已处理计数覆盖为 0/0；⑤ 悬空符号链接 fail-closed（中）：新增 FileHelper.hasDanglingLinkEntry（NOFOLLOW 检查自身及祖先），用于 existsStrict/isRegularFileStrict/traverseFiles 及 CesiumMod 的 isDirectoryOrUnreadable/hasFileWithExtension/hasVanillaChunkRecords/worldHasCesiumData（悬空链接/悬空 junction 不再被当作不存在而放行或产出空流）；⑥ 隔离副本原子写（低中）：KVDatabase.quarantine 改为唯一临时文件 + force(true) + 原子移动（回退普通移动）+ 父目录 best-effort fsync（半写截断副本会被完整字节替换，不再因 CREATE_NEW 撞名永久保留）；⑦ 压实符号链接（低）：DatabaseCompact 用 source.toRealPath() 解析真实数据库文件，.copy 放在真实文件同目录并替换真实目标（symlink 保留，不再把链接替换成普通文件留下陈旧真实库）；悬空链接明确报错。
