# TeaNeko MC 平台核心模块

`org.zexnocs.teaneko.mc.core` 将 Core 通用能力接入 Folia，并为业务扩展提供平台契约。服务与扫描器位于各功能模块根包，子包只划分实际存在的协作职责。

## 模块导航

| 模块 | 主要职责 | 内部组织与入口 |
|---|---|---|
| [handler](handler/) | 连接插件与 Spring，管理上下文创建和关闭。 | `TeaNekoCoreHandler`、`TeaNekoCoreInjection`；`interfaces` 放装配协作接口。 |
| [initializer](initializer/) | 扫描初始化声明，管理依赖启动和逆序关闭。 | 扫描器、生命周期实现位于根包；`api` 放初始化器接口与注解。 |
| [execution](execution/) | 切换 Folia 执行域，维护玩家目录及安全玩家引用。 | `FoliaExecutionService`、`FoliaPlayerDirectory`、在线与已知玩家引用共同维护执行边界。 |
| [world](world/) | 提供可以跨执行域传递的世界位置值。 | `FoliaLocationSnapshot`、`FoliaBlockPosition`。 |
| [command](command/README.md) | 适配 Core 指令、发送者、权限、参数与补全。 | 适配服务和 `FoliaCommandActor` 位于根包；声明在 `api`，补全在 `completion`。 |
| [content](content/) | 汇总业务模块与独立内容声明，发布内容目录。 | `FoliaContentCatalog`；`api` 放 `IFoliaContentModule`。 |
| [item](item/) | 管理自定义物品定义、身份识别和创建。 | `FoliaItemService`；`api` 放 `IFoliaItemDefinition`。 |
| [block](block/) | 管理单格方块实例、事件接入与按需唤醒。 | 服务和监听器位于根包；`api` 放定义及回调数据，`state` 放坐标字段与实例状态。 |
| [recipe](recipe/) | 组织加工配方，生成并提交库存变更计划。 | 服务和计划位于根包；`api` 放配方提供器、匹配器、原料、配方与库存槽位声明。 |
| [menu](menu/README.md) | 管理响应式菜单、输入确认与本地前端模板。 | 会话和按钮位于根包；`api` 声明布局及模板契约，`anvil`、`book` 管理原生交互，`template`、`editor`、`command` 管理外观文件与编辑。 |
| [machine](machine/) | 在普通容器间按配方份数批量转换物品。 | `FoliaBatchProcessor` 与 `FoliaBatchRecipe`。 |
| [logger](logger/) | 将 Core 日志接口接入插件日志。 | `JavaLogger`。 |

## 目录职责

`api` 保存业务扩展需要实现或传递的声明契约，`interfaces` 保存模块服务的协作接口。`block/state` 表达持久状态职责；指令补全继续在 `command/completion` 内按提供器、类型处理器和补全数据组织。

目录边界同时保留实现封装：执行服务与玩家目录共享受控句柄，菜单服务与按钮协作，配方服务创建并提交加工计划。这些类型保持必要的同包关系，不因目录细分扩大可见性。

## 阅读导航

| 目的 | 文档 |
|---|---|
| 理解依赖方向、内容模块和初始化阶段 | [项目结构与扩展边界](../../../../../../../../docs/architecture.md) |
| 使用内容声明、方块状态、加工与菜单接口 | [扩展基础 API](../../../../../../../../docs/extension-foundations.md) |
| 编写平台指令与补全 | [指令扩展](command/README.md) |
| 定位具体业务模块 | [业务扩展模块](../feature/README.md) |
| 返回 MC 总览 | [TeaNeko MC 模块总览](../README.md) |
