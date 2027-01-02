# R65：C2ME 同装写后读可见性与关服刷盘修复（0.3.19）

日期：2026-12-30
源码：`cesium-26.4` / `cesium-26.3` / `cesium-26.2` / `cesium-26.1.2` / `cesium-26.1.1` / `cesium-26.1`（六仓同一套修复）
产物：桌面七个版本目录全部更新为 `0.3.19+<mc>`

## 1. 检查发现的缺陷

1. **C2ME 同装时写后立即读可能读到旧值（数据可见性）**：Cesium 的 R63/R64 C2ME 兼容 mixin 在 HEAD 整体接管了
   `C2MEStorageVanillaInterface` 的 `store`/`loadAsync`/`scanChunk`，但 `store` 只把值 `stageChange` 到
   `KVDatabase.pending`，而 `KVDatabase.getValueRaw` 只读已提交的 LMDB 行，**不查 pending**；同时 vanilla
   `IOWorker.loadAsync` 原本会先检查 `pendingWrites`（C2ME 原版 backend 也有自己的 `cache`）这条路径被绕过。
   因此同一 worker 写入后、下一次后台 flush（tick flush / save-all / synchronize）之前若发生 `loadAsync` 或
   `scanChunk`（如区块卸载后立即重新加载、POI/实体在落盘前读取），会读不到刚写入的值甚至误判为无数据/空区块。
2. **关服可能丢失最后写入**：`C2MEStorageVanillaInterface.close()` 只是 `backend.close().join()`，不调用
   `IOWorker.close()` 的等待队列逻辑，也不会等待 Cesium 的虚拟线程写入链或调用 `flushChanges()`。若最后
   一批 `store` 任务还在写入链中而 `ServerLevel.close()` 随后关闭 LMDB，这些写入会被关闭流程拒绝/丢弃。
3. **挂载窗口关闭后端**：原先 `MixinIOWorker.cesium$setStorage` 在仅挂载数据库时就立即关闭 C2ME 原版后端，
   若数据库与 spec 的挂载间隙有 IO 落到未受管的 C2ME 原方法，会访问已关闭的后端（future 可能永不完成）。

## 2. 修复内容

- `common/lmdb/KVDatabase.java`：
  - 新增 `StagedValue<V>(boolean staged, V value)` 与 `getStagedValue(K)`：查询 `pending`，若正处于 commit
    则同时查询 `snapshot`（提交中的数据在 `pending` 已清空但磁盘行尚未更新）；`staged=true, value=null`
    表示待提交删除；解压/反序列化在锁外进行，失败抛 `CorruptDataException`（保持与普通读取一致的损坏语义）。
  - 新增 `scanStaged(K, scanner)`：有待提交值时直接在 staged 值上流式扫描并返回 `true`；待提交删除返回
    `true`（无内容可扫）；无待提交值返回 `false`，由调用方回退到已提交读取。压缩/扫描异常统一转
    `CorruptDataException`。
- `mixin/compat/c2me/MixinC2MEStorageVanillaInterface.java`：
  - 新增有界 in-flight 写入表（`ChunkPos -> CompletableFuture<Optional<CompoundTag>>`）：写操作调用时即登记，
    写链任务完成 staging 后立即移除；`store(CompoundTag)`、`store(Supplier)`、`setRawChunkData(byte[])`、
    `setRawChunkData(CompletableFuture)` 全部走该路径。`loadAsync`/`scanChunk` 先等待同 key 的 in-flight 写入，
    完成后返回/扫描新值；若写入失败则回退查询 KVDatabase 的 staged/committed 值（等价于 C2ME 原版的失败重试读）。
    staged 查询让 tick flush（`LMDBInstance.flushChanges` 直接调用，不经过 worker）后自动回退到已提交值，
    不会产生按区块累积的内存缓存。
  - `scanChunk` 对 staged 值用 `MCHelper.writeNbt` + `MCHelper.parseNbt` 复用标准 NBT 扫描路径；staged 删除不扫描。
  - 新增 `@Inject(method = "close()V", at = @At("HEAD"))`：在 C2ME 自己的 close 之前把 Cesium 写入链排空并调用
    `flushChanges()`（数据库仍打开），再进行原版 `close()`（重复关闭已停的 backend 幂等）。
  - 写入链、raw `byte[]` 解析、synchronize flush 等逻辑保留 R64 的去向/虚拟线程行为。
- `mixin/core/storage/MixinIOWorker.java`：
  - C2ME 后端关闭移到 `cesium$setSpec`（及 `cesium$setStorage` 末尾的 `cesium$detachC2MEBackendIfReady`），
    只有 `database != null && databaseSpec != null` 时才调用 `cesium$detachC2MEBackend()`；两种挂载顺序都安全，
    `cesium$detachC2MEBackend()` 本身仍幂等。
- 六个源码仓使用同一套改动（3 个 Java 文件），并统一升版 `0.3.18+<mc>` → **`0.3.19+<mc>`**。
  提交：26.4 仓 `c6b51ca`（0.3.19+26.4）→ `e4de936`（0.3.19+26.4.1）；26.3 `6184207`；26.2 `6e54893`；
  26.1.2 `654d742`；26.1.1 `f57c203`；26.1 `24f6f5c`（均 `mc/<mc>` 分支，工作树干净；26.2 仅既有未跟踪运行目录）。

## 3. 验证

- Vanilla Mixin 静态核对：26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 各 **145 项 0 失败**；26.4 / 26.4.1 各
  **146 项 0 失败**（`e2e/r65/audit-<ver>.log`，`AUDIT_ALL_OK`）。
- C2ME 描述符审计：mixin 现有 8 个注入描述符（新增 `close()V`），对 7 个 C2ME 构建均 `methods=13 missing=[]`，
  `C2ME_MATRIX_AUDIT_OK`（`e2e/r65/audit-c2me-matrix.log`）；0.3.7-alpha 与 0.4.0-beta.1.0 同样 8/8 无缺失
  （`e2e/r65/audit-c2me-compat.log`）。
- 七版无头回归探针：各 7 项、共 198 断言全部 0 失败（`e2e/r65/probes-<ver>.log`；token：26.1 `R62_PROBES`、
  26.1.1 `R61_PROBES`、26.1.2 `R59_PROBES`、26.2 `R64_262_PROBES`、26.3 `R57_PROBES`、26.4/26.4.1 `R58_PROBES`）。
- 无 C2ME 服务端矩阵：七版全部 OK（`e2e/r65/standalone-1.log`，`STANDALONE_MATRIX_ALL_OK`）：删 `.mca` 夹具启动、
  setblock/summon、0 个 `.mca`、dbverify PASS、0 error。
- 与 C2ME 同装服务端矩阵：七版全部 OK（`e2e/r65/matrix-all.log`，`C2ME_MATRIX_ALL_OK`）：删除 `.mca` 夹具写入后
  重启读回 `CESIUM_BLOCK_OK` / `CESIUM_ENTITY_OK`，两轮 `.mca` 0/0、dbverify PASS、0 error（使用与 R64 相同的
  7 个 C2ME 构建；日志 `e2e/r65/logs/matrix-<ver>-{write,read}.log`）。
- 新增 staged 可见性探针 `e2e/r65/R65StagedReadProbe.java`：**11/11 断言通过**，`R65_STAGED_PROBE_ALL_OK`
  （`e2e/r65/staged-probe.log`）：未暂存返回 staged=false；暂存值在 flush 前可见且可被 `scanStaged` 处理；
  flush 前已提交值仍为空、flush 后可见且 staged 清除；暂存删除与缺失可区分、scan 处理删除且 flush 前旧值仍在、
  flush 后删除生效。
- 26.1 补充回归（0.3.19）：官方服务端 9 场景无 C2ME **32/32**（`e2e/r65/server-26.1-no-c2me.log`，`R62_SERVER_ALL_OK`）与同装 C2ME **32/32**（`e2e/r65/server-26.1-c2me.log`，`R63_C2ME_SERVER_ALL_OK`）；不执行 `save-all` 直接 `stop` 的关闭刷盘测试通过（`e2e/r65/run_close_flush_test.py`，`close-flush-26.1.log`：setblock/summon 关服后重启读回、0 `.mca`、dbverify PASS）。
- 说明：true 客户端 GUI 的既有验证仍为 R57–R63 证据（R65 未重跑 GUI）；本轮以七版服务端矩阵、探针、
  Mixin/描述符静态审计与 staged 探针覆盖本次修复。

## 4. 产物与最终哈希（最终 `finalize_all.py` 后）

| 版本 | 模组版本 | jar 大小 / SHA-256 | sources 大小 / SHA-256 | release.zip SHA-256 | SHA256SUMS.txt SHA-256 |
|---|---|---|---|---|---|
| 26.4.1 | `0.3.19+26.4.1` | 12,472,929 B / `41a28ecfa2d8bba6d9476bb9c974f61d14945ea649bc72073e58ea826d264ec1` | 250,387 B / `923f91de6b58d1b3094a354c182e56de26b382d0ae1a108871308ebd5168982f` | `43f578780c19da57796a19789bf9e04f710e40c57ebea969ced72542eb0f8b8d` | `f358241b29697834e3e2415af9e32d28d36174f0cac9c8194c60ea4d3a714333` |
| 26.4 | `0.3.19+26.4` | 12,472,928 B / `8f38c9326df0114fb9bbc2a74bb995e3704bbd771c4e9f283c770ed192c40b23` | 250,387 B / `923f91de6b58d1b3094a354c182e56de26b382d0ae1a108871308ebd5168982f` | `85833f0af59ae95fac75de4383153f47d942d0aa80d3eff2ddfbb93efd343858` | `bb28ea0c63662dfec34b6946e45afe45f6e4a916140f2f783fd0b2ad4e0da6a9` |
| 26.3 | `0.3.19+26.3` | 12,472,859 B / `1b37c13cdb9a20bcceca2e8948157859bd4d4c664f6986fc425ee405dd956e34` | 250,014 B / `9e4c74a8cb26bf179e5d8bfa5625ea28842e42ec99db40e068c4f55c9a3d76f7` | `2d02932cc6401fdf4020f695dd5f9e7729d68af23f204b1129b7a5ecb6786678` | `5a5c223d7973f96d0c21abcf91d76f915842e4fb5b797125c91a894932433d88` |
| 26.2 | `0.3.19+26.2` | 12,472,804 B / `ceb13229e9edaa51a343eb24c045dbaaa75cbc2e2ca63c95292dd43bdaf21e15` | 249,353 B / `a8d9ac38d3db3bb6426e2444a25d7372448177a17c6263c62e8a766421a2d039` | `7e4e11be55b379f466ca85b085d55e217baccc2b6da3b52235f5810695c2dbff` | `8727883b911b43aa518c6e1b87812e03dd7fc80df7ffca13aec8bdbf85773d99` |
| 26.1.2 | `0.3.19+26.1.2` | 12,472,874 B / `d20c0c83c42b3d15252f306b873eb94e27296eac544c74fe9d8f0a0067341ed0` | 250,129 B / `0925f1a885323c4aa336ce0ea769e5f8d831730c40091790bbc85b69ab782224` | `e25a31e57156e851bea5b1f6a2264675394bedad4544003421f1d97c62e03f56` | `8eae4660f1ba86c5a9ac2eeeb0b3f90c8addf90a400daa4eb4edd7ceceeb55f4` |
| 26.1.1 | `0.3.19+26.1.1` | 12,472,873 B / `6993663b32b75f73052da5b6c49a149524729e785c3f5f97853daf9fc46f612b` | 250,129 B / `0925f1a885323c4aa336ce0ea769e5f8d831730c40091790bbc85b69ab782224` | `2a1860972dda290948e902f91c5ebe570283247951904527026e16d11520d97c` | `b135e42f6d9fbc614f24ecc40e793c606c71844dcfd40df770ab8cb392281013` |
| 26.1 | `0.3.19+26.1` | 12,472,870 B / `ec09e264ccbc43ca3fa8b65a9fb280abd31c0aacd9da553cb733c9677190b78c` | 250,129 B / `0925f1a885323c4aa336ce0ea769e5f8d831730c40091790bbc85b69ab782224` | `c0e2a7a0f974c06bcbe317909907806a54b590795caf85591c43c02d72a5fff2` | `1904e02949bb489f5ae10fc7dd249bb4d36bd90520c280953e5a24f5f067e384` |

- 根文档：`USAGE.md` `43972478dcb28a8bd9d29261214d5c816d8c58c9b14bb9b19786bc2a54ca42d4`；`README.md` `5ab1c74f9c6afa72af8ad35afb14c19f8eef4403cd5983b0cc2bee3391f50dc8`；`PUBLISHING.md` `bf3999cdc0917da06af56380d76c6fb4d8db0e36948463b2dce804f81515cb7f`；
  `MOD-DESCRIPTION.md` 132 行 `8200cdfee8b33d16363b1b69b241701832e80166a6df41953395da1b2ca34480`。
- 七个版本目录 `sha256sum -c SHA256SUMS.txt` 全 OK；`release/` 镜像与根/`release/PUBLISHING-MULTI.md` 同步；
  `e2e/r58/audit_all_final.py` 终检通过（仅剩 26.2 既有未跟踪目录提示）。
- GitHub 自动发布：刷新 7 个源码分支与 7 个 `0.3.19` 新标签，新建 7 个 `0.3.19+<mc>` Release（各 4 附件：主 jar、sources、release.zip、SHA256SUMS），保留历史 0.3.17 / 0.3.18 Releases；`main` 同步 README/USAGE/统一 CHANGELOG 与 `docs/R65-C2ME-FIX.md`（不含 `MOD-DESCRIPTION.md`）。
- **发布验证（2026-12-30）**：GitHub API 确认共 21 个 Release（7 个历史 0.3.17 + 7 个 0.3.18 保留，新建 7 个 0.3.19 各 4 附件；0.3.19 的 28 个附件 `digest` 与本地文件全部一致）；7 个分支 HEAD 与本地发布仓一致；7 个 `0.3.19` 标签指向正确提交；`main` 含 README/USAGE/CHANGELOG 与 `docs/R65-C2ME-FIX.md`；`MOD-DESCRIPTION.md` 在 GitHub 为 404。

## 5. 限制与后续

- 仍不兼容 moonrise；C2ME 兼容沿用可选 mixin/plugin（无 C2ME 不启用）。
- 兼容层 Mixin 契约仍绑定 C2ME `C2MEStorageVanillaInterface` 的 13 个方法（含 `close()V`）；C2ME 未来改名需
  重跑 `e2e/r64/audit_c2me_matrix.py` 与 `e2e/r63/audit_c2me_compat.py`。
- 尚未为 R65 重跑真客户端 GUI（按版本继承既有 GUI 证据）；功能回归以服务端矩阵/探针/静态审计与 staged 探针覆盖。
