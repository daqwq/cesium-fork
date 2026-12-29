# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.17+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.4.1) |
| **26.4** | `0.3.17+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.4) |
| **26.3** | `0.3.17+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.3) |
| **26.2** | `0.3.17+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.2) |
| **26.1.2** | `0.3.17+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.1.2) |
| **26.1.1** | `0.3.17+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.1.1) |
| **26.1** | `0.3.17+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.17+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.17+26.4.1（2026-12-29，R58）

- 正式目标版本为 **Minecraft 26.4.1**（编译目标 26.4.1，`fabric.mod.json` 依赖 `minecraft >=26.4 <26.5`）；**同一个 jar 同时兼容 Minecraft 26.4 与 26.4.1**，两版均已实机验证。
- 适配 Minecraft 26.4 / 26.4.1（无混淆版本；Fabric Loader ≥ 0.20.1、Java 25、不需要 Fabric API）。
- 26.4 接口变化修复：
  - F3 调试屏改为 DebugScreenEntry / DebugGroup 新体系（旧 `extractLines` 已不存在）：改为在 `DebugScreenOverlay.extractRenderState` 中向左侧优先组 `leftPriority`（`DebugGroupContents`）前置 Cesium 统计行（MixinExtras `@Local`），仍显示在左列顶部。
  - `ServerLevel` 构造器去掉了末尾的 `long`/`boolean` 参数；`MixinServerLevel` 的 `@Inject` 处理器签名同步更新。
  - `MinecraftServer.stopServer` 中的 `PlayerList.removeAll()` 改名为 `removeAllForShutdown()`；玩家库关闭注入点同步更新。
  - `Main.forceUpgrade` 的第 5 个参数由 `RegistryAccess` 改为 `HolderLookup.Provider`；`@WrapOperation` 目标与处理器同步更新。
  - `Screen.extractRenderState` 改为单参 `(GuiGraphicsExtractor)`（`CesiumTasksScreen` / `CesiumWorkScreen` 同步）；`AbstractWidget.visible` 变为 protected（改用 `setVisible()`）。
- 构建：Fabric Loom 升级到 1.20.2（旧 1.20.0-alpha.31 无法解析 26.4 的 `*-mojang` 库版本）；编译目标 Minecraft 26.4.1，`fabric.mod.json` 依赖声明 `minecraft >=26.4 <26.5`。
- 验证：Mixin 静态核对 146 项 0 失败（26.4.1 与 26.4 两份字节码）；7 个无头探针 198 断言 0 失败；26.4.1 官方服务端 9 场景 32/32；26.4 官方服务端实机兼容（auto_convert、启动、dbverify PASS）；26.4.1 真客户端 GUI 验证通过（26.4 世界进入、F3 新调试屏 Cesium 统计、编辑世界维护菜单、GUI 转换任务、中英文拒开页、26.3 世界升级打开、players.db 保存、dbverify PASS）。

## 0.3.17+26.4（2026-12-29，R58，初版）

- 适配 Minecraft 26.4 / 26.4.1（无混淆版本；Fabric Loader ≥ 0.20.1、Java 25、不需要 Fabric API；**同一个 jar 同时兼容 26.4 与 26.4.1**，两版目标类字节码签名一致）。
- 26.4 接口变化修复：
  - F3 调试屏改为 DebugScreenEntry / DebugGroup 新体系（旧 `extractLines` 已不存在）：改为在 `DebugScreenOverlay.extractRenderState` 中向左侧优先组 `leftPriority`（`DebugGroupContents`）前置 Cesium 统计行（MixinExtras `@Local`），仍显示在左列顶部。
  - `ServerLevel` 构造器去掉了末尾的 `long`/`boolean` 参数；`MixinServerLevel` 的 `@Inject` 处理器签名同步更新。
  - `MinecraftServer.stopServer` 中的 `PlayerList.removeAll()` 改名为 `removeAllForShutdown()`；玩家库关闭注入点同步更新。
  - `Main.forceUpgrade` 的第 5 个参数由 `RegistryAccess` 改为 `HolderLookup.Provider`；`@WrapOperation` 目标与处理器同步更新。
  - `Screen.extractRenderState` 改为单参 `(GuiGraphicsExtractor)`（`CesiumTasksScreen` / `CesiumWorkScreen` 同步）；`AbstractWidget.visible` 变为 protected（改用 `setVisible()`）。
- 构建：Fabric Loom 升级到 1.20.2（旧 1.20.0-alpha.31 无法解析 26.4 的 `*-mojang` 库版本）；编译目标 Minecraft 26.4.1，`fabric.mod.json` 依赖声明 `minecraft >=26.4 <26.5`。
- 验证：Mixin 静态核对 146 项 0 失败（26.4.1 与 26.4 两份字节码）；7 个无头探针 198 断言 0 失败；26.4.1 官方服务端 9 场景 32/32；26.4 官方服务端实机兼容（auto_convert、启动、dbverify PASS）；26.4.1 真客户端 GUI 验证通过（26.4 世界进入、F3 新调试屏 Cesium 统计、编辑世界维护菜单、GUI 转换任务、中英文拒开页、26.3 世界升级打开、players.db 保存、dbverify PASS）。
- 说明：本 `0.3.17+26.4` 为 26.4 线初版构建并保留；其版号更新版为 `26.4.1/` 目录的 `0.3.17+26.4.1`（源码逻辑与字节码一致，仅版号元数据更新并正式以 26.4.1 为目标）。

## 0.3.17+26.3（2026-12-27，R57）

- 适配 Minecraft 26.3（无混淆版本；Fabric Loader ≥ 0.20.1、Java 25、不需要 Fabric API）。
- 修复 26.3 接口变化导致的三处运行期问题：
  - F3 调试屏：`DebugScreenOverlay.extractLines` 新增 GUI 宽度参数（4 参签名），`MixinDebugScreenOverlay` 同步为新签名，Cesium 统计继续显示在左列顶部。
  - Anvil 区域文件：`RegionFileStorage.getRegionFile(ChunkPos)` 变为 `getRegionFile(ChunkPos, boolean createIfMissing)`，`RegionFileStorageMixin` 按新签名更新（读/删传 false 不建空 `.mca`，写传 true 按需创建）。
  - 区块存储：26.3 的 `ChunkMap` 构造器移除了 26.2 的 `Supplier<SavedDataStorage>` 参数，`MixinChunkMap` 注入处理器签名同步更新（否则世界加载时 Mixin 以 `Invalid descriptor` 失败）。
- 其余 Mixin 注入点经 26.3 字节码静态核对全部一致；行为与 0.3.17+26.2 相同。
- 验证：Mixin 静态核对 145 项 0 失败；7 个无头探针 198 断言 0 失败；专用服务器 9 场景 32/32；26.3 真客户端 GUI 验证通过（详细见 `../docs/R57-PORT-263.md`）。

## 0.3.17+26.2（2026-12-27，R55）

- 新增面向使用者的使用说明 `USAGE.md`（分客户端 / 服务端）。
- 修正专用服务器拒绝启动时的提示措辞：`--cesiumConvertTo` 实际是「启动阶段先转换、然后继续正常启动服务器」，不是「不启动服务器的情况下转换」。

## 0.3.17+26.1.2（2026-12-29，R59）

- 适配 Minecraft 26.1.2（2026-04-09 发布；无混淆版本；Fabric Loader ≥ 0.20.1、Java 25、不需要 Fabric API；`fabric.mod.json` 依赖 `minecraft 26.1.2`）。
- 以 26.2 线 `0.3.17+26.2`（提交 `906c14b`）为源码基线（同一套 0.3.17 移植修复版，含 60+ 轮审计/修复/实测），仅将构建目标改为 Minecraft 26.1.2、版号改为 `0.3.17+26.1.2`（分支 `mc/26.1.2`，提交 `3a9734c`）；26.1.2 与 26.2 在本模组涉及的存储、玩家与界面接口上一致，源码无需修改即可编译通过。
- 兼容性核对：26.2 源码 vs 26.1.2 客户端字节码的 Mixin 静态核对 20 个 Mixin 145 项 0 失败；26.2 源码 vs 26.3/26.4 的差异不适用于 26.1.2（26.1.2 与 26.2 同为旧版 `getRegionFile(ChunkPos)` 1 参等接口）。
- 验证：7 个无头回归探针 198 断言 0 失败（26.1.2 classpath，R59）；26.1.2 官方服务端 9 场景 32/32；26.1.2 真客户端 GUI 验证通过（26.1.2 世界进入、编辑世界维护菜单、GUI 转换任务、F3 统计、拒开页、players.db 保存、dbverify PASS）。
- 注意：26.1.2 的 `ChunkPos` 静态初始化会访问 `BuiltInRegistries`（需要原版 `Bootstrap.bootStrap()` 先行）；无头探针 harness 已用 `e2e/r59/R59BootstrapMain.java` 处理，正常游戏/服务端启动由原版初始化流程完成，不是模组缺陷。

## 0.3.17+26.1.1（2026-12-29，R61）

- 适配 Minecraft 26.1.1（2026-04-01 发布；无混淆版本；Fabric Loader ≥ 0.20.1、Java 25、不需要 Fabric API；`fabric.mod.json` 依赖 `minecraft 26.1.1`）。
- 以 26.1.2 线 `0.3.17+26.1.2`（`cesium-26.1.2`，提交 `3a9734c`；其基线为 26.2 线 `0.3.17+26.2` / `906c14b`）为源码基线；仅将构建目标改为 Minecraft 26.1.1、版号改为 `0.3.17+26.1.1`（`cesium-26.1.1`，分支 `mc/26.1.1`，提交 `29ca77f`）；26.1.1 与 26.1.2 接口一致，源码无需修改即可编译通过。
- 兼容性核对：26.1.2 源码 vs 26.1.1 客户端字节码的 Mixin 静态核对 20 个 Mixin 145 项 0 失败（26.1.1 与 26.1.2 同为 `RegionFileStorage.getRegionFile(ChunkPos)` 1 参等旧版接口）。
- 验证：7 个无头回归探针 198 断言 0 失败（26.1.1 classpath，R61）；26.1.1 官方服务端 9 场景 32/32；26.1.1 真客户端 GUI 验证通过（26.1.1 世界进入、编辑世界维护菜单、GUI 转换任务、F3 统计、拒开页、players.db 保存、dbverify PASS）。
- 注意：26.1.1 的 `ChunkPos` 静态初始化会访问 `BuiltInRegistries`（需要原版 `Bootstrap.bootStrap()` 先行）；无头探针 harness 已用 `e2e/r61/R61BootstrapMain.java` 处理，正常游戏/服务端启动由原版初始化流程完成，不是模组缺陷。

## 0.3.17+26.1（2026-12-29 R62；2026-12-30 R63 兼容 C2ME-fabric）

- 适配 Minecraft 26.1（2026-03-24 发布；无混淆版本；Fabric Loader ≥ 0.20.1、Java 25、不需要 Fabric API；`fabric.mod.json` 依赖 `minecraft 26.1`）。
- 以 26.1.1 线 `0.3.17+26.1.1`（`cesium-26.1.1`，提交 `29ca77f`；其基线为 26.1.2 线 `0.3.17+26.1.2` / `3a9734c`，再往前为 26.2 线 `906c14b`）为源码基线；构建目标改为 Minecraft 26.1、版号改为 `0.3.17+26.1`（`cesium-26.1`，分支 `mc/26.1`，HEAD `1302638` = R62 端口提交 `3e911a3` + R63 C2ME 兼容提交 `1302638`）。
- 兼容性核对：26.1.1 源码 vs 26.1 客户端字节码的 Mixin 静态核对 20 个 Mixin 145 项 0 失败（26.1 与 26.1.1 同为 `RegionFileStorage.getRegionFile(ChunkPos)` 1 参等旧版接口）。
- **R63（2026-12-30）兼容 C2ME-fabric**：移除 `fabric.mod.json` 中的 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` + `C2MEMixinPlugin`（仅在检测到 `c2me` / `c2me-rewrites-chunkio` 时启用，无 C2ME 时行为不变）。C2ME 的 chunk-IO rewrite 接管 `IOWorker` 时，`MixinC2MEStorageVanillaInterface` 将其 `store`/`loadAsync`/`scanChunk`/`setRawChunkData`/`synchronize` 全部路由到 Cesium LMDB，并停止 C2ME 的闲置原版 `RegionFileStorage` 后端；不再读写 `.mca`。实测 C2ME 0.3.7-alpha（dev/26.1.0 分支构建）与 0.4.0-beta.1.0 可同时加载，9 场景 32/32、方块/实体跨重启持久化、实验 raw chunk serializer、真客户端 GUI 与 dbverify 全部通过。
- 验证：7 个无头回归探针 198 断言 0 失败（26.1 classpath，R62/R63）；26.1 官方服务端 9 场景 32/32（无 C2ME 与同装 C2ME 复跑均通过）；26.1 真客户端 GUI 验证通过（26.1 世界进入、编辑世界维护菜单、GUI 转换任务、F3 统计、拒开页、players.db 保存、dbverify PASS；同装 C2ME 复测进入文件系统无 `.mca` 的世界并保存通过）。
- 注意：26.1 的 `ChunkPos` 静态初始化会访问 `BuiltInRegistries`（需要原版 `Bootstrap.bootStrap()` 先行）；无头探针 harness 已用 `e2e/r62/R62BootstrapMain.java` 处理，正常游戏/服务端启动由原版初始化流程完成，不是模组缺陷。
