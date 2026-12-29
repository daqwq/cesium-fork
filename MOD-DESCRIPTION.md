# Cesium — Minecraft 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1 世界存储（LMDB + zstd，Fabric）

## 一、模组简介

Cesium 把原版 Minecraft 的 **Anvil**（`region/`、`poi/`、`entities/` 下的 `.mca` 区域文件）世界存储，换成 **LMDB + zstd** 压缩数据库：

- 每个维度一个库文件：`<世界>/dimensions/<命名空间>/<路径>/chunks.db`（明文模式为 `chunks.uncompressed.db`）
- 玩家数据一个库文件：`<世界>/players/players.db`
- **不改玩法**：没有新方块、物品、实体或网络内容，只替换存储层
- **客户端 / 专用服务器同一个 jar**：只需 Fabric Loader，**不需要 Fabric API**

本发行版是上游 [`CesiumMC/cesium-fabric`](https://github.com/CesiumMC/cesium-fabric) 的 Minecraft 26.x 持续移植修复版（上游最新代码停在 1.21.x），支持 Minecraft **26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1**；各版本功能一致，**不同 Minecraft 版本的 jar 不能混用**。

主要特性：

- **双向转换**：Anvil → Cesium 只补不覆盖；Cesium → Anvil 为镜像导出，并保护被跳过的坏记录（`*.db.skipped`）
- **数据安全护栏**：未转换、转换未完成（`.converting`）、压缩格式不匹配或正在维护的世界会被拒绝打开并说明处理办法；损坏记录原始字节隔离到 `*.db.corrupt/`
- **F3 统计**：在 `config/cesium.json` 开启 `show_debug_info` 后，按 F3 在左列顶部显示 LMDB 等级统计（条目数 / 深度 / 页数）

## 二、支持的 Minecraft 版本与下载

| Minecraft 版本 | 模组版本 | 主 jar（放进 `mods/`） | 主 jar SHA-256 | 备注 |
|---|---|---|---|---|
| **26.4 / 26.4.1** | `0.3.17+26.4.1` | `cesium-fabric-0.3.17+26.4.1.jar` | `f5ed69409842a0e936f16e58f26018bb8151565e1a53217f7427b587314645a1` | **最新** |
| **26.4** | `0.3.17+26.4` | `cesium-fabric-0.3.17+26.4.jar` | `7c19ebf82e64b6d92c5cc1b3ca286a03eddb9b4a68029cd85f44b13aa77d7b3b` | 初版（兼容 26.4.1） |
| **26.3** | `0.3.17+26.3` | `cesium-fabric-0.3.17+26.3.jar` | `51966db012140b23a1477b239ca6e3c9f118405513a99a458c2ae7968dc3336f` |  |
| **26.2** | `0.3.17+26.2` | `cesium-fabric-0.3.17+26.2.jar` | `9d0a56bebf1e1f5e16f82c3de043c067a8f7592855d398a1f852a731379761f5` | 最终版 |
| **26.1.2** | `0.3.17+26.1.2` | `cesium-fabric-0.3.17+26.1.2.jar` | `ef557d8412ce9ce404c5e23418e014649633bb65e8d3ee806a55fe3abe429dd0` |  |

> 26.4 与 26.4.1 两版 jar 逻辑一致，均同时兼容 Minecraft 26.4 与 26.4.1；推荐使用最新的 `0.3.17+26.4.1`，`0.3.17+26.4` 作为初版保留。

校验：下载后请核对主 jar 的 SHA-256（见上表）；Windows 可用 `certutil -hashfile <jar 文件名> SHA256`；如拿到完整发布包，可在解压目录执行 `sha256sum -c SHA256SUMS.txt`。

**转换 / 切换配置 / 升级模组前请先备份世界。**

## 三、安装要求

| 项目 | 要求 |
|---|---|
| Minecraft | 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1（使用与游戏版本对应的 jar） |
| Fabric Loader | ≥ 0.20.1 |
| Java | 25 |
| Fabric API | **不需要**（不装也能用） |
| 不兼容 | moonrise、c2me（不要同时装） |

- 把对应版本的 `cesium-fabric-*.jar` 放进客户端 `.minecraft/mods/` 或服务器 `<服务器目录>/mods/`
- 首次启动会自动生成 `config/cesium.json`（默认即可，不需要调）
- 界面语言随游戏语言（内置简体中文 / English）

## 四、使用方法

### 1. 客户端（单人游戏）

1. **备份世界**：世界列表 → 选中世界 →「编辑」→「进行备份」（或关闭游戏后直接复制 `saves/<世界名>` 文件夹）。
2. 进入「单人游戏」列表 → 选中世界 →「编辑」→ 点击 **「Cesium 维护」** → 点击 **「Anvil → Cesium」**。
3. 等待进度屏完成（可随时取消），自动回到世界列表后进入世界即可；已转换的世界以后直接进入。

- Anvil → Cesium 是**只补不覆盖**：Cesium 库里已有的记录不会被 Anvil 覆盖；转换后原来的 Anvil 文件保留不动。
- 大世界建议放在 SSD 上转换；转换期间不要同时用其他进程/客户端打开同一个世界。
- **F3 调试信息**：编辑 `config/cesium.json`，把 `show_debug_info` 的 `"value"` 改为 `true`，重启后按 **F3**，左列顶部会显示「Cesium 等级统计 / Cesium level stats」（`ms_depth` / `ms_branch_pages` / `ms_leaf_pages` / `ms_entries`）。

### 2. 专用服务器

- 把对应版本的 jar 放进 `<服务器目录>/mods/`。
- **`auto_convert` 默认 `true`**：启动时如果世界仍是原版 Anvil 格式，会先自动转换成 Cesium 再启动（日志出现 `World conversion finished successfully`）；已转换的世界不会重复转换。
- 关闭自动转换：把 `config/cesium.json` 里 `auto_convert` 的 `"value"` 改为 `false`；此时未转换的世界会**拒绝启动**（日志 `Refusing to start the server: ...`，退出码 1）。
- 启动参数（写在 `-jar` / 主类之后）：
  - `--cesiumConvertTo cesium`：启动时先把 Anvil 转为 Cesium（已转换则补齐缺失记录），完成后继续正常启动服务器
  - `--cesiumConvertTo anvil`：启动时把 Cesium 库镜像导出到 Anvil 文件（Cesium 库保留、仍是活库），完成后继续正常启动服务器
  - `--forceUpgrade`：在 Cesium 世界上可用（对库里的记录做数据升级）
  - `--recreateRegionFiles`：在 Cesium 世界上不支持，会被明确拒绝（退出码 1）；需要重建请先导出回 Anvil

### 3. 导出回原版 / 卸载

1. 在维护界面（或启动时用 `--cesiumConvertTo anvil`）做一次「Cesium → Anvil」导出。
2. 关闭游戏 / 停服。
3. 删除各维度目录里的 `chunks.db`（或 `chunks.uncompressed.db`）以及 `players/players.db`。
4. 移除 `mods/` 里的 Cesium jar，然后启动游戏。

> 只删库但保留模组会被「未转换」护栏拒绝打开，所以必须同时移除模组。

### 4. 配置项 `config/cesium.json`

每个字段是 `{"value": …, "comment": "…"}`，只改 `value`，改完重启生效；不确定时保持默认即可。

| 字段 | 默认 | 说明 |
|---|---|---|
| `log_map_grows` | `false` | 数据库扩容时输出日志（排障用） |
| `show_debug_info` | `false` | 客户端按 F3 显示 Cesium 统计 |
| `zstd_compression_level` | `8` | zstd 级别 1–22；越低越快、压缩率越低，越高越省空间、写入越慢 |
| `zstd_use_dictionary` | `true` | 使用内置字典提升压缩率 |
| `disable_compression` | `false` | 危险：关闭压缩，改用 `*.uncompressed.db`（切换前先备份并按「常见问题」处理） |
| `force_save_after_tick` | `false` | 危险：每个 tick 强制保存全部数据，明显降低性能（排障用） |
| `auto_convert` | `true` | 专用服务器启动时自动 Anvil → Cesium |

## 五、常见问题

**会丢数据吗？**
设计上不会：Anvil → Cesium 只补不覆盖；Cesium → Anvil 导出不会删除被跳过的坏记录；转换失败/取消会保留标记，世界不会以半成品启动。但**转换、改配置、换模组版本前请先备份世界**。

**打开世界时被拒绝怎么办？**
按提示处理：未转换 → 做一次「Anvil → Cesium」；转换未完成（`.converting` 标记）→ 重新执行转换续上；压缩格式不匹配 → 恢复 `disable_compression` 的原值；有维护任务在运行 → 等结束或先在维护界面取消。

**需要 Fabric API 吗？**
不需要，只装 Fabric Loader 即可（界面中英文都正常）。

**怎么确认转换成功？**
日志出现 `World conversion finished successfully`；开启 `show_debug_info` 后按 F3 可看到条目数。

**升级模组或切换 Minecraft 版本要重新转换吗？**
同一 Minecraft 版本内换新 jar 不需要重新转换；跨 Minecraft 版本打开旧世界时，游戏会按原版机制做一次数据升级（DataFixer），大世界可能较慢，建议提前备份。**不同 Minecraft 版本的 jar 不能混用。**

**能装 moonrise / c2me 吗？**
不能，模组已声明不兼容。

## 六、已知限制

- 明文模式（`disable_compression=true`）转换后首次保存量大，可能触发原版 60 秒 watchdog；把 `server.properties` 的 `max-tick-time` 设为 `-1`（或调大）。
- 数据库不使用跨进程文件锁（`MDB_NOLOCK`，上游设定），不要让两个进程同时打开同一个世界（正常会被 `session.lock` 挡住）。
- 维护界面的「压缩数据库」按钮只在开发环境显示，正式安装包不显示。
- 维护界面的「取消」只在单元边界生效。
- `--recreateRegionFiles` 在 Cesium 世界无效（会被拒绝并警告）。
- 「Cesium → Anvil」导出后 Cesium 库仍是活库；要彻底回到原版需导出 → 删库 → 移除模组。

## 七、许可与来源

- 许可证：LGPL-3.0（jar 内附 `LICENSE_cesium-fabric`）
- 上游：https://github.com/CesiumMC/cesium-fabric
- 上游声明本项目为高度实验性；**任何转换、改配置、换模组版本前请先备份世界。**
