# TeaNeko MC 模块总览

`org.zexnocs.teaneko.mc` 负责 Folia 插件入口、平台基础能力和具体扩展的组装。目录沿用 Core、App 的功能模块组织方式：先确定能力归属，再在模块内划分扩展契约、指令、状态等职责。

## 模块导航

| 位置 | 主要职责 | 阅读入口 |
|---|---|---|
| `TeaNekoMCPlugin` | 插件启停入口，交接平台生命周期。 | [入口类](TeaNekoMCPlugin.java) |
| `core` | Folia 执行域、初始化、指令适配、内容注册和运行服务。 | [平台核心模块](core/README.md) |
| `feature` | 具体业务模块，组合 Core 与 MC 平台能力。 | [业务扩展模块](feature/README.md) |
| `build` | 在构建期间扫描指令和模型声明，生成插件描述与资源包文档。 | [描述文件生成器](build/TeaNekoPluginDescriptorGenerator.java)、[资源包生成器](build/TeaNekoResourcePackGenerator.java) |

## 阅读顺序

1. [项目结构与扩展边界](../../../../../../../docs/architecture.md)：了解 Core、App、MC 以及业务扩展之间的依赖方向。
2. [平台核心模块](core/README.md)：按职责定位服务、声明接口和运行数据。
3. [扩展基础 API](../../../../../../../docs/extension-foundations.md)：查看初始化、内容声明和运行入口的详细契约。
4. [业务扩展模块](feature/README.md)：查看现有业务的组织位置。

通用能力的阅读入口分别为 [TeaNeko Core](../core/README.md) 和 [TeaNeko App](../app/README.md)。线程约束、资源所有权和扩展接入规则以项目规范及上述专项文档为准。
