# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.19+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.4.1) |
| **26.4** | `0.3.19+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.4) |
| **26.3** | `0.3.19+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.3) |
| **26.2** | `0.3.19+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.2) |
| **26.1.2** | `0.3.19+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.1.2) |
| **26.1.1** | `0.3.19+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.1.1) |
| **26.1** | `0.3.19+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.19+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.19+26.4.1（2026-12-30，R65）

- 版本号由 `0.3.18+26.4.1` 更新为 `0.3.19+26.4.1`（内容更新自动升版）。
- C2ME 兼容层：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- 验证：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 0.3.19+26.4（2026-12-30，R65）

- 版本号由 `0.3.18+26.4` 更新为 `0.3.19+26.4`（内容更新自动升版）。
- C2ME 兼容层：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- 验证：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 0.3.19+26.3（2026-12-30，R65）

- 版本号由 `0.3.18+26.3` 更新为 `0.3.19+26.3`（内容更新自动升版）。
- C2ME 兼容层：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- 验证：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 0.3.19+26.2（2026-12-30，R65）

- 版本号由 `0.3.18+26.2` 更新为 `0.3.19+26.2`（内容更新自动升版）。
- C2ME 兼容层：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- 验证：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 0.3.19+26.1.2（2026-12-30，R65）

- 版本号由 `0.3.18+26.1.2` 更新为 `0.3.19+26.1.2`（内容更新自动升版）。
- C2ME 兼容层：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- 验证：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 0.3.19+26.1.1（2026-12-30，R65）

- 版本号由 `0.3.18+26.1.1` 更新为 `0.3.19+26.1.1`（内容更新自动升版）。
- C2ME 兼容层：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- 验证：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。

## 0.3.19+26.1（2026-12-30，R65）

- 版本号由 `0.3.18+26.1` 更新为 `0.3.19+26.1`（内容更新自动升版）。
- C2ME 兼容层：C2ME 兼容层修复：① 同一 worker 内写入后、尚未 flush 前的 `loadAsync`/`scanChunk` 现在读取 KVDatabase 的 staged 值（含提交中的 snapshot），写后立即读不再可能拿到旧值；尚未 staging 的写入登记 in-flight 读缓存，读到就绪或失败后回退已提交值。② 关闭 `C2MEStorageVanillaInterface` 时先排空 Cesium 写入链并 `flushChanges()`，避免 C2ME 自身 close 不等待队列导致关服丢最后写入。③ C2ME 原版后端只在 database 与 spec 均挂载后才关闭，避免挂载窗口落到已关闭后端。
- 验证：vanilla Mixin 145/146 项 0 失败；7 探针 198 断言 0 失败；无 C2ME 与同装 C2ME 服务端矩阵 7 版全过（0 `.mca`、跨重启读回、dbverify PASS）；staged 探针 11/11。
