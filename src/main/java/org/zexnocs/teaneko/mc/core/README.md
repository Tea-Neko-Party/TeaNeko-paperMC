# TeaNeko MC 平台核心模块

`org.zexnocs.teaneko.mc.core` 将 Core 通用能力接入 Folia，并为业务扩展提供平台契约。服务与扫描器位于各功能模块根包，子包只划分实际存在的协作职责。

## 模块导航

| 模块 | 主要职责 | 内部组织与入口 |
|---|---|---|
| [handler](handler/) | 连接插件与 Spring，管理上下文创建和关闭。 | `TeaNekoCoreHandler`、`TeaNekoCoreInjection`；`interfaces` 放装配协作接口。 |
| [initializer](initializer/) | 扫描初始化声明，管理依赖启动和逆序关闭。 | 扫描器、生命周期实现位于根包；`api` 放初始化器、依赖标记和注解。 |
| [execution](execution/) | 切换 Folia 执行域，维护玩家目录及安全玩家引用。 | `FoliaExecutionService`、`FoliaPlayerDirectory`、在线与已知玩家引用共同维护执行边界。 |
| [performance](performance/) | 记录并发布全局区域的 MSPT 与 TPS。 | [FoliaPerformanceService](performance/FoliaPerformanceService.java) 提供最新快照和采样订阅。 |
| [bossbar](bossbar/) | 为全服玩家展示和更新状态条。 | [FoliaBossBar](bossbar/FoliaBossBar.java) 按登录连接管理状态条，可独立刷新玩家可见性。 |
| [spatial](spatial/) | 按世界维护已加载区块的三维空间索引。 | [FoliaSpatialIndex](spatial/FoliaSpatialIndex.java) 提供类型化声明和快照，[FoliaSpatialService](spatial/FoliaSpatialService.java) 负责启动恢复和区块事件。 |
| [world](world/) | 提供可以跨执行域传递的世界位置值。 | `FoliaLocationSnapshot`、`FoliaBlockPosition`。 |
| [command](command/README.md) | 适配 Core 指令、发送者、权限、参数与补全。 | 适配服务位于根包，发送者与上下文在 [api](command/api/)，补全扩展在 [completion/api](command/completion/api/)。 |
| [content](content/) | 汇总业务模块与独立声明，发布内容目录。 | [FoliaContentLoader](content/FoliaContentLoader.java) 装载声明，[FoliaContentCatalog](content/FoliaContentCatalog.java) 实现三个只读接口，`api` 放 `IFoliaContentModule`。 |
| [item](item/) | 管理物品定义、模型绑定、身份识别和创建。 | `api` 放物品定义、注册表、[模型](item/api/FoliaItemModel.java)和[分类](item/api/FoliaItemCategory.java)声明，[interfaces](item/interfaces/) 放 `IFoliaItemDeclarations`。 |
| [block](block/) | [FoliaBlockRuntime](block/FoliaBlockRuntime.java) 管理每轮的单格方块实例、事件接入与按需唤醒。 | `api` 放定义与回调，[storage](block/storage/) 放坐标字段，[state](block/state/) 放实例状态，[interfaces](block/interfaces/) 放 `IFoliaBlockDeclarations`。 |
| [inventory](inventory/) | 共用库存容量计算、顺序写入及失败回滚。 | `FoliaInventoryPacking` 和 `FoliaInventoryChanges`。 |
| [recipe](recipe/) | 编译配方与产物、用途索引，生成并提交机器库存变更计划。 | [api](recipe/api/) 放配方、检索项与原料声明，[interfaces](recipe/interfaces/) 提供声明来源。[station](recipe/station/FoliaStationService.java) 注册工作站配方与原料保护。 |
| [menu](menu/README.md) | 管理响应式菜单、输入确认与本地前端模板。 | 库存布局契约、会话和按钮位于根包，`api` 声明模板契约，`anvil`、`book` 管理原生交互，`template` 管理外观文件与代码绑定。 |
| [render](render/) | 将实物提交后的可见状态转换为分层组合或逐格展示。 | [接入指南](../../../../../../../../docs/block-rendering.md)、[对外声明](render/api/)、[展示服务](render/FoliaRenderService.java)和[可选传输接口](render/bridge/)。 |
| [machine](machine/) | 在普通容器间按配方份数批量转换物品。 | `FoliaBatchProcessor` 与 `FoliaBatchRecipe`。 |
| [logger](logger/) | 将 Core 日志接口接入插件日志。 | `JavaLogger`。 |

## 目录职责

`api` 保存业务扩展需要实现或传递的声明契约，`interfaces` 保存模块服务的协作接口。`block/state` 与方块服务都使用 `block/storage`，坐标字段独立于实例生命周期。

目录边界同时保留实现封装：执行服务与玩家目录共享受控句柄，菜单服务与按钮协作，配方服务创建并提交加工计划。这些类型保持必要的同包关系，不因目录细分扩大可见性。

## 阅读导航

| 目的 | 文档 |
|---|---|
| 理解依赖方向、内容模块和初始化阶段 | [项目结构与扩展边界](../../../../../../../../docs/architecture.md) |
| 使用内容声明、方块状态、加工与菜单接口 | [扩展基础 API](../../../../../../../../docs/extension-foundations.md) |
| 编写平台指令与补全 | [指令扩展](command/README.md) |
| 定位具体业务模块 | [业务扩展模块](../feature/README.md) |
| 返回 MC 总览 | [TeaNeko MC 模块总览](../README.md) |
