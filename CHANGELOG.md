# Changelog / 更新日志

Cesium Fork 各版本与仓库的主要更新记录（最新在前）。安装与使用见 [USAGE.md](USAGE.md)，预构建文件见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)。

## 版本索引

| Minecraft | 模组版本 | Release |
|---|---|---|
| **26.4.1** | `0.3.23+26.4.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.4.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.4.1) |
| **26.4** | `0.3.23+26.4` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.4](https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.4) |
| **26.3** | `0.3.23+26.3` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.3](https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.3) |
| **26.2** | `0.3.23+26.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.2) |
| **26.1.2** | `0.3.23+26.1.2` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.1.2](https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.1.2) |
| **26.1.1** | `0.3.23+26.1.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.1.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.1.1) |
| **26.1** | `0.3.23+26.1` | [https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.1](https://github.com/daqwq/cesium-fork/releases/tag/0.3.23+26.1) |

## 仓库维护记录

### 2026-12-29 — 首次发布到 GitHub

- 公开 `daqwq/cesium-fork`：`main` 分支（README / USAGE / LICENSE / CHANGELOG / `docs/` 移植记录）与 4 个源码分支（`mc/26.4`、`mc/26.3`、`mc/26.2`、`mc/26.1.2`）。
- 发布 5 个版本标签与 GitHub Releases：`0.3.17+26.4.1`、`0.3.17+26.4`、`0.3.17+26.3`、`0.3.17+26.2`、`0.3.17+26.1.2`；每个 Release 附主 jar、`-sources.jar`、`-release.zip` 与 `SHA256SUMS.txt`。
- 汇总本 `CHANGELOG.md`；后续每次版本更新按同流程自动写入更新日志、推送源码分支/标签并更新 GitHub Release。

## 0.3.23+26.4.1（2026-12-31，R69）

- 版本号由 `0.3.22+26.4.1` 更新为 `0.3.23+26.4.1`（内容更新自动升版）。
- ① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。

## 0.3.23+26.4（2026-12-31，R69）

- 版本号由 `0.3.22+26.4` 更新为 `0.3.23+26.4`（内容更新自动升版）。
- ① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。

## 0.3.23+26.3（2026-12-31，R69）

- 版本号由 `0.3.22+26.3` 更新为 `0.3.23+26.3`（内容更新自动升版）。
- ① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。

## 0.3.23+26.2（2026-12-31，R69）

- 版本号由 `0.3.22+26.2` 更新为 `0.3.23+26.2`（内容更新自动升版）。
- ① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。

## 0.3.23+26.1.2（2026-12-31，R69）

- 版本号由 `0.3.22+26.1.2` 更新为 `0.3.23+26.1.2`（内容更新自动升版）。
- ① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。

## 0.3.23+26.1.1（2026-12-31，R69）

- 版本号由 `0.3.22+26.1.1` 更新为 `0.3.23+26.1.1`（内容更新自动升版）。
- ① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。

## 0.3.23+26.1（2026-12-31，R69）

- 版本号由 `0.3.22+26.1` 更新为 `0.3.23+26.1`（内容更新自动升版）。
- ① 世界升级安全：WorldUpgrader 一次优化中若任一维度 init/upgrade 失败，通过 UpgraderLifecycle 关闭本轮所有已初始化升级器，避免 LMDB 环境与 IOWorker 泄漏、维护守卫长期占用世界；升级器关闭后校验 teardownComplete，环境未干净关闭不再报告成功；② 转换清单与清理：跳过记录清单存在但为目录/不可读/悬空链接/仅空白或零字节时 fail-closed（不再因 Files.isRegularFile 静默当作无清单而删掉受保护 Anvil 记录）；转换阶段 finally 仅在目标已打开时合并/写入清单，清单错误不再覆盖原始转换失败且不跳过孤儿 .converting 标记清理与上下文清理；TO_ANVIL 空源护栏对 Anvil 目标仅计数、不清理 .tmp；③ 配置鲁棒性：配置改为整文件读取后解析（中途读错误不再被 Gson 包成 JsonIOException 而误隔离），解析期任何 RuntimeException（如超范围/小数 zstd_compression_level 的 NumberFormatException）均隔离为 .broken 并回退默认；写回前对临时文件 fsync（父目录 best-effort），内容未变化时跳过重写；④ 维护界面：Cancel/ESC 在任务已完成时不再把成功任务改为 cancelled/失败或覆盖状态；工作界面显示失败时取消已启动任务，避免后台隐形运行；⑤ 存储与 IO：LMDB nativeStepStartMillis 改深度计数并覆盖 prepareCommit/prepareTransaction/addChanges/commit/growMap 全程与整个 close teardown（防大批次提交被误判卡死，也防并发 flush 清除关闭标记）；IOWorker 关闭读日志对 null databaseSpec 判空（R68 回归）；普通 IOWorker 与 C2ME 写路径遵守 SharedConstants.DEBUG_DONT_SAVE_WORLD；CompoundTagSerializer.scan 与 deserialize/C2ME parseRaw 一致拒绝 NBT 尾部多余字节；⑥ 守卫与 CLI：CesiumMod 懒加载 Files.list/Files.walk 捕获 UncheckedIOException/DirectoryIteratorException，不可读目录不再使世界打开预检崩溃；转换标记父目录 force(true) 同时捕获 RuntimeException（NonWritableChannelException）；forceUpgrade 在 System.exit 被抑制时仍抛错拒绝启动，CLI 转换进度循环被中断时不再忙等（恢复中断标志）。
