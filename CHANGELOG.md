# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.22+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.4.1) |
| **26.4** | `0.3.22+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.4) |
| **26.3** | `0.3.22+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.3) |
| **26.2** | `0.3.22+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.2) |
| **26.1.2** | `0.3.22+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.1.2) |
| **26.1.1** | `0.3.22+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.1.1) |
| **26.1** | `0.3.22+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.22+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.22+26.4.1（2026-12-30，R68）

- 版本号由 `0.3.21+26.4.1` 更新为 `0.3.22+26.4.1`（内容更新自动升版）。
- ① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。

## 0.3.22+26.4（2026-12-30，R68）

- 版本号由 `0.3.21+26.4` 更新为 `0.3.22+26.4`（内容更新自动升版）。
- ① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。

## 0.3.22+26.3（2026-12-30，R68）

- 版本号由 `0.3.21+26.3` 更新为 `0.3.22+26.3`（内容更新自动升版）。
- ① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。

## 0.3.22+26.2（2026-12-30，R68）

- 版本号由 `0.3.21+26.2` 更新为 `0.3.22+26.2`（内容更新自动升版）。
- ① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。

## 0.3.22+26.1.2（2026-12-30，R68）

- 版本号由 `0.3.21+26.1.2` 更新为 `0.3.22+26.1.2`（内容更新自动升版）。
- ① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。

## 0.3.22+26.1.1（2026-12-30，R68）

- 版本号由 `0.3.21+26.1.1` 更新为 `0.3.22+26.1.1`（内容更新自动升版）。
- ① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。

## 0.3.22+26.1（2026-12-30，R68）

- 版本号由 `0.3.21+26.1` 更新为 `0.3.22+26.1`（内容更新自动升版）。
- ① 任务级转换状态隔离：DatabaseConvert 使用独立 ConversionContext（跳过记录计数/清单/MIRROR 保护集），并安装到工作线程与每个并发拷贝线程，两个不同世界的维护任务并发时不再互相污染跳过清单与 MIRROR 保护键；② 跳过记录清单读取/写入失败改为 fail-closed：空/截断或不可读的 .skipped 直接阻止转换/导出，写清单失败使转换失败并保留 .converting 标记（仍容忍单行格式错误以兼容既有行为）；③ getTargetRecordForFill 只把 CorruptDataException 当作缺失，意外 RuntimeException 不再被吞并覆盖目标记录；④ KVDatabase.getStagedValue/scanStaged 在数据库已关闭后不再返回残留 staged 值；⑤ CesiumMod.worldHasCesiumData 忽略仍带 .converting 标记的库并改为流式匹配；openWorldDBExclusive 拒绝在 live/未完成 teardown 实例存在时打开同一文件；⑥ MixinMain 的 auto_convert 世界信息检查失败时明确报错并 exit 1（不再被 Main.main 吞成 exit 0）；⑦ MixinIOWorker 的 database/spec 字段改 volatile 并给读取/扫描补 spec 判空，消除挂载窗口 NPE；⑧ C2ME parseRaw 与普通序列化路径一致地拒绝 NBT 尾部多余字节。
