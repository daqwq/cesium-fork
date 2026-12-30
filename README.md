# Cesium Fork — Minecraft 26.4 / 26.4.1 (Fabric)

本分支 `mc/26.4` 包含 `cesium-fork` 的 Minecraft 26.4 / 26.4.1 源码（模组版本 `0.3.19+26.4`）。

- 使用说明：[USAGE.md](USAGE.md)
- 变更与发行说明：[CHANGELOG.md](CHANGELOG.md) / [RELEASE-NOTES.md](RELEASE-NOTES.md)
- 预构建产物（jar / release.zip）：见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)

- 本标签 `0.3.19+26.4` 为 26.4 初版（兼容 26.4 与 26.4.1）；最新 26.4.1 版号见 `0.3.19+26.4.1` 标签。

- 本分支自 0.3.18（R64，2026-12-30）起兼容 C2ME-fabric（可选兼容层，仅检测到 C2ME 时启用）。

## 构建

需要 JDK 25：

```bash
./gradlew build        # Windows: gradlew.bat build
```

首次构建需要联网下载 Minecraft 依赖；产物在 `build/libs/`。
