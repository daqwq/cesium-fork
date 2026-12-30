# R63：26.1 兼容 C2ME-fabric（同版号 0.3.17+26.1 重建）

> 注（R64，2026-12-30）：R64 已把同一套 C2ME-fabric 兼容层移植到其余六个版本，并将七个版本统一升版为 `0.3.18+<mc>`；下文 `0.3.17` 的 jar/sources/release.zip/SHA256SUMS 哈希为 R63 历史值（最新值见 `R64-C2ME-ALL.md` 与当前各版本目录），根文档/MOD 哈希已刷新为当前值。


日期：2026-12-30
源码目录：`cesium-26.1/`（分支 `mc/26.1`，HEAD `1302638` = R62 端口提交 `3e911a3` + 本兼容提交 `1302638`）
产物：`dist/cesium-fabric-0.3.17+26.1.jar`、`-sources.jar`（桌面 `26.1/`，同版号覆盖重建）

## 1. 问题与根因

- C2ME-fabric（RelativityMC/C2ME-fabric）的 chunk-IO rewrite 模块会在 `SimpleRegionStorage` 构造时用
  `C2MEStorageVanillaInterface`（继承 `IOWorker`）替换原版 `IOWorker`，后者内部是一个私有
  `C2MEStorageThread` + 原版 `RegionFileStorage` 后端，并覆盖 `store`/`loadAsync`/`scanChunk`/
  `setRawChunkData`/`synchronize`/`close` 等方法。
- Cesium 原本只对原版 `IOWorker` 方法插 `@Redirect` 把读写改到 LMDB；C2ME 的子类覆盖直接绕开这些
  重定向，导致两者同装时 C2ME 仍读写 `.mca`、Cesium LMDB 不更新（实测删掉 Anvil 文件后服务端仍重建
  12 个 `.mca`，Cesium 库记录不变）。此外 Cesium `fabric.mod.json` 原本声明 `breaks: c2me`，Fabric Loader
  直接拒绝同装。

## 2. 具体改动（`cesium-26.1`，提交 `1302638`）

- `src/main/resources/fabric.mod.json`：移除 `breaks.c2me`（保留 `breaks.moonrise`）；`mixins` 加入
  `cesium-c2me.mixins.json`。
- 新增 `src/main/resources/cesium-c2me.mixins.json` 和 `src/main/java/de/yamayaki/cesium/compat/C2MEMixinPlugin.java`：
  仅当 `c2me` 与 `c2me-rewrites-chunkio` 均已加载且存在 C2ME 的 `C2MEStorageVanillaInterface` 类时启用兼容
  mixin；未安装 C2ME 时不应用任何兼容改动，原行为不变。
- 新增 `accessor/IOWorkerDatabaseAccess`（暴露 IOWorker 上已挂载的 LMDB 实例与 DatabaseSpec）与
  `accessor/C2MECompat`（让 C2ME wrapper 可关闭闲置后端）；`MixinIOWorker` 实现 getter，并在
  `cesium$setStorage` 挂载数据库后调用 `cesium$detachC2MEBackend()`。
- 新增 `mixin/compat/c2me/MixinC2MEStorageVanillaInterface`（`@Mixin(targets=...C2MEStorageVanillaInterface.class, remap=false)`）：
  - 检测到 Cesium 已挂载数据库/spec 时，在 HEAD 取消原 C2ME 实现并接管：
    - `store(ChunkPos, CompoundTag)`、`store(ChunkPos, Supplier<CompoundTag>)` → 有序写入链异步
      `stageChange` 到 Cesium LMDB（单 worker 按提交顺序，不在调用线程压缩）；
    - `loadAsync(ChunkPos)` → 异步读 LMDB（corrupt 转 `IOException`，关闭后按空读并限一次告警）；
    - `scanChunk(ChunkPos, StreamTagVisitor)` → 异步 `KVDatabase.scan`；
    - `setRawChunkData(ChunkPos, byte[])` / `(ChunkPos, CompletableFuture<byte[]>)` → 解压/解析为
      `CompoundTag`（C2ME 实验 `gcFreeChunkSerializer` 路径）后写入 LMDB；
    - `synchronize(boolean)` → 等待写入链并在 LMDB 上 `flushChanges()`；
  - `cesium$detachC2MEBackend()` 通过反射调用 C2ME `C2MEStorageThread.close()`（停止并关闭其私有
    `RegionFileStorage`），保证 C2ME 不再后台打开/写 `.mca`，不泄漏原版存储线程。
- 无 C2ME 时 plugin 返回 false，vanilla Mixin 审计仍为 145 项 0 失败；所有改动只在 `cesium-26.1`，
  其它版本（26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1）未改动且仍声明不兼容 C2ME。

## 3. C2ME-fabric 测试对象

- C2ME 26.1 分支：`RelativityMC/C2ME-fabric` `dev/26.1.0` HEAD `21c7864`，用 Gradle 在
  `e2e/r63/c2me-src-261/` 构建出 `0.3.7+alpha.0.0-dirty` 模块（本地拼装 `e2e/r63/c2me-jars/c2me-combined-mc26.1-0.3.7+alpha.0.0.jar`，
  SHA-256 `cc9b75b423bed3d8cc13a08d7b9388d11dd050255f0a6d1f20ad80750ef3f4af`，用于全部 C2ME 联合测试）。
  （构建环境缺少 cmake，临时排除可选的 `c2me-opts-natives-math` 本地原生模块与测试子项目；产物含 19 个
  C2ME 模块，含 `c2me-rewrites-chunkio` / `c2me-rewrites-chunk-system` / `c2me-rewrites-chunk-serializer`。）
- 官方发行版 0.4.0-beta.1.0（Release `0.4.1+beta.1` 附件 `c2me-fabric-mc26.1.2-0.4.0-beta.1.0.jar`）也做了
  同装冒烟验证（同一套 `C2MEStorageVanillaInterface` 方法契约，Mixin 注入描述符静态核对 7/7 均匹配）。

## 4. 构建与静态核对

- `gradle build --no-daemon` 成功（26.1 增量 21s；清理前完整构建 26s 内）。
- 新产物：`cesium-fabric-0.3.17+26.1.jar`（12,468,718 B，SHA-256 `7bb64ece5941eb147455c62d8444cfab9a5a485456daef9f4ec9181a081ede6e`）、
  `cesium-fabric-0.3.17+26.1-sources.jar`（248,264 B，`7b05959a229f7560481c44775ba5678d76b6c0a8c26b5af0f2186c397f795eb1`）；`fabric.mod.json`
  版本仍 `0.3.17+26.1`、依赖 `minecraft 26.1`、`breaks` 仅 `moonrise`。
- vanilla Mixin 静态审计：20 个 Mixin 145 项 0 失败（`e2e/r63/audit-261-c2me-src.log`）。
- C2ME 兼容静态审计：`MixinC2MEStorageVanillaInterface` 的 7 个 `@Inject` 方法描述符对
  C2ME 0.3.7-alpha 与 0.4.0-beta.1.0 的 `C2MEStorageVanillaInterface` 全部存在（`e2e/r63/audit-c2me-compat.log`，
  `C2ME_COMPAT_AUDIT_OK`）。

## 5. 无 C2ME 回归（确保兼容层默认不生效）

- 7 个无头探针：`R62_PROBES total=7 failures=0` / `R62_PROBES_ALL_OK`（198 断言，`e2e/r63/probes-261-final.log`）。
- 26.1 官方服务端 9 场景：`R62_SERVER checks=32 failures=0` / `R62_SERVER_ALL_OK`
  （`e2e/r63/server-261-no-c2me-final.log`）。

## 6. 与 C2ME 同装验证

### 6.1 服务端 9 场景（C2ME 0.3.7-alpha）

- `e2e/r63/run_server_e2e_261_c2me.py`（在 r62 9 场景套件每个场景 mods 中额外放 C2ME jar）→
  `R63_C2ME_SERVER checks=32 failures=0` / `R63_C2ME_SERVER_ALL_OK`（`e2e/r63/server-c2me-e2e.log`）：
  s1 已有 Cesium 世界运行（`.mca` 未动、dbverify PASS）、s2 auto_convert、s3 CLI 转换、s4 拒绝启动、
  s5 导出回 Anvil、s6 重启、s7 `--forceUpgrade`、s8 `--recreateRegionFiles` 拒绝、s9 非法参数全过。

### 6.2 真实数据读写与跨重启持久化

- `e2e/r63/run_c2me_functional.py`（`C2ME_FUNCTIONAL_OK`，`e2e/r63/c2me-functional.log`）：
  - 测试世界 `e2e/r63/srv-functional/saves/world` 由 Cesium 26.1 夹具复制并**删除全部 9 个 `.mca`**；
  - 第一次启动（Cesium+C2ME）：`forceload add 85 85`、`setblock 85 100 85 minecraft:diamond_block`、
    `summon pig`、`save-all`、`stop`；退出后 **`.mca` 数量 0**，overworld `chunks.db` 记录 529→868；
  - 第二次重启（仍无 `.mca`）：`execute if block ... run say CESIUM_BLOCK_OK` 与
    `execute if entity @e[type=pig] run say CESIUM_ENTITY_OK` 均命中日志，`.mca` 仍为 0，
    `dbverify` PASS（overworld records=871，bad=0），证明区块/实体经 Cesium LMDB 读写。
- C2ME 实验 `ioSystem.gcFreeChunkSerializer=true`（开启 `c2me-rewrites-chunk-serializer`）：
  `e2e/r63/run_c2me_raw.py` → `C2ME_RAW_OK`（`e2e/r63/c2me-raw.log`）：日志 `Initializing ... chunk_serializer`（非
  Disabling）；setblock emerald_block + summon sheep 后重启读出 `RAW_BLOCK_OK`/`RAW_ENTITY_OK`，`.mca` 0，
  `dbverify` PASS（records=871 bad=0），验证 raw `x/mc` 字节路径。
- C2ME 官方 0.4.0-beta.1.0（mc26.1.2 jar）+ Cesium 26.1 在删除 `.mca` 的 26.1 世界上强制加载
  setblock gold_block：`Done (2.467s)`、无异常、`Changed the block at 87, 100, 87`、`.mca` 0、
  `chunks.db` 记录 529→870、`dbverify` PASS（`e2e/r63/logs/s4-c2me040.log`）。

### 6.3 真客户端 GUI（C2ME 0.3.7-alpha）

- 启动 `tools/run-client-261.bat`（`cesium-26.1/run/mods/` 放入 C2ME jar，日志 `e2e/logs/r63-c2me-client.log`）；
  测试世界 `cesium-26.1/run/saves/Cesium261C2ME` 为复制夹具并**删除全部 9 个 `.mca`**。
- 结果：标题 `Minecraft* 26.1` 正常；进入无 `.mca` 世界正常加载地形；F3 左上角
  `Cesium 等级统计 / ms_depth: 2 / ms_branch_pages: 2 / ms_leaf_pages: 207 / ms_entries: 2751`、
  `Minecraft 26.1 (Fabric/fabric)`（`e2e/shots/r63-c2me-04-f3.png`）；保存退出后 `.mca` 仍为 0、
  `chunks.db records=3696`、`players.db records=3 (nbt=1 json=2)`、`dbverify` PASS、无 crash-reports、
  日志无 Mixin/异常、正常关闭（`BUILD SUCCESSFUL`）。
- C2ME 存储线程在 Cesium 挂载数据库后即停止（日志 `C2ME Storage #1..#9 stopped`），不再留原版后端。

## 7. 交付目录、文档与 GitHub（同版号 0.3.17+26.1 重建）

- 桌面 `26.1/` 用 `e2e/r62/prepare_261_delivery.py` 重新生成（`README.md`/`RELEASE-NOTES.md`/`CHANGELOG.md`/`PUBLISHING.md`
  加入 C2ME 兼容说明；jar/src 为新构建；`sha256sum -c SHA256SUMS.txt` 全 OK）；`release/26.1/` 镜像同步。
- `e2e/r59/finalize_all.py` 再次重打全部 7 个 `release.zip`（根 `USAGE.md` 新增 C2ME 兼容说明；保留固定时间戳），
  重算 7 个目录递归 `SHA256SUMS.txt`、同步 `release/` 镜像与根 `PUBLISHING.md` 哈希。
- 最终哈希（2026-12-30）：
  - 26.4.1：jar `f5ed69409842a0e936f16e58f26018bb8151565e1a53217f7427b587314645a1`；sources `28f4feab6d48225a57cf8f6023a45d4770d52ba127939a1d1da4c8d6610be85d`；release.zip `6b3a5d5ae339db8be9a7e17276a4ff2b09d1e1a1017ffb5a4221ab71ed371ec9`；SHA256SUMS `d2c09e3bd082cf7cc83d83d8a9c11b1992e4f4be92b60aeaa055a25904db5b45`
  - 26.4：jar `7c19ebf82e64b6d92c5cc1b3ca286a03eddb9b4a68029cd85f44b13aa77d7b3b`；sources `28f4feab6d48225a57cf8f6023a45d4770d52ba127939a1d1da4c8d6610be85d`；release.zip `bdaba964f9413b021f2855e9c133ec615e82e86028648d5b6dc45a3a9235a720`；SHA256SUMS `c79c0f4624559a68b65bc010abf7ae036cbfc188c8923862028c1de9e7903d85`
  - 26.3：jar `51966db012140b23a1477b239ca6e3c9f118405513a99a458c2ae7968dc3336f`；sources `c9105ec5cf4c5e70cd990810049ff1a8de373d1c0beea7f766875e884e943171`；release.zip `7f5c4369efdd8d6a6cf5f1bb727f2e9c1dcc16c6f3cccbd91a28307b41317187`；SHA256SUMS `0477c29372c076e4db679033e05f93bc406a1cec97cc53f436f4641b0ef4d9e7`
  - 26.2：jar `9d0a56bebf1e1f5e16f82c3de043c067a8f7592855d398a1f852a731379761f5`；sources `e4ec34bf11f0be05b9e7746eca281af9cd004690e205c18fe8ebf8a6ff8af98c`；release.zip `052f8a97bf089d92da01817f6f56232cae9da5ef0fdc5669ac00a6d3a48a168b`；SHA256SUMS `934782da88397a91f6002d7833fba917d997f17adc69f7c38cd16ffa8223ae53`
  - 26.1.2：jar `ef557d8412ce9ce404c5e23418e014649633bb65e8d3ee806a55fe3abe429dd0`；sources `7980ad71e521719c75a182afd0d7c87b7dd180bafd21940115aecb378a160d89`；release.zip `145f1d855d61c8e0ec476819ec9e14bcf3c4963b8c672cede5ef49b3384b538e`；SHA256SUMS `b99a643fa625065b20c25bd59ef7beed745d1336d88f4d7a4f6aba522c7ce019`
  - 26.1.1：jar `dad0edd0985db39ce1485dfca82898a007c2e9dfa4ea6a137243a62c064cbf8b`；sources `7980ad71e521719c75a182afd0d7c87b7dd180bafd21940115aecb378a160d89`；release.zip `6a4065f6aff5c1d7d8bc66ee05cfff1b2f0c64ad3f8be09036830fc23d48acd7`；SHA256SUMS `bf2bf21653153465850601891ed3c771fc299209168ab0d4beb714243facdbbc`
  - 26.1：jar `7bb64ece5941eb147455c62d8444cfab9a5a485456daef9f4ec9181a081ede6e`；sources `7b05959a229f7560481c44775ba5678d76b6c0a8c26b5af0f2186c397f795eb1`；release.zip `0b8a0e6583c343514b731422b6879c7cf84042fde8e54010af6a3ee0f617a9df`；SHA256SUMS `28dd80d561781338c7cfc42bd88b29666eccc065696ecfc8f7ada5ca83291daf`
- 根文档（七版本，仅 26.1 标注 C2ME 已兼容，其余版本仍声明不兼容）：
  `USAGE.md`（`e4ad4b281237de0db8d8935111af16aad61ce3967647f7afc1709edf952483f0`）、`README.md`（`274890cea590e5b6f69a90a56ff9bbc6b3f39c215850d5974dcee62d49f6a5cf`）、`PUBLISHING.md`（`c05075478972c4b9a186f84f5cc37da9425b211d4c8780c34204383db00299c5`）、
  `MOD-DESCRIPTION.md` 自动生成 132 行（`b48e9268a8cb7cda5e68f90b665e4f20188648dd418d713ddd3dc68dfa968d61`）；七版目录除 26.1 外其余 jar 未变（仅 zip/sums 因 USAGE 重打而更新）。
- GitHub 自动发布：更新 `mc/26.1` 分支到新提交 `1302638`，更新标签/Release `0.3.17+26.1` 及 4 个附件，
  刷新 `main` 的 README/USAGE/CHANGELOG/docs（含 `R63-PORT-C2ME.md`，不上传 `MOD-DESCRIPTION.md`）。

## 8. 注意与限制

- C2ME 兼容仅限 `26.1` 版（`breaks: c2me` 已移除）；`26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4 / 26.4.1`
  仍声明 `breaks: c2me`，不要与 C2ME 同装。
- 同装时 C2ME 的 chunk 系统调度/并发/生成优化继续工作，但 chunk/POI/entity 的最终落盘统一走 Cesium LMDB；
  C2ME 的原版 `RegionFileStorage` 后端被关闭（不再写 `.mca`）。
- 兼容层通过 Mixin 目标限定在 C2ME 现有 `C2MEStorageVanillaInterface` 方法契约；已验证 C2ME 0.3.7-alpha
  （26.1 分支构建）与 0.4.0-beta.1.0；后续 C2ME 若重命名这些方法，需重新做描述符核对。
