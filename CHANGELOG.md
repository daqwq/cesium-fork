# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.20+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.4.1) |
| **26.4** | `0.3.20+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.4) |
| **26.3** | `0.3.20+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.3) |
| **26.2** | `0.3.20+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.2) |
| **26.1.2** | `0.3.20+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.1.2) |
| **26.1.1** | `0.3.20+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.1.1) |
| **26.1** | `0.3.20+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.20+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.20+26.4.1（2026-12-30，R66）

- 版本号由 `0.3.19+26.4.1` 更新为 `0.3.20+26.4.1`（内容更新自动升版）。
- ① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 0.3.20+26.4（2026-12-30，R66）

- 版本号由 `0.3.19+26.4` 更新为 `0.3.20+26.4`（内容更新自动升版）。
- ① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 0.3.20+26.3（2026-12-30，R66）

- 版本号由 `0.3.19+26.3` 更新为 `0.3.20+26.3`（内容更新自动升版）。
- ① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 0.3.20+26.2（2026-12-30，R66）

- 版本号由 `0.3.19+26.2` 更新为 `0.3.20+26.2`（内容更新自动升版）。
- ① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 0.3.20+26.1.2（2026-12-30，R66）

- 版本号由 `0.3.19+26.1.2` 更新为 `0.3.20+26.1.2`（内容更新自动升版）。
- ① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 0.3.20+26.1.1（2026-12-30，R66）

- 版本号由 `0.3.19+26.1.1` 更新为 `0.3.20+26.1.1`（内容更新自动升版）。
- ① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 0.3.20+26.1（2026-12-30，R66）

- 版本号由 `0.3.19+26.1` 更新为 `0.3.20+26.1`（内容更新自动升版）。
- ① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。
