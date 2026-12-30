# Cesium 0.3.20+26.4.1（Minecraft 26.4.1 / 26.4 / Fabric）发行说明

> 本发行版为上游 `CesiumMC/cesium-fabric` 的 **Minecraft 26.x 持续移植 + 修复版**：上游最新代码停在 1.21.x，没有 26.x 分支。本分支 `mc/26.4` 基于已完成的 26.3 / 26.2 持续移植修复版（0.3.17+26.3、0.3.17+26.2，60+ 轮审计、修复与实测）继续适配到 Minecraft 26.4 / 26.4.1（正式目标版本 26.4.1）。与上游 1.21.x 分支**无直接对应关系**，不是简单的「26.4 兼容包」。
>
> 26.4 初版 `0.3.17+26.4` 同时保留在交付目录 `26.4/`（与 `0.3.20+26.4.1` 源码逻辑一致；两版 jar 均同时兼容 Minecraft 26.4 与 26.4.1，推荐使用本目录的 `0.3.20+26.4.1`）。

## 这是什么

Cesium 把原版 Minecraft 的 **Anvil**（`region/`、`poi/`、`entities/` 下的 `.mca` 区域文件）世界存储，换成 **LMDB + zstd** 压缩数据库：

- 每个维度一个库文件：`<世界>/dimensions/<命名空间>/<路径>/chunks.db`
- 玩家数据一个库文件：`<世界>/players/players.db`
- 不改变玩法：没有方块、物品、实体或网络内容，只替换存储层
- 不强制需要 Fabric API（只装 Fabric Loader 即可，中英文界面都正常）

## 系统要求

| 项目 | 要求 |
|---|---|
| Minecraft | **26.4.1 或 26.4**（同一个 jar 同时兼容两版） |
| Fabric Loader | **≥ 0.20.1** |
| Java | **25** |
| Fabric API | **不需要** |
| 不兼容 | moonrise（已兼容 C2ME-fabric） |

客户端与专用服务器使用**同一个 jar**。安装 / 转换 / 切换配置前请先备份世界。

## 下载

| 文件 | 用途 | SHA-256 |
|---|---|---|
| `cesium-fabric-0.3.20+26.4.1.jar` | 安装到客户端或服务器 `mods/`（26.4.1 与 26.4 通用） | `b29fbe4ec6c9a54e47314f3ada482b9c1a94bfb9856b1df8a25e798ea550d0b4` |
| `cesium-fabric-0.3.20+26.4.1-sources.jar` | 源码包，仅供查看代码 / 调试 | `5b074f59bd351530f087cdf42c86989bb270d1ac695d8e4cd1bd1949aa7b7c5c` |
| `cesium-fabric-0.3.20+26.4.1-release.zip` | 一键发布包（含 jar、源码包、LICENSE、README、USAGE、RELEASE-NOTES、CHANGELOG、SHA256SUMS） | 见 `SHA256SUMS.txt` |

校验方式：
```
sha256sum -c SHA256SUMS.txt
```
Windows 可用 `certutil -hashfile cesium-fabric-0.3.20+26.4.1.jar SHA256` 对照上表。

## 安装

1. 先安装 Fabric Loader 0.20.1+ 与 Java 25。
2. 把 `cesium-fabric-0.3.20+26.4.1.jar` 放进客户端 `.minecraft/mods/` 或服务器 `mods/`。
3. 首次启动自动生成 `config/cesium.json`（默认即可，不需要调）。
4. **把已有世界转成 Cesium**：
   - 单人：世界列表 → 选中世界 →「编辑」→「Cesium 维护」→「Anvil → Cesium」；
   - 专用服务器：默认 `auto_convert=true` 会在启动时自动转换（日志会显示转换进度和 `World conversion finished successfully`）。
5. 详细步骤、拒绝提示处理、导出回原版、卸载、切换压缩格式等，见交付根目录的 **`USAGE.md`**（26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1 共用）。

## 26.4 / 26.4.1 适配内容（本版）

- **适配 Minecraft 26.4.1 / 26.4**：正式目标版本 26.4.1；同一个 jar 同时兼容 26.4.1 与 26.4（两版目标类字节码签名一致，编译基于 26.4.1，依赖范围 `>=26.4 <26.5`）。
- 修复 26.4 相对 26.3 的接口变化：
  - F3 调试屏改为 `DebugScreenEntry` / `DebugGroup` 新体系（旧 `extractLines` 移除）：改为注入 `extractRenderState` 并前置到 `leftPriority`，Cesium 统计仍在左列顶部；
  - `ServerLevel` 构造器参数变化（去掉末尾 `long`/`boolean`）；
  - `PlayerList.removeAll()` 改名 `removeAllForShutdown()`；
  - `Main.forceUpgrade` 第 5 参数由 `RegistryAccess` 改为 `HolderLookup.Provider`；
  - `Screen.extractRenderState` 改为单参 `(GuiGraphicsExtractor)`、`AbstractWidget.visible` 改为 protected（改用 `setVisible()`）；
  - 构建工具链：Fabric Loom 1.20.2（旧 1.20.0-alpha.31 无法解析 26.4 依赖的 `*-mojang` 版本号）。
- **功能与修复/优化内容与 0.3.17+26.3 / 26.2 完全一致**：交付根目录统一的使用说明 `USAGE.md` 与全部修复内容原样继承。
- **实测**：Mixin 静态核对 146 项 0 失败、7 个探针 198 断言 0 失败、26.4.1 官方服务端 9 场景 32/32、26.4 官方服务端实机兼容、26.4.1 真客户端 GUI 验证通过。

## 继承自 26.3 / 26.2 线的最新亮点（0.3.17）

- 新增面向使用者的 **使用说明 `USAGE.md`**（分客户端 / 服务端；现为交付根目录的统一说明，26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1 共用）。
- 转换性能：`AnvilData` 按区域文件缓存「存在性 + 大小」探测（100k 区块 Anvil → Cesium 回导从约 25 s 降到约 8.5 s）。
- 专用服务器拒开改为启动前预检、清楚的一行原因 + 处理办法、退出码 1；压缩失败不把出错单元算作完成。
- 转换 flush 节奏从每 16 条改为每 16,384 条落盘一次（修复百万区块转换在 HDD 上耗时数小时的问题）。
- 客户端进世界预检检查仍在运行的维护任务；压缩数据库改用独占实例 + 路径别名归一；F3 统计移到左列顶部；纯 Fabric Loader 下中英文界面正常。

## 数据与行为承诺

- Anvil → Cesium 转换是「只补不覆盖」，不会覆盖 Cesium 里已有的记录。
- Cesium → Anvil 是镜像导出，但被跳过、原样保留的坏记录不会被删（`*.db.skipped` 清单）。
- 转换取消 / 失败会留下 `.converting` 标记，世界不会以半成品启动；重跑可续上。
- 损坏记录的原始字节会被隔离到 `<库>.corrupt/`，不会直接丢弃。

## 本版更新（0.3.18，R64：C2ME-fabric 兼容 + 版本号升级）

- **版本号升级**：`0.3.20+26.4.1` → `0.3.20+26.4.1`；Minecraft 目标与数据格式不变，jar/sources/release.zip 文件名同步更新。
- **兼容 C2ME-fabric**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json`（`C2MEMixinPlugin` 仅在检测到 C2ME 时启用），在 C2ME chunk-IO rewrite 接管 `IOWorker` 时把 `store`/`loadAsync`/`scanChunk`/`setRawChunkData`/`synchronize` 路由到 Cesium LMDB，并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- **验证**：vanilla Mixin 静态核对 0 失败；7 个无头探针 198 断言 0 失败（适用脚本）；无 C2ME 与同装 C2ME 对应版本构建均通过服务端方块/实体跨重启持久化（0 个 `.mca`）与 `dbverify PASS`。

## 本版更新（0.3.19，R65：C2ME 同装读写与关服刷盘修复）

- **版本号升级**：`0.3.18+26.4.1` → `0.3.20+26.4.1`（内容更新自动升版）；Minecraft 目标与数据格式不变。
- **C2ME 同装写后读修复**：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- **验证**：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 本版更新（0.3.20，R66：数据安全与 C2ME 并发修复）

- **版本号升级**：`0.3.19+26.4.1` → `0.3.20+26.4.1`；Minecraft 目标与数据格式不变。
- **修复内容**：① Cesium → Anvil 导出现在拒绝带 `.converting` 未完成转换标记的 Cesium 源库，避免把未转换完整的子集镜像到原版文件并删去尚未导入的数据；② 普通（无 C2ME）`IOWorker` 区块/POI/实体与玩家背包/统计/进度的 `getValue`/`scan` 读取也会先返回待提交 staged 数据，避免异步提交滞后时回档；③ LMDB map 扩容改为几何增长（至少 +max(resizeStep, 25% map, 4MiB)），修复压缩后小 map 单大批次撞 64 步扩容上限失败；④ C2ME 同装写入改为按区块位置的独立 FIFO 队列，慢序列化 future 不再阻塞同 worker 其它区块，`setRawChunkData(Future)` 不再 `.join()` 阻塞，关闭时封闭新写入并排空全部位置队列再刷盘，已拒绝写入以异常 future 报告而非假成功，`loadAsync` 回调不再在写链线程内联执行；⑤ `C2MEMixinPlugin` 只要求 `c2me-rewrites-chunkio`（不强制外层聚合包 `c2me` id），独立子模块安装同样受保护；⑥ 路径 canonical 解析最近存在祖先以消除未创建子目录的别名双键，`SerializingCursor` 跨线程 close 直接拒绝防读锁泄漏，`Cesium-Async-Save` 线程改为 daemon 防异常关服时 JVM 不退。

## 验证

本发行版在最终 jar 上跑过：
- Mixin 静态字节码核对：20 个 Mixin 共 **146 项检查 0 失败**（26.4.1 与 26.4 两份字节码均通过）。
- 7 个无头回归探针：**198 项断言 0 失败**。
- 专用服务器端到端 9 场景：**32/32 通过**（26.4.1 官方服务端）；26.4 官方服务端实机兼容（auto_convert 转换后启动完成，`dbverify` PASS）。
- 26.4.1 真客户端 GUI：标题页、世界列表（26.4.1）、进入 26.4 Cesium 世界、F3 新调试屏 Cesium 统计、编辑世界「Cesium 维护」、GUI 维护任务转换、拒开页、26.3 世界升级打开、`players.db` 保存、`dbverify` PASS。

- **0.3.18 / R64 C2ME-fabric 兼容验证**：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言 0 失败（适用脚本）；无 C2ME 与同装对应版本 C2ME-fabric 服务端启动、强制加载放置方块/生成实体跨重启读回、全程 0 个 `.mca`、玩家数据与 `dbverify PASS` 全部通过。

- **0.3.19 / R65 C2ME 修复验证**：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值；七版 vanilla Mixin 145/146 项 0 失败、7 探针 198 断言 0 失败、无 C2ME 与同装 C2ME 服务端矩阵 7 版全部通过（0 `.mca`、跨重启读回、dbverify PASS）、staged 探针 11/11。

- **0.3.20 / R66 验证**：vanilla Mixin 145/146 项 0 失败；七版 7 探针 198 断言 0 失败；官方服务端 9 场景各版本全过；无 C2ME 与同装 C2ME 矩阵七版通过；不做 save-all 直接关服刷盘测试通过；staged/跨线程 cursor/大地图扩容/不完整源导出护栏专项测试通过。

## 已知限制

- 明文模式（`disable_compression=true`）转换后首次保存量大，原版 60 秒 watchdog 可能杀掉服务器；需要把 `server.properties` 的 `max-tick-time` 设为 `-1`（或调大）。
- 数据库不使用跨进程文件锁（`MDB_NOLOCK`，上游设定），不要让两个进程同时打开同一个世界（正常会被 `session.lock` 挡住）。
- 维护界面的「压缩数据库」按钮只在开发环境显示（正式安装包不显示）。
- `--recreateRegionFiles` 在 Cesium 世界不支持（会被拒绝并警告）。
- 回到原版需要先做一次「Cesium → Anvil」导出，然后删除 Cesium 库文件并移除模组（详见交付根目录 `USAGE.md`）。

## 许可与来源

- 许可证：LGPL-3.0（jar 内附 `LICENSE_cesium-fabric`）
- 上游：https://github.com/CesiumMC/cesium-fabric
