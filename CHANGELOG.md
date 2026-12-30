# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.18+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.4.1) |
| **26.4** | `0.3.18+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.4) |
| **26.3** | `0.3.18+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.3) |
| **26.2** | `0.3.18+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.2) |
| **26.1.2** | `0.3.18+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.1.2) |
| **26.1.1** | `0.3.18+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.1.1) |
| **26.1** | `0.3.18+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.18+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.18+26.4.1（2026-12-30，R64）

- 版本号由 `0.3.17+26.4.1` 更新为 `0.3.18+26.4.1`（内容更新自动升版）。
- **C2ME-fabric 兼容**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` / `C2MEMixinPlugin`，C2ME chunk-IO rewrite 接管 `IOWorker` 时读写仍路由到 Cesium LMDB 并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- 验证：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言（适用脚本）；无 C2ME 与同装 C2ME 服务端方块/实体跨重启持久化、0 `.mca`、dbverify PASS。

## 0.3.18+26.4（2026-12-30，R64）

- 版本号由 `0.3.17+26.4` 更新为 `0.3.18+26.4`（内容更新自动升版）。
- **C2ME-fabric 兼容**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` / `C2MEMixinPlugin`，C2ME chunk-IO rewrite 接管 `IOWorker` 时读写仍路由到 Cesium LMDB 并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- 验证：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言（适用脚本）；无 C2ME 与同装 C2ME 服务端方块/实体跨重启持久化、0 `.mca`、dbverify PASS。

## 0.3.18+26.3（2026-12-30，R64）

- 版本号由 `0.3.17+26.3` 更新为 `0.3.18+26.3`（内容更新自动升版）。
- **C2ME-fabric 兼容**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` / `C2MEMixinPlugin`，C2ME chunk-IO rewrite 接管 `IOWorker` 时读写仍路由到 Cesium LMDB 并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- 验证：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言（适用脚本）；无 C2ME 与同装 C2ME 服务端方块/实体跨重启持久化、0 `.mca`、dbverify PASS。

## 0.3.18+26.2（2026-12-30，R64）

- 版本号由 `0.3.17+26.2` 更新为 `0.3.18+26.2`（内容更新自动升版）。
- **C2ME-fabric 兼容**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` / `C2MEMixinPlugin`，C2ME chunk-IO rewrite 接管 `IOWorker` 时读写仍路由到 Cesium LMDB 并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- 验证：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言（适用脚本）；无 C2ME 与同装 C2ME 服务端方块/实体跨重启持久化、0 `.mca`、dbverify PASS。

## 0.3.18+26.1.2（2026-12-30，R64）

- 版本号由 `0.3.17+26.1.2` 更新为 `0.3.18+26.1.2`（内容更新自动升版）。
- **C2ME-fabric 兼容**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` / `C2MEMixinPlugin`，C2ME chunk-IO rewrite 接管 `IOWorker` 时读写仍路由到 Cesium LMDB 并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- 验证：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言（适用脚本）；无 C2ME 与同装 C2ME 服务端方块/实体跨重启持久化、0 `.mca`、dbverify PASS。

## 0.3.18+26.1.1（2026-12-30，R64）

- 版本号由 `0.3.17+26.1.1` 更新为 `0.3.18+26.1.1`（内容更新自动升版）。
- **C2ME-fabric 兼容**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` / `C2MEMixinPlugin`，C2ME chunk-IO rewrite 接管 `IOWorker` 时读写仍路由到 Cesium LMDB 并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- 验证：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言（适用脚本）；无 C2ME 与同装 C2ME 服务端方块/实体跨重启持久化、0 `.mca`、dbverify PASS。

## 0.3.18+26.1（2026-12-30，R64）

- 版本号由 `0.3.17+26.1` 更新为 `0.3.18+26.1`（内容更新自动升版）。
- **C2ME-fabric 兼容**：`fabric.mod.json` 移除 `breaks: c2me`；新增可选兼容层 `cesium-c2me.mixins.json` / `C2MEMixinPlugin`，C2ME chunk-IO rewrite 接管 `IOWorker` 时读写仍路由到 Cesium LMDB 并关闭 C2ME 闲置原版 RegionFileStorage 后端，不读写 `.mca`。
- 验证：vanilla Mixin 静态核对 0 失败；7 无头探针 198 断言（适用脚本）；无 C2ME 与同装 C2ME 服务端方块/实体跨重启持久化、0 `.mca`、dbverify PASS。
