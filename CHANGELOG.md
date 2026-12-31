# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.25+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.4.1) |
| **26.4** | `0.3.25+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.4) |
| **26.3** | `0.3.25+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.3) |
| **26.2** | `0.3.25+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.2) |
| **26.1.2** | `0.3.25+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.1.2) |
| **26.1.1** | `0.3.25+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.1.1) |
| **26.1** | `0.3.25+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.25+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.25+26.4.1（2026-12-31，R71）

- 版本号由 `0.3.24+26.4.1` 更新为 `0.3.25+26.4.1`（内容更新自动升版）。
- ① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。

## 0.3.25+26.4（2026-12-31，R71）

- 版本号由 `0.3.24+26.4` 更新为 `0.3.25+26.4`（内容更新自动升版）。
- ① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。

## 0.3.25+26.3（2026-12-31，R71）

- 版本号由 `0.3.24+26.3` 更新为 `0.3.25+26.3`（内容更新自动升版）。
- ① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。

## 0.3.25+26.2（2026-12-31，R71）

- 版本号由 `0.3.24+26.2` 更新为 `0.3.25+26.2`（内容更新自动升版）。
- ① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。

## 0.3.25+26.1.2（2026-12-31，R71）

- 版本号由 `0.3.24+26.1.2` 更新为 `0.3.25+26.1.2`（内容更新自动升版）。
- ① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。

## 0.3.25+26.1.1（2026-12-31，R71）

- 版本号由 `0.3.24+26.1.1` 更新为 `0.3.25+26.1.1`（内容更新自动升版）。
- ① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。

## 0.3.25+26.1（2026-12-31，R71）

- 版本号由 `0.3.24+26.1` 更新为 `0.3.25+26.1`（内容更新自动升版）。
- ① 全跳过维度空库豁免：完成转换后因所有源记录不可读而留下的空数据库（无 .converting 标记且旁有非空有效 .skipped 清单）不再被判 EMPTY_LEFTOVER 锁死；② --recreateRegionFiles 顺序修复：当 auto_convert 或 --cesiumConvertTo cesium 将执行 Cesium 转换时，在任何世界修改前直接拒绝 --recreateRegionFiles（不再先把原版世界转成 Cesium 才报 “Nothing was changed”）；auto_convert 的 worldNeedsConversion 检查失败显式 exit 1；③ ServerLevel 构造异常清理：新增 ServerLevelLifecycle 并在 MinecraftServer.createLevels 上以 WrapMethod 追踪，任一 ServerLevel 构造失败时关闭本轮已打开的全部世界 LMDB（不再泄漏映射/长期锁住维护守卫）；④ 守卫属性检查 fail-closed：新增 FileHelper.existsStrict 并用于转换标记/异格式库/数据库/升级器判定、DatabaseConvert 标记快照与空源护栏、DatabaseCompact 源库与异格式库（readAttributes，不可 stat/非普通文件不再静默跳过报成功）、hasFileWithExtension 不可读目录按“可能存在原版数据”拒绝创建空库、worldHasCesiumData 严格判定并在检查失败时假定已转换；⑤ Anvil 玩家导出 writeAtomically 对临时文件 FileChannel.force(true)，原子移动后父目录 best-effort fsync；⑥ NbtData/JsonData.get 遇非普通路径抛出读取错误（不再返回 null 被当成无记录）；⑦ ZSTD 无内容大小帧解码达到 256 MiB 上限时不再分配 MAX+1 或二次整包复制。
