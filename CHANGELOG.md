# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.24+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.4.1) |
| **26.4** | `0.3.24+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.4) |
| **26.3** | `0.3.24+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.3) |
| **26.2** | `0.3.24+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.2) |
| **26.1.2** | `0.3.24+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.1.2) |
| **26.1.1** | `0.3.24+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.1.1) |
| **26.1** | `0.3.24+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.24+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.24+26.4.1（2026-12-31，R70）

- 版本号由 `0.3.23+26.4.1` 更新为 `0.3.24+26.4.1`（内容更新自动升版）。
- ① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。

## 0.3.24+26.4（2026-12-31，R70）

- 版本号由 `0.3.23+26.4` 更新为 `0.3.24+26.4`（内容更新自动升版）。
- ① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。

## 0.3.24+26.3（2026-12-31，R70）

- 版本号由 `0.3.23+26.3` 更新为 `0.3.24+26.3`（内容更新自动升版）。
- ① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。

## 0.3.24+26.2（2026-12-31，R70）

- 版本号由 `0.3.23+26.2` 更新为 `0.3.24+26.2`（内容更新自动升版）。
- ① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。

## 0.3.24+26.1.2（2026-12-31，R70）

- 版本号由 `0.3.23+26.1.2` 更新为 `0.3.24+26.1.2`（内容更新自动升版）。
- ① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。

## 0.3.24+26.1.1（2026-12-31，R70）

- 版本号由 `0.3.23+26.1.1` 更新为 `0.3.24+26.1.1`（内容更新自动升版）。
- ① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。

## 0.3.24+26.1（2026-12-31，R70）

- 版本号由 `0.3.23+26.1` 更新为 `0.3.24+26.1`（内容更新自动升版）。
- ① Anvil/FileHelper 文件属性判定 fail-closed：转换源改用 readAttributes（仅 NoSuchFileException 视为缺失），访问权限/属性读取失败不再静默当作不存在，跳过记录会写入清单保护原始 Anvil 记录；Anvil 空区域/残留临时文件清理扫描同时捕获 DirectoryIteratorException/UncheckedIOException，不再因目录迭代错误使已完成导出失败；② 跳过记录清单耐久性：写回临时文件改用 FileChannel.force(true) 后再原子移动并对父目录 best-effort fsync，避免掉电后清单缺失导致后续 MIRROR 误删受保护记录；③ 转换标记：markConversionStarted 在写入/force 失败时清理本次新建的孤儿 .converting 标记（保留原本已存在的标记）；④ CesiumConfig：既有文件判断改用 readAttributes，属性读取失败或非普通文件按 unreadable 处理、原文件保持不动，不再因 Files.isRegularFile 静默 false 而用默认配置覆盖用户配置；⑤ 服务端生命周期：MinecraftServer.stopServer 改用 WrapMethod，在 finally 中始终关闭 Cesium-Async-Save 执行器，stopServer 中途抛异常也不再泄漏线程/保存任务；⑥ CLI 拒绝路径：所有 System.exit(1) 分支统一在 exit 后再抛出 IllegalStateException，嵌入 JVM 中 exit 被抑制时不会继续启动半转换/被拒绝世界，转换失败也不会再继续打印成功；⑦ 维护界面：ESC 与 tick 的终态检查一致，失败或跳过记录>0 时停留等待确认，不再绕过确认并以成功关闭界面；⑧ 只读检查环境：databaseHasNoCommittedRecord 的 env.close 失败不再仅 debug 吞掉，改为抛出明确拒绝，避免残留 LMDB 映射导致后续真实打开报 ERROR_USER_MAPPED_FILE。
