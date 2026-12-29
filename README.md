# Cesium Fork — Minecraft 26.4 / 26.4.1 (Fabric)

本分支 `mc/26.4` 包含 `cesium-fork` 的 Minecraft 26.4 / 26.4.1 源码（模组版本 `0.3.17+26.4.1`）。

- 使用说明：[USAGE.md](USAGE.md)
- 变更与发行说明：[CHANGELOG.md](CHANGELOG.md) / [RELEASE-NOTES.md](RELEASE-NOTES.md)
- 预构建产物（jar / release.zip）：见 [GitHub Releases](https://github.com/daqwq/cesium-fork/releases)

- 本分支含两个发布标签：`0.3.17+26.4.1`（最新，推荐）与 `0.3.17+26.4`（初版）；两者均同时兼容 Minecraft 26.4.1 与 26.4。

## 构建

需要 JDK 25：

```bash
./gradlew build        # Windows: gradlew.bat build
```

首次构建需要联网下载 Minecraft 依赖；产物在 `build/libs/`。
