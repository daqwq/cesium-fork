# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.21+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.4.1) |
| **26.4** | `0.3.21+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.4) |
| **26.3** | `0.3.21+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.3) |
| **26.2** | `0.3.21+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.2) |
| **26.1.2** | `0.3.21+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.1.2) |
| **26.1.1** | `0.3.21+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.1.1) |
| **26.1** | `0.3.21+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.21+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.21+26.4.1（2026-12-30，R67）

- 版本号由 `0.3.20+26.4.1` 更新为 `0.3.21+26.4.1`（内容更新自动升版）。
- ① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。

## 0.3.21+26.4（2026-12-30，R67）

- 版本号由 `0.3.20+26.4` 更新为 `0.3.21+26.4`（内容更新自动升版）。
- ① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。

## 0.3.21+26.3（2026-12-30，R67）

- 版本号由 `0.3.20+26.3` 更新为 `0.3.21+26.3`（内容更新自动升版）。
- ① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。

## 0.3.21+26.2（2026-12-30，R67）

- 版本号由 `0.3.20+26.2` 更新为 `0.3.21+26.2`（内容更新自动升版）。
- ① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。

## 0.3.21+26.1.2（2026-12-30，R67）

- 版本号由 `0.3.20+26.1.2` 更新为 `0.3.21+26.1.2`（内容更新自动升版）。
- ① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。

## 0.3.21+26.1.1（2026-12-30，R67）

- 版本号由 `0.3.20+26.1.1` 更新为 `0.3.21+26.1.1`（内容更新自动升版）。
- ① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。

## 0.3.21+26.1（2026-12-30，R67）

- 版本号由 `0.3.20+26.1` 更新为 `0.3.21+26.1`（内容更新自动升版）。
- ① 修复未转换的 Anvil 世界运行原版世界优化/升级（客户端 Optimize World / RegionStorageUpgrader）被 Cesium 升级器劫持：无 Cesium 数据库的维度交还原版处理（不再因 ANVIL_UNCONVERTED 拒绝打开或创建空 chunks.db，也不再在 flush 时 NPE），仅对有 Cesium 库的维度拒绝 --recreateRegionFiles；② --recreateRegionFiles 单独使用按原版规则同样视为升级运行：Cesium 世界在 CLI 预检即明确拒绝（exit 1），打开失败也返回非零；③ 转换批次刷盘阈值修复：不再要求 16,384 同时整除 CPU 核数，6/10/12/24 核机器也能每个 16,384 条批量刷盘（内存上限与强杀最多丢一批的承诺生效）；④ 转换数据安全加固：.converting 标记写入 FileChannel force 落盘；预存健康库被打开前拒绝（如 M1 格式冲突）时不再遗留孤儿标记锁死世界；跳过记录清单改为临时文件+原子替换；⑤ 未转换原版数据检测覆盖全部子库（region/poi/entities 的 .mca 与 data/stats/advancements 的 .dat/.json），半关闭的 LMDB 实例仍视为占用，防止维护任务在其 final flush 期间重复打开同一文件；⑥ 玩家统计 UUID 改由 PlayerList 的 stats map 键显式传入，修复旧版玩家名统计文件迁移失败时统计永不加载/保存；玩家数据库改在 stopServer finally 中关闭，异常关服也不泄漏映射或丢最后保存；⑦ 普通 IOWorker 写入被关闭封口拒绝时以 IOException 让 store future 失败（不再假成功）；旧 RegionFileStorage 关闭失败也清空引用，防回退写 Anvil；⑧ C2ME 兼容层：读/扫描链调度失败时 future 不再永久悬挂；synchronize 对失败写入在刷盘后如实失败，close 对失败写入记录警告；⑨ 其它：CesiumConfig 读取失败（文件锁定/权限）改为告警并使用默认值且不覆盖原文件；客户端拒开页返回调用方 onExit 保留世界列表状态；维护结果屏取消+跳过不再显示“已完成”，ESC 正确回报结果；Compact 在环境未干净关闭时不再替换原库；zstd 8 字节全 0xFF 内容大小被拒绝；导出的 .dat.tmp/.json.tmp 下次 Cesium → Anvil 导出时自动清理（文档同步）。
