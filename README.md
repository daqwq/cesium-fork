# Cesium Fork

把原版 Minecraft 的 **Anvil**（`region/`、`poi/`、`entities/` 下的 `.mca` 区域文件）世界存储替换为 **LMDB + zstd** 压缩数据库。

本仓库（`cesium-fork`）是上游 [`CesiumMC/cesium-fabric`](https://github.com/CesiumMC/cesium-fabric) 的 **Minecraft 26.x 持续移植修复分支**：支持 Minecraft **26.1、26.1.1、26.1.2、26.2、26.3、26.4、26.4.1**（Fabric；只装 Fabric Loader 即可，不需要 Fabric API）。在 26.x 移植基础上完成了 60+ 轮审计、修复与实测。

## 支持的 Minecraft 版本与下载

| Minecraft 版本 | 源码分支 | 模组版本 | Release |
|---|---|---|---|
| **26.4.1 / 26.4** | `mc/26.4` | `0.3.29+26.4.1` | [0.3.29+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.4.1) |
| **26.4（初版，保留）** | `mc/26.4` | `0.3.29+26.4` | [0.3.29+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.4) |
| **26.3** | `mc/26.3` | `0.3.29+26.3` | [0.3.29+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.3) |
| **26.2** | `mc/26.2` | `0.3.29+26.2` | [0.3.29+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.2) |
| **26.1.2** | `mc/26.1.2` | `0.3.29+26.1.2` | [0.3.29+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1.2) |
| **26.1.1** | `mc/26.1.1` | `0.3.29+26.1.1` | [0.3.29+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1.1) |
| **26.1** | `mc/26.1` | `0.3.29+26.1` | [0.3.29+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1) |

- 预构建产物都在 GitHub [Releases](https://github.com/daqwq/cesium-fork/releases)：`cesium-fabric-<版本>.jar`（主 jar，客户端与专用服务器通用）、`cesium-fabric-<版本>-sources.jar`（源码包）、`cesium-fabric-<版本>-release.zip`（一键发布包，内含 jar、源码、LICENSE、README、USAGE、RELEASE-NOTES、CHANGELOG 与包内 `SHA256SUMS`）、`SHA256SUMS.txt`。
- **不同 Minecraft 版本的 jar 不能混用**；26.4.1 与 26.4 两个 Release 的 jar 都同时兼容 Minecraft 26.4.1 与 26.4（推荐 26.4.1）。
- **C2ME-fabric**：全部版本自 0.3.18（2026-12-30 R64）起均已支持与 C2ME-fabric 同时使用（C2ME 接管区块 IO 时仍以 Cesium LMDB 为唯一活库，不读写 `.mca`）；0.3.19（R65，2026-12-30）进一步修复同 worker 写后立即读可见性与关闭存储时写入链排空/刷盘。所有版本仍不兼容 moonrise。

## 环境要求

- Minecraft 对应版本（26.1、26.1.1、26.1.2、26.2、26.3、26.4、26.4.1）
- Java 25
- Fabric Loader ≥ 0.20.1
- Fabric API：**不需要**
- 不兼容：moonrise、c2me

## 快速开始

1. 在 Releases 下载与 Minecraft 版本对应的 `cesium-fabric-<版本>.jar`，放入客户端 `.minecraft/mods/` 或服务器 `mods/`。
2. 首次启动自动生成 `config/cesium.json`（默认即可）。
3. 把已有世界转成 Cesium：
   - 单人：世界列表 → 选中世界 → 编辑 →「Cesium 维护」→「Anvil → Cesium」；
   - 专用服务器：默认 `auto_convert=true` 会启动时自动转换（日志出现 `World conversion finished successfully`）；也可用 `--cesiumConvertTo cesium|anvil`。
4. **转换、改配置或升级模组前请先备份世界。**

完整操作、导出回原版、服务器参数、配置项与常见问题见 [USAGE.md](USAGE.md)。各版本详细更新记录见 [CHANGELOG.md](CHANGELOG.md)。

## 从源码构建

需要 JDK 25（Fabric 非混淆版本，无需 mappings）：

```bash
git clone -b mc/26.4 https://github.com/daqwq/cesium-fork.git
cd cesium-fork
./gradlew build        # Windows: gradlew.bat build
# 产物：build/libs/cesium-fabric-0.3.29+26.4.1.jar
```

各版本对应分支：`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`、`mc/26.1.1`、`mc/26.1`（源码分支按版本维护）。首次构建需要联网下载 Minecraft 依赖。

## 仓库结构

- `main`：总说明、[USAGE.md](USAGE.md)、`LICENSE`、统一 [CHANGELOG.md](CHANGELOG.md)、`docs/`（移植与验证记录）。
- `mc/26.4`：对应 Minecraft 版本源码子集（gradle wrapper + src + 配置 + LICENSE + 文档）。
- `mc/26.3`：对应 Minecraft 版本源码子集（gradle wrapper + src + 配置 + LICENSE + 文档）。
- `mc/26.2`：对应 Minecraft 版本源码子集（gradle wrapper + src + 配置 + LICENSE + 文档）。
- `mc/26.1.2`：对应 Minecraft 版本源码子集（gradle wrapper + src + 配置 + LICENSE + 文档）。
- `mc/26.1.1`：对应 Minecraft 版本源码子集（gradle wrapper + src + 配置 + LICENSE + 文档）。
- `mc/26.1`：对应 Minecraft 版本源码子集（gradle wrapper + src + 配置 + LICENSE + 文档）。
- 发布标签：`0.3.29+26.4.1`、`0.3.29+26.4`、`0.3.29+26.3`、`0.3.29+26.2`、`0.3.29+26.1.2`、`0.3.29+26.1.1`、`0.3.29+26.1`。

## 许可与来源

- 许可证：[LGPL-3.0](LICENSE)（原项目版权归原作者所有）。
- 上游：[`CesiumMC/cesium-fabric`](https://github.com/CesiumMC/cesium-fabric)，作者 JellySquid、Yamayaki。
- 本 fork 维护：daqwq；在 Minecraft 26.1、26.1.1、26.1.2、26.2、26.3、26.4、26.4.1 上完成移植、修复与实测。
- Cesium 为高度实验性存储模组：**任何转换、改配置或换模组版本前请先备份世界。**
