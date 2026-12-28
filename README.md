# TeaNeko MC

TeaNeko MC 是面向 Folia 生存服的农业与自动化插件。玩家可以在田间杂交选育双尾麦，再用栽培盆、收集器和仓库搭建自动化工坊。

## 开始游戏

原版客户端接受配套资源包即可游玩，[TeaNeko Render](client-mod/README.md#给玩家) 可选装。输入 `/menu` 打开主菜单，`/guide` 查看教程，`/recipes` 查询配方。

[第一次育种](docs/player-gameplay.md) · [搭建工坊](docs/workshop-quickstart.md) · [传送与回家](docs/player-commands.md) · [暮铃手杖](docs/building-wand.md)

[MC-1.11.0 开发版](docs/changelog/MC-1.11.0.md) 支持在背包里用 [JEI](docs/jei.md) 查询本服的合成和机器配方。

[MC-1.10.0](docs/changelog/MC-1.10.0.md) 支持在机器面板里直接选料，修复了暮铃手杖与投影工具的木棍冲突。26.3 玩家请更新到 [Render 1.4.0](client-mod/README.md#给玩家)，让配方大列表正确识别左右键。

[MC-1.9.0](docs/changelog/MC-1.9.0.md)增加了[木类作物](docs/crop-breeding.md#木类作物与原木)、[碾磨机和提取机](docs/workshop-quickstart.md#碾磨机和提取机)。多余的种袋和收成可以放进[回收机](docs/workshop-quickstart.md#回收机与芽珀)，攒够进度就能领到芽珀。

## 构建与部署

使用 **Java 25** 和 [Folia 26.3 #31](version.properties)。在项目根目录运行以下命令。

```powershell
.\gradlew.bat test processResources shadowJar foliaBootstrap
```

插件和资源包分别生成在 `build/libs/` 和 `build/resourcepack/`。使用工坊、建筑手杖或[铲子快速还田](docs/crop-breeding.md#铲子快速还田)时，须配套构建[独立引导](docs/block-rendering.md#独立引导)。升级前正常停服，备份并核验存档、插件数据和数据库。

[配置与本地调试](docs/development.md) · [启动保护与恢复](deploy/folia/guarded/README.md) · [版本记录](docs/changelog/MC-1.10.0.md)

## 扩展开发

[项目结构](docs/architecture.md) · [扩展 API](docs/extension-foundations.md) · [工坊开发](docs/workshop-development.md) · [菜单](docs/menu.md) · [文案](docs/plan/player-copy-audit.md) · [资源包](resourcepack/README.md)
