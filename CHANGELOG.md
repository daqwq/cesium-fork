# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.29+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.4.1) |
| **26.4** | `0.3.29+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.4) |
| **26.3** | `0.3.29+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.3) |
| **26.2** | `0.3.29+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.2) |
| **26.1.2** | `0.3.29+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1.2) |
| **26.1.1** | `0.3.29+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1.1) |
| **26.1** | `0.3.29+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.29+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.29+26.4.1（2027-01-01，R75）

- 版本号由 `0.3.28+26.4.1` 更新为 `0.3.29+26.4.1`（内容更新自动升版）。
- ① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。

## 0.3.29+26.4（2027-01-01，R75）

- 版本号由 `0.3.28+26.4` 更新为 `0.3.29+26.4`（内容更新自动升版）。
- ① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。

## 0.3.29+26.3（2027-01-01，R75）

- 版本号由 `0.3.28+26.3` 更新为 `0.3.29+26.3`（内容更新自动升版）。
- ① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。

## 0.3.29+26.2（2027-01-01，R75）

- 版本号由 `0.3.28+26.2` 更新为 `0.3.29+26.2`（内容更新自动升版）。
- ① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。

## 0.3.29+26.1.2（2027-01-01，R75）

- 版本号由 `0.3.28+26.1.2` 更新为 `0.3.29+26.1.2`（内容更新自动升版）。
- ① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。

## 0.3.29+26.1.1（2027-01-01，R75）

- 版本号由 `0.3.28+26.1.1` 更新为 `0.3.29+26.1.1`（内容更新自动升版）。
- ① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。

## 0.3.29+26.1（2027-01-01，R75）

- 版本号由 `0.3.28+26.1` 更新为 `0.3.29+26.1`（内容更新自动升版）。
- ① 转换完成标记快照（中）：DatabaseConvert.finishConversion 改为依据阶段快照 completedCleanly（副本体返回且目标关闭/清单清理均无失败），不再重读 cancelled()（取消在目标数据库关闭提交或清单持久化期间到达时，已完整复制并提交的数据库不再残留 .converting 标记，避免下次被 IN_PROGRESS 拒绝、续转时走整库 FILL_MISSING 复活游戏中已删除的记录）；② 专用服务器预检 fail-closed（中低）：MixinMain.cesium$refuseUnopenableWorld 提前捕获严格守卫抛出的 UncheckedIOException / IllegalStateException 并记录 error、exit 1 拒绝启动（原 catch-all 当作“无法判定→继续”，随后服务器线程重抛同一错误变成 crash report 且退出码 0）；③ 世界数据检测跟随符号链接（低中）：worldHasCesiumData 的 Files.walk 加 FileVisitOption.FOLLOW_LINKS（symlink 的 dimensions 根、命名空间或维度目录不再被不跟随链接的 walk 枚举为空；避免空 players.db + 残留 .dat 被误拒，以及 isBackupNewerThanDatabase 误判未转换而接受旧 .dat_old 备份复活玩家数据；链接环等异常按原 catch 保守返回 true）；④ 失败复制不计入进度（低）：DatabaseConvert.copyBetween 的 whenComplete 只在 throwable == null 时递增 currentElement，失败仍由 join() 向上传播（失败界面不再比实际成功数多报 1）；⑤ 删除标记/清单后父目录 fsync（中低）：CesiumMod.markConversionFinished 与 DatabaseConvert.writeSkippedManifest 空清单删除路径在 deleteIfExists 返回 true 后 best-effort force(true) 父目录（掉电不复活 .converting/.skipped 旧状态）；⑥ 游标 LMDB 错误分类（低）：SerializingCursor 构造器 cursor.first() 与 next() 的 cursor.key()/cursor.next() LMDB 层失败统一包装为 CorruptDataException，rawKey == null 也在异常消息路径安全处理（不再抛裸 LmdbException/空键 NPE）。
