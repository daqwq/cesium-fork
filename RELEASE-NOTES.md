# Cesium 0.3.20+26.3（Minecraft 26.3 / Fabric）发行说明

> 本发行版为上游 `CesiumMC/cesium-fabric` 的 **Minecraft 26.x 持续移植 + 修复版**：上游当前最新代码停在 1.21.10（2025-10-26），没有 26.x 分支。本分支 `mc/26.3` 基于已完成的 26.2 持续移植修复版（0.3.17+26.2，60+ 轮审计、修复与实测）继续适配到 26.3。与上游 1.21.x 分支**无直接对应关系**，不是简单的「26.3 兼容包」。

## 这是什么

Cesium 把原版 Minecraft 的 **Anvil**（`region/`、`poi/`、`entities/` 下的 `.mca` 区域文件）世界存储，换成 **LMDB + zstd** 压缩数据库：

- 每个维度一个库文件：`<世界>/dimensions/<命名空间>/<路径>/chunks.db`
- 玩家数据一个库文件：`<世界>/players/players.db`
- 不改变玩法：没有方块、物品、实体或网络内容，只替换存储层
- 不强制需要 Fabric API（只装 Fabric Loader 即可，中英文界面都正常）

## 系统要求

| 项目 | 要求 |
|---|---|
| Minecraft | **26.3** |
| Fabric Loader | **≥ 0.20.1** |
| Java | **25** |
| Fabric API | **不需要** |
| 不兼容 | moonrise（已兼容 C2ME-fabric） |

客户端与专用服务器使用**同一个 jar**。安装 / 转换 / 切换配置前请先备份世界。

## 下载

| 文件 | 用途 | SHA-256 |
|---|---|---|
| `cesium-fabric-0.3.20+26.3.jar` | 安装到客户端或服务器 `mods/` | `d3d13bfa61fd883f00a86cfd6c9a73a0c68b57e7e6e78bd93165c79f8475f374` |
| `cesium-fabric-0.3.20+26.3-sources.jar` | 源码包，仅供查看代码 / 调试 | `a3b9583314c3b00b6bb7308db2ce2d1387d13922b88871fc487806f77d2e9e76` |
| `cesium-fabric-0.3.20+26.3-release.zip` | 一键发布包（含 jar、源码包、LICENSE、README、USAGE、SHA256SUMS） | 见 `SHA256SUMS.txt` |

校验方式：
```
sha256sum -c SHA256SUMS.txt
```
Windows 可用 `certutil -hashfile cesium-fabric-0.3.20+26.3.jar SHA256` 对照上表。

## 安装

1. 先安装 Fabric Loader 0.20.1+ 与 Java 25。
2. 把 `cesium-fabric-0.3.20+26.3.jar` 放进客户端 `.minecraft/mods/` 或服务器 `mods/`。
3. 首次启动自动生成 `config/cesium.json`（默认即可，不需要调）。
4. **把已有世界转成 Cesium**：
   - 单人：世界列表 → 选中世界 →「编辑」→「Cesium 维护」→「Anvil → Cesium」；
   - 专用服务器：默认 `auto_convert=true` 会在启动时自动转换（日志会显示转换进度和 `World conversion finished successfully`）。
5. 详细步骤、拒绝提示处理、导出回原版、卸载、切换压缩格式等，见交付根目录的 **`USAGE.md`**（26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1 共用）。

## 26.3 适配内容（本版）

- **无障碍启动与运行在 Minecraft 26.3**：修复 26.3 相对 26.2 的三处接口变化（F3 调试屏 `extractLines` 4 参签名、`RegionFileStorage.getRegionFile(ChunkPos, boolean)`、`ChunkMap` 构造器移除 `Supplier` 参数）。
- **功能与 0.3.17+26.2 完全一致**：交付根目录统一的使用说明 `USAGE.md` 与全部修复/优化内容原样继承。
- **实测**：26.3 官方服务端 9 场景 32/32 通过、7 个探针 198 断言 0 失败、26.3 真客户端 GUI 验证通过。

## 继承自 26.2 线的最新亮点（0.3.17）

- 新增面向使用者的 **使用说明 `USAGE.md`**（分客户端 / 服务端；现为交付根目录的统一说明，26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1 共用）。
- 修正专用服务器拒绝启动时提示里的一处措辞：原提示写「to convert it once **without starting the server**」，实际 `--cesiumConvertTo` 是**启动阶段先转换、然后继续正常启动服务器**，提示已改为与行为一致。

## 近期已修（从 0.3.10 起的主要修复与优化）

- **0.3.17** 用户手册；服务器拒开提示措辞修正。
- **0.3.16** 转换性能：`AnvilData` 按区域文件缓存「存在性 + 大小」探测（原先每条记录 6 次 stat，占单条耗时 39%）。100k 区块 Anvil → Cesium 回导从约 25 s 降到约 8.5 s；100 万区块 SSD 回导从约 282 s 降到约 210 s。
- **0.3.15** 编辑世界页按钮在控件列表被清空后会自动重新登记；专用服务器端到端回归扩展到 9 场景。
- **0.3.14** 专用服务器拒开不再以「意外异常 + crash report + 退出码 0」出现，改为启动前预检、清楚的一行原因 + 处理办法，退出码 1；压缩数据库失败时进度不再把出错的单元算作完成。
- **0.3.13** 非原版维度目录被预检拒开时，文案给出「仍在使用 → 转换」和「所属数据包/模组已移除 → 备份后删除目录」两条出路。
- **0.3.12** 转换的 flush 节奏从每 16 条改为每 16,384 条落盘一次（修复百万区块转换在 HDD 上耗时数小时的问题，Cesium 方向提速约 14×）。
- **0.3.11** 客户端进世界预检检查仍在运行的维护任务；压缩数据库改用独占实例 + 路径别名归一；纯 Fabric Loader 下英文界面不再变中文；F3 统计移到左列顶部不再压血条。

## 数据与行为承诺

- Anvil → Cesium 转换是「只补不覆盖」，不会覆盖 Cesium 里已有的记录。
- Cesium → Anvil 是镜像导出，但被跳过、原样保留的坏记录不会被删（`*.db.skipped` 清单）。
- 转换取消 / 失败会留下 `.converting` 标记，世界不会以半成品启动；重跑可续上。
- 损坏记录的原始字节会被隔离到 `<库>.corrupt/`，不会直接丢弃。

## 本版更新（0.3.18，R64：C2ME-fabric 兼容 + 版本号升级）

- **版本号升级**：`0.3.20+26.3` → `0.3.20+26.3`；Minecraft 目标与数据格式不变，jar/sources/release.zip 文件名同步更新。
- **兼容 C2ME-fabric**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json`（`C2MEMixinPlugin` 仅在检测到 C2ME 时启用），在 C2ME chunk-IO rewrite 接管 `IOWorker` 时把 `store`/`loadAsync`/`scanChunk`/`setRawChunkData`/`synchronize` 路由到 Cesium LMDB，并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- **验证**：vanilla Mixin 静态核对 0 失败；7 个无头探针 198 断言 0 失败（适用脚本）；无 C2ME 与同装 C2ME 对应版本构建均通过服务端方块/实体跨重启持久化（0 个 `.mca`）与 `dbverify PASS`。

## 本版更新（0.3.19，R65：C2ME 同装读写与关服刷盘修复）

- **版本号升级**：`0.3.18+26.3` → `0.3.20+26.3`（内容更新自动升版）；Minecraft 目标与数据格式不变。
- **C2ME 同装写后读修复**：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- **验证**：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 本版更新（0.3.20，R66：数据安全与 C2ME 并发修复）

- **版本号升级**：`0.3.19+26.3` → `0.3.20+26.3`；Minecraft 目标与数据格式不变。
- **修复内容**：① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 验证

本发行版在最终 jar 上跑过：
- 7 个无头回归探针：**198 项断言 0 失败**（跳过清单、MIRROR 防删、数据安全、客户端预检、P3 守卫、遗留维度文案、压缩进度等）。
- 专用服务器端到端 9 场景：**32/32 通过**（已有世界运行、自动转换、CLI 转换、拒开、导出、重启、`--forceUpgrade`、`--recreateRegionFiles` 拒绝、非法参数）。
- 100 万区块压测（SSD）：写入、5 轮启停、Compact、双向转换全部通过。
- GUI 真机：中/英文拒开页、失败屏、小分辨率布局、F3 统计均验证通过。

- **0.3.18 / R64 C2ME-fabric 兼容验证**：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言 0 失败（适用脚本）；无 C2ME 与同装对应版本 C2ME-fabric 服务端启动、强制加载放置方块/生成实体跨重启读回、全程 0 个 `.mca`、玩家数据与 `dbverify PASS` 全部通过。

- **0.3.19 / R65 C2ME 修复验证**：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值；七版 vanilla Mixin 145/146 项 0 失败、7 探针 198 断言 0 失败、无 C2ME 与同装 C2ME 服务端矩阵 7 版全部通过（0 `.mca`、跨重启读回、dbverify PASS）、staged 探针 11/11。

- **0.3.20 / R66 验证**：vanilla Mixin 145/146 项 0 失败；七版 7 探针 198 断言 0 失败；官方服务端 9 场景各版本全过；无 C2ME 与同装 C2ME 矩阵七版通过；不做 save-all 直接关服刷盘测试通过；staged/跨线程 cursor/大地图扩容/不完整源导出护栏专项测试通过。

## 已知限制

- 与 moonrise **不兼容**；已兼容 C2ME-fabric。
- 数据库没有跨进程锁，不要让两个进程同时打开同一个世界。
- 明文模式（`disable_compression=true`）转换后首次保存量大，可能触发原版 60 秒 watchdog，需要把 `server.properties` 的 `max-tick-time` 设为 `-1` 或调大。
- 维护界面的「压缩数据库」按钮只在开发环境显示，正式安装包不显示。
- `--recreateRegionFiles` 在 Cesium 世界无效（会被拒绝并警告）。
- 回到原版需要先做一次「Cesium → Anvil」导出，然后删除 Cesium 库文件并移除模组（详见交付根目录 `USAGE.md`）。

## 许可与来源

- 许可：**LGPL-3.0**（随包附 `LICENSE`）。
- 上游：[`CesiumMC/cesium-fabric`](https://github.com/CesiumMC/cesium-fabric)，作者 JellySquid、Yamayaki。
- 本移植分支：`mc/26.2`（commit `906c14b`）。
- 依赖：lmdbjava 0.9.4、zstd-jni 1.5.7-3（均内嵌在 jar 中）。
