# 按功能模块整理 MC 目录

## 范围与原则

参照 Core、App 的功能模块组织方式，整理 MC 源码、测试、包名与文档引用。保持插件入口、单一发布产物、业务行为、生产可见性与持久化标识不变。

服务与扫描器放在模块根，独立扩展声明放在 `api`，明确的状态存取放在 `state`；不统一增加 `service`、`impl` 或 `model` 层。保留执行服务与玩家目录、菜单服务与按钮、配方服务与计划、方块服务与监听器的包内协作。

## 目标归属

| 内容 | 归属 |
|---|---|
| 执行域、玩家目录与玩家引用 | `mc.core.execution` |
| 位置快照与方块坐标 | `mc.core.world` |
| 指令发送者 | `mc.core.command` |
| 内容模块与物品声明 | `content.api`、`item.api` |
| 方块定义及回调数据 | `block.api` |
| 坐标字段与实例字段 | `block.state` |
| 配方声明、匹配器与库存视图 | `recipe.api` |
| Home 业务 | `mc.feature.home`，按需要设置 `command/completion`、`utils` |

Core、App 继续作为当前模块规划的参照，不迁移其既有模块。已有暂存的指令补全及工具类重命名沿用当前目标路径。

## 完成状态

2026-12-03 完成本轮目录整理：迁移 24 个生产类型和 4 个测试文件，同步包名、导入和文档引用。源码主体校验确认迁移未改变方法实现或生产可见性；补齐指令适配器原通配符导入对应的新包引用。新增 MC、平台核心、业务扩展及 Home 四份模块导航，更新根 README、架构说明、扩展接口文档与项目规范。

## 验证结果

- 使用 Java 25 离线执行 `gradlew compileJava test processResources shadowJar --rerun-tasks --console=plain` 成功。
- 26 个测试套件共 129 项测试通过，失败、错误和跳过均为 0。
- 核对最终 `build/libs/TeaNeko-MC-1.0.0.jar` 的 24 个本轮迁移类型及此前 3 个重命名类型；新路径全部存在，旧类和内部类均不存在，编译目录也无相应旧类残留。
- 发布包包含插件入口和自动生成的 `plugin.yml`，名称、版本、`api-version: '26.2'` 与 `folia-supported: true` 符合约定；指令仍为已有的 `home` 和 `teaneko`，未打入 dev 配置。
- 四份模块导航及关联文档共 69 个相对链接有效；旧源码引用、包级协作、源码包路径、空白检查与 `git diff --check` 通过。

后续目录维护参阅 [项目结构](../../architecture.md) 和 [MC 模块导航](../../../src/main/java/org/zexnocs/teaneko/mc/README.md)。

## 验证边界

本轮不部署或启动服务器。`run/plugins` 现有运行包仍包含旧结构，实机测试需在正常停服后使用新 Shadow JAR；不会自动覆盖运行包。
