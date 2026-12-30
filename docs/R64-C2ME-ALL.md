# R64：全部七个版本兼容 C2ME-fabric，并统一升版 0.3.18（2026-12-30）

> 注（R65，2026-12-30）：R65 修复了 C2ME 同装写后立即读的 staged 值可见性与关闭存储时写入链排空/刷盘问题，七个版本升版为 `0.3.19+<mc>`；下文 `0.3.18` 的 jar/zip/sums 哈希与提交为 R64 历史值，根文档/MOD 哈希已刷新为当前值。最新见 `R65-C2ME-FIX.md`。


日期：2026-12-30
源码：`cesium-26.4` / `cesium-26.3` / `cesium-26.2` / `cesium-26.1.2` / `cesium-26.1.1` / `cesium-26.1` 六个独立仓
交付：桌面 `D:\Users\23777\Desktop\dsh\cesium\` 下七个版本目录，全部更新为 `0.3.18+<mc>`；
报告副本：`docs/R64-C2ME-ALL.md`

## 1. 目标与版本规则

- 把 R63 在 26.1 上验证通过的 C2ME-fabric 兼容层原样移植到其余六个版本
  （26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1），使七个版本都能与 C2ME-fabric 同装。
- 按用户要求「把新更新的 26.1 更新版本号，以后每次更新新的内容自动更新版本号」：
  七个版本从 `0.3.17+<mc>` 统一升为 `0.3.18+<mc>`（含 26.1 与其余六版；26.4 / 26.4.1 两版均升）。
  新增 `tools/bump_version.py`：默认把六个源码仓的最高 patch +1 并同步改
  `gradle.properties` 的 `mod_version`（`--dry-run` 预览、`--set 0.3.N` 指定基线）；
  26.4 仓同时驱动 `0.3.18+26.4`（初版）与 `0.3.18+26.4.1`（26.4.1 目标版）两个交付号。
  规则：以后每次有新的内容更新，先执行 `python tools/bump_version.py` 升版号，再构建、更新交付文档/哈希、
  测试与发布（已登记到 HANDOFF / feedback，脚本已 `--dry-run` 验证会升到 0.3.19）。

## 2. 具体改动

### 2.1 源码（六个仓，同一套 7 个文件改动 + 版号）

- 新增/修改文件（与 R63 的 26.1 完全相同，逐字节一致）：
  - `fabric.mod.json`：移除 `breaks.c2me`（保留 `breaks.moonrise`）；`mixins` 加入
    `cesium-c2me.mixins.json`。
  - `src/main/resources/cesium-c2me.mixins.json`：可选兼容 Mixin 配置，插件 `C2MEMixinPlugin`，
    目标唯一 `MixinC2MEStorageVanillaInterface`。
  - `compat/C2MEMixinPlugin.java`：仅当 `c2me` 与 `c2me-rewrites-chunkio` 均加载且存在
    `com.ishland.c2me.rewrites.chunkio.common.C2MEStorageVanillaInterface` 时启用；无 C2ME 时不应用。
  - `accessor/IOWorkerDatabaseAccess.java`：暴露 IOWorker 上已挂载的 `LMDBInstance` / `DatabaseSpec`。
  - `accessor/C2MECompat.java`：`cesium$detachC2MEBackend()` 回调。
  - `mixin/core/storage/MixinIOWorker.java`：实现 `IOWorkerDatabaseAccess`，`cesium$setStorage`
    挂载后调用 `C2MECompat.cesium$detachC2MEBackend()` 并暴露 getter。
  - `mixin/compat/c2me/MixinC2MEStorageVanillaInterface.java`：C2ME chunk-IO rewrite 接管
    `IOWorker` 时，对 7 个方法在 HEAD 取消原实现并路由到 Cesium LMDB：
    `store(ChunkPos, CompoundTag)`、`store(ChunkPos, Supplier)`、`loadAsync`、`scanChunk`、
    `setRawChunkData(ChunkPos, byte[])`、`setRawChunkData(ChunkPos, CompletableFuture<byte[]>)`、
    `synchronize(boolean)`；有序虚拟线程写入链 staging、异步读/扫描、raw byte[] NBT 解析
    （`NbtIo.read(..., NbtAccounter.unlimitedHeap())`，坏数据转 `IOException`，关闭库安全处理）、
    `synchronize` flush，并反射关闭 C2ME 私有 `backend`（`C2MEStorageThread.close()`）停掉原版
    `RegionFileStorage`，确保同装时不再写 `.mca`。
- 版号：`gradle.properties` 中 `mod_version` 六仓均改为 `0.3.18+<mc>`；`cesium-26.4` 仓的两个交付提交
  分别对应 `0.3.18+26.4`（`9975b90`）与 `0.3.18+26.4.1`（`1467bba`，`rootProject.name=cesium-fabric-26.4.1`）；
  两版均以 `minecraft 26.4.1` 构建、依赖 `minecraft >=26.4 <26.5`，同时兼容 26.4 与 26.4.1。
- 提交（各仓均为 `mc/<mc>` 分支，工作树干净；26.2 保留其既有 12 个未跟踪运行目录）：

| 版本 | 模组版本 | 源码仓 / 分支 | HEAD 提交 | 说明 |
|---|---|---|---|---|
| 26.4.1 | `0.3.18+26.4.1` | `cesium-26.4` / `mc/26.4` | `1467bba` | `9975b90`（兼容 + 0.3.18+26.4）→ `1467bba`（0.3.18+26.4.1） |
| 26.4 | `0.3.18+26.4` | `cesium-26.4` / `mc/26.4` | `9975b90` | 兼容 + 升版一提交完成 |
| 26.3 | `0.3.18+26.3` | `cesium-26.3` / `mc/26.3` | `b4fb5a4` | 兼容 + 升版一提交完成 |
| 26.2 | `0.3.18+26.2` | `cesium-26.2` / `mc/26.2` | `3b6ca7f` | `e4abeea`（兼容）→ `3b6ca7f`（升版） |
| 26.1.2 | `0.3.18+26.1.2` | `cesium-26.1.2` / `mc/26.1.2` | `d3b61c0` | `14e0f93`（兼容）→ `d3b61c0`（升版） |
| 26.1.1 | `0.3.18+26.1.1` | `cesium-26.1.1` / `mc/26.1.1` | `3940baa` | `e108183`（兼容）→ `3940baa`（升版） |
| 26.1 | `0.3.18+26.1` | `cesium-26.1` / `mc/26.1` | `82595a7` | R63 `1302638`（兼容）→ `82595a7`（升版） |

### 2.2 交付与文档

- 七个桌面版本目录全部替换为 0.3.18 构建（jar / sources / release.zip / README / RELEASE-NOTES /
  CHANGELOG / PUBLISHING / LICENSE / SHA256SUMS）；`release/` 镜像、`dist/` 新 jar 同步。
- 每版 README/RELEASE-NOTES/PUBLISHING 的兼容表述统一为「已兼容 C2ME-fabric」（不再有「不兼容 C2ME」）；
  CHANGELOG 顶部新增 `## 0.3.18+<mc>（2026-12-30，R64）`。
- 根 `USAGE.md`（七版共用）加入 C2ME-fabric 兼容说明与验证段落；根 `README.md` / `PUBLISHING.md` 同步
  七版全部兼容 C2ME 与 0.3.18 版本号/哈希；`MOD-DESCRIPTION.md` 由 `tools/update_mod_description.py`
  自动重新生成（132 行，版本表/安装兼容行动态为 0.3.18 + 全部版本已兼容 C2ME-fabric）。
- `e2e/r59/finalize_all.py` TARGETS 更新为 0.3.18 并重打全部 7 个 release.zip、重算 7 个目录递归
  `SHA256SUMS.txt`、同步 `release/` 镜像与根 PUBLISHING 哈希、拷贝 R63/R64 报告到交付 `docs/`。
- `tools/publish_github.py` 更新 `SOURCE_MAP` 到 0.3.18、`REFRESH_BRANCHES` 5 个分支 + 新增
  `refresh_264_branch()` 在 `mc/26.4` 上依次提交/打标 `0.3.18+26.4` 与 `0.3.18+26.4.1`；
  `e2e/r60/prepare_github_repo.py` 主 README 改为全部版本 0.3.18 起支持 C2ME；docs 拷贝支持
  `R*-C2ME-*.md`（含本报告）。发布后保留历史 0.3.17 Releases，新增 7 个 0.3.18 Releases（各 4 附件）。
- **发布验证（2026-12-30）**：GitHub API 确认共 14 个 Release（7 个历史 `0.3.17+<mc>` 保留 + 7 个新建 `0.3.18+<mc>` 各 4 附件；0.3.18 的 28 个附件 `digest` 与本地文件全部一致）；7 个分支 HEAD 与本地发布仓一致；7 个 `0.3.18` 标签指向正确提交；`main` 含 README/USAGE/CHANGELOG 与 `docs/R64-C2ME-ALL.md`；`MOD-DESCRIPTION.md` 在 GitHub 为 404。

## 3. 验证

### 3.1 静态审计（7 个新产物全部通过）

- Vanilla Mixin 静态核对：26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 各 **145 项 0 失败**；
  26.4 / 26.4.1 各 **146 项 0 失败**（日志 `e2e/r64/audit-<ver>.log`，`AUDIT_ALL_OK`）。
- C2ME 兼容描述符审计：`e2e/r64/audit_c2me_matrix.py` 对 7 个版本使用的 7 个 C2ME 构建逐一提取嵌套
  chunkio jar，核对 `MixinC2MEStorageVanillaInterface` 的 7 个注入描述符，均 `methods=13 missing=[]`，
  `C2ME_MATRIX_AUDIT_OK`（`e2e/r64/audit-c2me-matrix.log`）：

| Cesium 版本 | 联合测试所用 C2ME 构建 | 来源 |
|---|---|---|
| 26.1 | `c2me-combined-mc26.1-0.3.7+alpha.0.0.jar` | R63 本地构建 `dev/26.1.0` |
| 26.1.1 | `c2me-combined-mc26.1.1-0.3.7+alpha.0.0.jar` | 本地构建 `dev/26.1.1` |
| 26.1.2 | `c2me-fabric-mc26.1.2-0.4.0-alpha.0.84.jar` | GitHub Actions 产物 |
| 26.2 | `c2me-fabric-mc26.2-0.4.2-alpha.0.79.jar` | GitHub Actions 产物 |
| 26.3 | `c2me-fabric-mc26.3-0.4.2-alpha.0.134.jar` | GitHub Actions 产物 |
| 26.4 | `c2me-fabric-mc26.4-0.4.2-alpha.0.159.jar` | GitHub Actions 产物 |
| 26.4.1 | `c2me-fabric-mc26.4.1-0.4.2-alpha.0.175.jar` | GitHub Actions 产物 |

### 3.2 无头探针（7 个版本各自全过）

- 26.1：7 探针 0 失败（`R62_PROBES_ALL_OK`，`e2e/r64/probes-26.1.log`）
- 26.1.1：7 探针 0 失败（`R61_PROBES_ALL_OK`，`e2e/r64/probes-26.1.1.log`）
- 26.1.2：7 探针 0 失败（`R59_PROBES_ALL_OK`，`e2e/r64/probes-26.1.2.log`）
- 26.2：7 探针 0 失败（`R64_262_PROBES_ALL_OK`，`e2e/r64/probes-26.2.log`）
- 26.3：7 探针 0 失败（`R57_PROBES_ALL_OK`，`e2e/r64/probes-26.3.log`）
- 26.4 / 26.4.1：各 7 探针 0 失败（`R58_PROBES_ALL_OK`，`e2e/r64/probes-26.4.log`、`-26.4.1.log`）

### 3.3 无 C2ME 独立服务端回归（7/7 OK）

- `e2e/r64/run_standalone_matrix.py`（`standalone-1.log`、`standalone-2.log`，均为 `STANDALONE_MATRIX_ALL_OK`）：
  七个版本各自复制 Cesium 夹具并删除全部 `.mca`，仅装对应 0.3.18 Cesium jar 启动官方服务端，
  执行 `forceload add 85 85`、`setblock 85 100 85 minecraft:diamond_block`、`summon minecraft:pig`、
  `save-all`、`stop`；全部 rc=0、`Changed the block` 与 `Summoned new Pig` 命中、`.mca` 数量 0、
  `tools/dbverify.py` PASS、日志 0 error。

### 3.4 与 C2ME 同装服务端矩阵（7/7 OK）

- `e2e/r64/run_c2me_matrix.py`（`matrix-26.1.log`、`matrix-2611-2612-262.log`、`matrix-263-264.log`，
  均为 `C2ME_MATRIX_ALL_OK`）：每个版本在删光 `.mca` 的夹具上同装 Cesium 0.3.18 + 上表 C2ME 构建，
  第一轮写入（forceload/setblock diamond_block/summon pig/save-all/stop），第二轮重启仍无 `.mca`，
  执行 `execute if block` / `execute if entity` 并读出 `CESIUM_BLOCK_OK`、`CESIUM_ENTITY_OK`；
  七版全部两轮 rc=0、`.mca` 0/0、写入与跨重启读回均 True、`dbverify` PASS、日志 0 error
  （`matrix-26.1.1.log` 是修正错误过滤器前的首次运行，其中 C2ME 可选缺失依赖的
  `Error loading class ... ArrayBackedEvent/starlight` 属良性告警，修正过滤后
  `matrix-2611-2612-262.log` 重跑 26.1.1/26.1.2/26.2 全过）。
- 26.1 的 R63 深度验证继续有效（同一套兼容实现）：C2ME 0.3.7-alpha 同装 9 场景 32/32
  （`R63_C2ME_SERVER_ALL_OK`）、raw `gcFreeChunkSerializer` 路径通过、官方 0.4.0-beta.1.0 冒烟通过、
  真客户端 GUI 同装 C2ME 进入无 `.mca` 世界（F3 `ms_entries: 2751`、`chunks.db` 3696 条、
  `players.db` 3 条、`dbverify` PASS、无 crash）。
- 说明：R64 没有为其余 6 个版本重新跑真实客户端 GUI（沿用 R62/R61/R59/R58/R57 的对应版本 GUI
  验证 + 本轮服务端/探针/Mixin 验证）；26.1 R63 的 GUI 证据对 0.3.18 的增量仅版本号与相同兼容源码。

## 4. 产物与最终哈希（2026-12-30，`finalize_all.py` 后）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.18+26.4.1` | 12,468,777 B / `c4a3f54164848baaa8450054c6039b7f8b18187b1e3cfadb524ffd655b06c772` | 248,529 B / `c08a935ae553d86c34396eace6d7d981cafa55d8074ce3d2a442078769bd069c` | `87abec438dbefa002c042a86d2f3f6bce920c36414b82feaa8ae206d250d0aa3` | `b849232d00db88e3324d1deee2c0e39b1d4e9374edbf491d8dbb5a88d435be67` |
| 26.4 | `0.3.18+26.4` | 12,468,776 B / `0a245e10e3fbd25b234f4744464a6fdafad48add10f829b0880ff0209ca2b5cc` | 248,529 B / `c08a935ae553d86c34396eace6d7d981cafa55d8074ce3d2a442078769bd069c` | `bce93b6b7671e421007fcec2fa4df6e3e20012a6bbbe4ba68297e41bd13a4215` | `0417095516042609a252fab124a40293ca7475756b737ba4ab10c5450d29e538` |
| 26.3 | `0.3.18+26.3` | 12,468,707 B / `91def1fa447e97739859b8da7869468646651384b3927efb5770b0e420b60960` | 248,156 B / `0d035a7ea84f4addb71f8d60d2762dd6be642f5911f840691d9e7e37377e6e11` | `82507d7ffc538fcf521b4a2e255534579aefc915d25a0b102f8138b4d1fc6d62` | `c28028cf3271c8a9f1adca940c032e6b760307379704ad8dc8cd7086a55f2f60` |
| 26.2 | `0.3.18+26.2` | 12,468,652 B / `2badd8b9da1fd1c4912b32c3ea0465579055e4d102a3d599be94ca861b35164b` | 247,495 B / `278e78829395f1c032766a8c30fc2fc104d62cbc6d9a7a54e2275526495b895e` | `b9416e0c2fc050ee35b97eae15a9257def427a62a8fe6b56dafaac2b42032271` | `fdc0b3de073e3dddfd42c712666ab81188a23cdb571cde44813e84ed33421c20` |
| 26.1.2 | `0.3.18+26.1.2` | 12,468,722 B / `4ed601c4122063a49d20f41e98b0de087bab0d24d3fe94a79ef8e5c32c1b882a` | 248,264 B / `7b05959a229f7560481c44775ba5678d76b6c0a8c26b5af0f2186c397f795eb1` | `00228abfff99215c9d268c988e311443387265fcc4d5c9a3479d6f2b0cadcbe4` | `084aba42f09317000899adef04c1db07730e90d93056391940cff9ffa7392899` |
| 26.1.1 | `0.3.18+26.1.1` | 12,468,721 B / `2af378bd317f8f7f72c8848b09257b693876b060ced2359a7664a417137dcfc1` | 248,264 B / `7b05959a229f7560481c44775ba5678d76b6c0a8c26b5af0f2186c397f795eb1` | `19780f76fcef850908bf277d3f537bb159cce4357feabac6cc88ab6f8dff609d` | `367c0a9206dfb889e88b00e67a2c9ce5df848f159dc2070fb373a70e099cb605` |
| 26.1 | `0.3.18+26.1` | 12,468,719 B / `5648eb368f7bfbbd7073eaea1ef839ff67b3118782e833259f918fafb48a973b` | 248,264 B / `7b05959a229f7560481c44775ba5678d76b6c0a8c26b5af0f2186c397f795eb1` | `dbe0b1fc913c68d13960a2512da364e64164de88791f3b8fa43c6bf319062f24` | `3906100d25b7f687f650252030a0d1e53c5aee3e31486b7a9917a1a3206e4181` |

- 根文档：`USAGE.md` `d7c047c2c7af90e08d4bd744f55fbb8a98cb17a53f31273e55bbc7bd5fb0910c`；`README.md` `64930261554dacedc8ef2181350f827f606965128c508dc5b672d7b801c7abc4`；`PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；
  `MOD-DESCRIPTION.md` 132 行 `60c9086864f285acbd88a2c2c29f15356a859700bb5c3bdfdca4eb3bd04a1f84`。
- 七个版本目录各自 `sha256sum -c SHA256SUMS.txt` 全 OK（26.2 含 history/ 共 44 文件）；根/`release/`
  副本一致（已由 `e2e/r58/audit_all_final.py` 终检）。

## 5. 注意与限制

- C2ME-fabric 兼容为「可选兼容层」：未安装 C2ME 时兼容 Mixin 不加载，行为与原版 Cesium 一致；
  同装时 C2ME 的调度/并发/生成优化继续工作，但区块/POI/实体落盘统一走 Cesium LMDB，C2ME 原版
  `RegionFileStorage` 后端会被关闭，不读写 `.mca`。
- 兼容层 Mixin 目标绑定 C2ME `C2MEStorageVanillaInterface` 当前 13 个方法的契约（已对 7 个构建核对，
  含官方 0.4.0-beta.1.0）；未来 C2ME 若改名/改描述符需重跑 `e2e/r64/audit_c2me_matrix.py`。
- 仍不兼容 moonrise（`breaks.moonrise` 保留）。
- 仍未做七版统一真客户端 GUI 重跑（R64 服务端同装 + 探针 + 静态审计覆盖，GUI 证据按版本继承自
  既有版本验证与 R63 26.1+C2ME 实机 GUI）。
- 旧版 0.3.17 交付目录已被 0.3.18 覆盖（桌面仅保留最新）；GitHub 上旧 0.3.17 Release 保留作历史。
