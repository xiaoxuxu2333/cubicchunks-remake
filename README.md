# CubicChunks Re:Make

**为 Minecraft 26.3 与 26.4 打造无限垂直世界 —— 基于原版渲染器，无需 Sodium。**

CubicChunks Re:Make 将 Minecraft 传统的 16×256×16 竖直区块柱替换为真正的 **16×16×16 立方体区块（Cube）**，
让你可以从 `Y = -∞` 到 `Y = +∞` 自由挖掘、建造和探索。一切都构建在原版渲染器与原版碰撞系统之上，
因此可以直接装入普通客户端使用 —— 不需要 Sodium 分支，也不需要额外的渲染模组。

> 作者：**JavierC** · [www.javierc.online](https://www.javierc.online) · `franckey@javierc.online`  
> 支持与捐赠：**[https://ko-fi.com/javiercplus](https://ko-fi.com/javiercplus)**

---

## 特性

- **无限垂直世界。** 16×16×16 立方体区块在 `Y = 0` 以上和深处都能无限向上、向下生成。没有世界高度上限，
  也没有基岩地板阻挡你的探索。
- **深层矿脉。** 矿石以三维方式在整个深层地下生成，而不仅限于原版的高度区间。
- **3D 地下结构。** 采用确定性的区块本地结构生成流程放置标志性地下结构 —— 即使在远离原版建筑高度
  限制的区域也不例外：
  - **废弃矿井（Abandoned Mineshafts）** —— 木支撑廊道、铁轨、护栏、火把、蜘蛛网、战利品箱子，偶尔还有洞穴蜘蛛刷怪笼。
  - **怪物房间 / 地牢（Monster Rooms / Dungeons）** —— 圆石密室，内含已配置的刷怪笼和战利品箱子。
  - **紫晶洞（Amethyst Geodes）** —— 玄武岩 → 方解石 → 紫水晶的三层外壳与内部空腔，并带有紫晶母岩。
  - **远古城市（Ancient Cities）** —— 深暗之域风格的深板岩砖与幽匿方块大厅、灵魂灯笼以及强化深板岩纪念碑。
  - **要塞（Strongholds）** —— 石砖走廊、图书馆以及完整的末地传送门框架环。
  - **废弃传送门（Ruined Portals）** —— 下界岩平台、黑曜石/哭泣的黑曜石拱门与金块点缀。
  - **试炼密室（Trial Chambers）** —— 凝灰岩砖大厅，内有刷怪笼、可疑的沙砾和奖励箱子。
  - **地下湖泊（Underground Lakes）** —— 深层岩浆湖与中高海拔的水域空腔。
- **真正的 3D 光照。** `CubicLight` 在立方体区块之间传播方块光照；洞穴是真正漆黑的，并会被火把、岩浆、
  灵魂灯笼等光源照亮。立方体区块分段存储真实的天空光照与方块光照半字节（nibble）数据，因此深处洞穴漆黑，
  高空区块明亮。
- **3D 碰撞与射线检测。** `BlockCollisions` 和 `Level.clip` 可以跨立方体区块边界工作，因此在各个方向上的
  移动、挖掘方块和远距离选取都与原版行为一致。
- **原版渲染器。** 网格更新通过原版的 `SectionRenderDispatcher` 推送，不需要也不依赖 Sodium（或其他渲染 overhaul 模组）。
- **紧凑的调色板存储。** 区块以紧凑的调色板二进制格式保存，并带有脏标记（dirty flag），在稳定 60 FPS 的同时
  将内存占用控制在较低水平（约 600 MiB）。

## 配置

打开配置界面（Mod Menu / Forge 配置界面），或者直接编辑通用配置文件即可：

- 开关 `generateUndergroundStructures`（是否生成地下结构）。
- 调整 `undergroundStructureFrequency`（范围 0.0–4.0），让结构分布更稀疏或更密集。

## 仓库结构

- `modern-26.1/` —— Minecraft 26.1.2 / Java 25 实现（Fabric 构建版本 `26.1.x-2026.12.13`）。
  - `modern-26.1/common` —— 加载器无关的核心模块（`cc_core`，独立 Gradle 工程）。
  - `modern-26.1/game` —— 共享游戏逻辑（立方体区块、光照、结构）。
  - `modern-26.1/game-client` —— 共享客户端逻辑（渲染、预测）。
  - `modern-26.1/fabric` —— Fabric 26.1.2 模组构建工程（自带 `gradlew`）。
- `modern-26.2/` —— Minecraft 26.2 / Java 25 实现（Fabric 构建版本 `26.2-2026.12.13`）。
  - 子模块构成与 `modern-26.1/` 相同（`common`、`game`、`game-client`、`fabric`，不含 `forge`）。
- `modern/` —— Minecraft 26.3 / Java 25 实现。
  - `modern/common` —— 加载器无关的核心模块（`cc_core`）。
  - `modern/game` —— 共享游戏逻辑（立方体区块、光照、结构）。
  - `modern/game-client` —— 共享客户端逻辑（渲染、预测）。
  - `modern/forge` —— Forge 26.3 模组（`cubichunks_remake-26.3-2026.12.13.jar`）。
  - `modern/fabric` —— Fabric 26.3 模组（`cubichunks_remake-fabric-26.3-2026.12.13.jar`）。
- `modern-26.4/` —— Minecraft 26.4 / Java 25 实现（架构与 `modern/` 相同）。
  - `modern-26.4/common` —— 加载器无关的核心模块（`cc_core`）。
  - `modern-26.4/game` —— 共享游戏逻辑（立方体区块、光照、结构）。
  - `modern-26.4/game-client` —— 共享客户端逻辑（渲染、预测）。
  - `modern-26.4/forge` —— Forge 26.4 模组（`cubichunks_remake-26.4-2026.12.13.jar`）。
  - `modern-26.4/fabric` —— Fabric 26.4 模组（`cubichunks_remake-fabric-26.4-2026.12.13.jar`）。
- `modern-26.4.1/` —— Minecraft 26.4.1 / Java 25 实现（Fabric 构建版本 `26.4.1-2026.12.13`）。
  - 子模块构成与 `modern-26.1/` 相同（`common`、`game`、`game-client`、`fabric`，不含 `forge`）。
- `OLDCODE/` —— 旧版 Minecraft 1.12.2 源码，仅为历史参考保留。

## 构建

需要 **Java 25**。

```bash
# Forge (Minecraft 26.3)
cd modern/forge && JAVA_HOME=/path/to/jdk-25 ./gradlew build
# Fabric (Minecraft 26.3)
cd modern/fabric && JAVA_HOME=/path/to/jdk-25 ./gradlew build
# Forge (Minecraft 26.4)
cd modern-26.4/forge && JAVA_HOME=/path/to/jdk-25 ./gradlew build
# Fabric (Minecraft 26.4)
cd modern-26.4/fabric && JAVA_HOME=/path/to/jdk-25 ./gradlew build
```

> Windows 提示：上面是 bash 语法。在 PowerShell 中可以先设置 `$env:JAVA_HOME = '你的JDK25路径'`，
> 进入对应目录后运行 `.\gradlew.bat build` 即可。
>
> 其余版本目录（`modern-26.1`、`modern-26.2`、`modern-26.4.1`）目前只包含 Fabric 工程，进入各自的
> `<目录>/fabric` 后运行 `gradlew build`（Windows 为 `.\gradlew.bat build`）即可构建。

输出 jar 文件：

- `modern/forge/build/libs/cubichunks_remake-26.3-2026.12.13.jar`
- `modern/fabric/build/libs/cubichunks_remake-fabric-26.3-2026.12.13.jar`
- `modern-26.4/forge/build/libs/cubichunks_remake-26.4-2026.12.13.jar`
- `modern-26.4/fabric/build/libs/cubichunks_remake-fabric-26.4-2026.12.13.jar`

## 贡献者 / 致谢

- **JavierC** —— Re:Make 原作者与维护者。
- **OpenCubicChunks**（Barteks2x、Robinton 及各位贡献者）—— CubicChunks 最初的创意与灵感来源。
  没有他们的工作就没有这个项目。
- **Gemini** —— AI 辅助开发，代码贡献与优化工作。
- **Doubao（豆包）** —— AI 辅助开发、性能优化与模组开发工具链支持。详见 [CREDITS.md](CREDITS.md)。

## 许可证

基于 **WTFPL-BABE PUBLIC LICENSE** 发布 —— 详见 [LICENSE](LICENSE)。想怎么用就怎么用；注明来源与致谢更佳。

---

**喜欢这片无限延伸的地下世界吗？** [在 Ko-fi 上请作者喝杯咖啡](https://ko-fi.com/javiercplus) ☕
