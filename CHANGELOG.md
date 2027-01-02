# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.31+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.4.1) |
| **26.4** | `0.3.31+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.4) |
| **26.3** | `0.3.31+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.3) |
| **26.2** | `0.3.31+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.2) |
| **26.1.2** | `0.3.31+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.1.2) |
| **26.1.1** | `0.3.31+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.1.1) |
| **26.1** | `0.3.31+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.31+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.31+26.4.1（2027-01-02，R77）

- 版本号由 `0.3.30+26.4.1` 更新为 `0.3.31+26.4.1`（内容更新自动升版）。
- ① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。

## 0.3.31+26.4（2027-01-02，R77）

- 版本号由 `0.3.30+26.4` 更新为 `0.3.31+26.4`（内容更新自动升版）。
- ① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。

## 0.3.31+26.3（2027-01-02，R77）

- 版本号由 `0.3.30+26.3` 更新为 `0.3.31+26.3`（内容更新自动升版）。
- ① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。

## 0.3.31+26.2（2027-01-02，R77）

- 版本号由 `0.3.30+26.2` 更新为 `0.3.31+26.2`（内容更新自动升版）。
- ① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。

## 0.3.31+26.1.2（2027-01-02，R77）

- 版本号由 `0.3.30+26.1.2` 更新为 `0.3.31+26.1.2`（内容更新自动升版）。
- ① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。

## 0.3.31+26.1.1（2027-01-02，R77）

- 版本号由 `0.3.30+26.1.1` 更新为 `0.3.31+26.1.1`（内容更新自动升版）。
- ① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。

## 0.3.31+26.1（2027-01-02，R77）

- 版本号由 `0.3.30+26.1` 更新为 `0.3.31+26.1`（内容更新自动升版）。
- ① 新数据库继承旧转换元数据（低）：LMDB 新库创建时（数据库文件缺失或 0 字节，非只读转换源）清理同路径残留的 .converted/.skipped，避免删除数据库后新建空库继承旧完成标记/清单而在恢复 Anvil 数据时被豁免；hasCompletedConversionMarker 改为要求标记为普通非空文件（目录/空文件/悬空链接不再算完成证明）；② 空源导出守卫按 kind 保护（低）：AnvilWorldStorage 增加按子库枚举（getChunkKeys/getPoiKeys/getEntityKeys、getPlayerKeys/getAdvancementKeys/getStatisticsKeys），guardAgainstEmptyCesiumSource 按 (kind,key) 对照清单保护集计数未保护记录（不再把同位置的其他 kind 记录误当受保护而放行 MIRROR 删除）；③ 压实临时路径与真实库同名（低）：DatabaseCompact 选取 .copy 候选时避开与 realSource 相同或同文件（硬链接/链接别名）的路径（chunks.db -> chunks.copy 不再删除真实数据库）；④ 标记创建顺序（低）：markConversionStarted 先写入并 fsync .converting、再删除旧 .converted（删除失败时清理本次新建的 .converting 标记），失败的转换不再丢失已完成空库的完成证明；⑤ 完成标记与进行中标记并存恢复（低）：openRefusal/isFinishedConversion 在 .converted 有效且 .converting 也存在的（完成写入完成标记后崩溃于删除 .converting 的窗口）时按已完成处理并清理陈旧 .converting；⑥ traverseFiles 悬空探测异常包装（低）：NoSuchFile 分支中的 hasDanglingLinkEntry 若抛 UncheckedIOException 会解包为 IOException，使 traverseFilesSafe 的本地化 onError 信息仍生效。
