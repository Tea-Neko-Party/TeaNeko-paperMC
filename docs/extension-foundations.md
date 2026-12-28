# 扩展基础 API

当前提供物品身份、单格方块生命周期、工作站与机器配方、响应式菜单和按需唤醒等基础能力。扩展通过声明和生命周期回调组合这些入口。[田间杂交与双尾麦](crop-breeding.md#扩展与存档)展示了如何在业务模块中登记物品、方块与配方，并用同一品系生成种苗、外观与观察菜单。杂交架由统一配方声明同时提供工作站匹配、图鉴做法和基肥用途，选育入口用[多册教程](menu.md#主菜单与教程)组织基础教程与两本图鉴。为已有品系增加属性、基因或繁育规则时，使用[作物 ESC 接入指南](crop-esc.md)中的组件和系统声明。

## 源码与包导航

以下包名均以 `org.zexnocs.teaneko.mc` 为前缀。运行服务通常位于功能模块根包，对外声明按需放入 `api`；状态能力放入 `block.state`。完整目录及同包协作边界见 [平台核心模块](../src/main/java/org/zexnocs/teaneko/mc/core/README.md) 和 [项目结构](architecture.md)。

| 用途 | 包位置 | 主要入口 |
|---|---|---|
| 执行域与玩家引用 | `core.execution` | [FoliaExecutionService](../src/main/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionService.java)、`FoliaPlayerDirectory`、在线与已知玩家引用。 |
| [按世界查询空间索引](#按世界查询空间索引) | `core.spatial` | `FoliaSpatialIndex`、`FoliaSpatialEntry`、`FoliaSpatialSnapshot`、`FoliaSpatialService`。 |
| 全局性能与状态条 | `core.performance`、`core.bossbar` | [FoliaPerformanceService](../src/main/java/org/zexnocs/teaneko/mc/core/performance/FoliaPerformanceService.java)、[FoliaBossBar](../src/main/java/org/zexnocs/teaneko/mc/core/bossbar/FoliaBossBar.java)。 |
| 位置快照与方块坐标 | `core.world` | [FoliaLocationSnapshot](../src/main/java/org/zexnocs/teaneko/mc/core/world/FoliaLocationSnapshot.java)、`FoliaBlockPosition`。 |
| 内容模块声明 | `core.content.api` | [IFoliaContentModule](../src/main/java/org/zexnocs/teaneko/mc/core/content/api/IFoliaContentModule.java)。 |
| 物品声明 | `core.item.api` | [IFoliaItemDefinition](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/IFoliaItemDefinition.java)、[IFoliaItemRegistry](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/IFoliaItemRegistry.java)、[FoliaItemModel](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaItemModel.java)。 |
| 方块声明与回调数据 | `core.block.api` | [IFoliaBlockDefinition](../src/main/java/org/zexnocs/teaneko/mc/core/block/api/IFoliaBlockDefinition.java)、实例身份、交互及移除数据。 |
| 世界展示 | `core.render`、`core.render.api` | [FoliaRenderService](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaRenderService.java)、`@FoliaViewModel`、`FoliaBlockView` 和 `FoliaViewSwing`。 |
| 坐标持久字段 | `core.block.storage` | [FoliaBlockField](../src/main/java/org/zexnocs/teaneko/mc/core/block/storage/FoliaBlockField.java) 按世界和方块坐标访问区块字段。 |
| 放置实例状态 | `core.block.state` | [FoliaBlockState](../src/main/java/org/zexnocs/teaneko/mc/core/block/state/FoliaBlockState.java) 增加实例隔离与写前校验。 |
| 配方声明及库存视图 | `core.recipe.api` | [IFoliaRecipeProvider](../src/main/java/org/zexnocs/teaneko/mc/core/recipe/api/IFoliaRecipeProvider.java)、工作站与加工配方、原料条件、检索项和库存槽位。 |
| 库存操作与批处理 | `core.inventory`、`core.machine` | 整份产物装入、库存提交与回滚、普通物品批量加工。 |
| 菜单与编辑器 | `core.menu`、`feature.menueditor` | [平台菜单](../src/main/java/org/zexnocs/teaneko/mc/core/menu/README.md) 及 [管理员编辑器](../src/main/java/org/zexnocs/teaneko/mc/feature/menueditor/README.md)。 |

业务扩展放入自己的 `feature.<模块>`，在模块内组织声明、服务、指令与补全；已有业务的目录示例见 [Home 模块](../src/main/java/org/zexnocs/teaneko/mc/feature/home/README.md)。

## 接入与初始化

将扩展放入项目根扫描包 `org.zexnocs`。一个 `IFoliaContentModule` Bean 可以通过 `items()`、`blocks()`、`recipes(items)` 批量贡献相关声明；也可以单独注册 `IFoliaItemDefinition`、`IFoliaBlockDefinition` 和 `IFoliaRecipeProvider` Bean。两种方式进入同一目录和校验流程，同一声明不要重复登记。模块与内容使用各自唯一的 `NamespacedKey`。

[FoliaContentLoader](../src/main/java/org/zexnocs/teaneko/mc/core/content/FoliaContentLoader.java) 在构造时接收 Spring 注入的模块、物品、方块和配方提供器。初始化时合并声明，校验成功后一次性发布到 `FoliaContentCatalog`。物品、方块和配方服务只读取目录，不参与收集扩展。

声明收集、物品校验、方块绑定和配方编译各自占用一次登记。扩展回调在锁外执行，不能再次启动正在登记的服务。若期间关闭，返回后撤销本次结果并释放已绑定的资源。失败后可显式重试，配方重建失败时仍可读取此前发布的完整索引。

定义可注入 `FoliaBlockService` 等运行服务。构造器、`items()` 和 `blocks()` 只准备声明。物品注册完成后调用 `recipes(items)`，此时可以创建带身份的产物。扩展使用容器中的服务和注册表，交互时无需扫描 Bean。

业务扩展需要增加内容时优先贡献声明。物品、方块、配方模块的 `interfaces` 包定义了运行服务读取声明的入口，默认由同一个内容目录提供。重复实现这些入口会导致提供者冲突。[依赖表](architecture.md#内容模块组织)列出各服务实际读取的契约。

模块最小契约见 [IFoliaContentModule](../src/main/java/org/zexnocs/teaneko/mc/core/content/api/IFoliaContentModule.java)。[组合验证示例](../src/test/java/org/zexnocs/teaneko/mc/core/block/FoliaContentIntegrationTest.java) 使用测试模块串起物品、方块、配方、持久进度与卸载恢复，不会向生产注册示例玩法。

| 基础组件 | 初始化优先级 | 依赖及职责 |
|---|---:|---|
| `FoliaPlayerDirectory` | 1000 | 玩家身份与连接快照 |
| `FoliaExecutionService` | 900 | 统一执行域及可观察调度阶段 |
| `FoliaContentLoader` | 800 | 合并独立声明与模块，向 `FoliaContentCatalog` 发布快照，配方工厂延后执行 |
| `FoliaItemService` | 700 | 完整校验物品声明后发布身份注册表 |
| `HybridReloadService` | 690 | 依赖执行域和物品注册表，核验通用种袋的实际产物并开放[规则检查和重载](breeding-rules.md) |
| `FoliaRecipeService` | 650 | 物品服务就绪后编译全部配方，发布按标识、产物、用途和加工范围建立的索引 |
| `FoliaStationService` | 640 | 依赖物品注册表和配方服务，注册工作站配方与特殊原料保护监听器 |
| `FoliaBlockService` | 600 | 验证方块载体与放置方式，接入事件和已加载区块恢复 |
| `FoliaMenuTemplateService` | 550 | 依赖执行域服务，异步加载并监听模板目录 |
| `FoliaMenuService`、`FoliaAnvilMenuService`、`FoliaBookMenuService` | 500 | 依赖执行域服务，分别管理库存、铁砧与书本会话 |
| `FoliaTemplatedMenuService` | 460 | 依赖库存菜单和模板服务，绑定代码声明与刷新中的窗口 |
| `FoliaMenuEditorService` | 450 | 依赖执行域和模板服务，维护管理员窗口和草稿 |
| `FoliaItemBrowser` | 450 | 依赖物品注册表、配方服务和菜单会话，构建玩家图鉴和管理员预览目录 |
| `RtpService`、`TpaService` | 150 | 依赖执行域和玩家目录，分别维护随机传送冷却与玩家传送请求 |
| `CropEvents` | 0 | 依赖方块服务、物品注册表和工作站服务，处理施肥、育种田保护、旧种子说明更新与首次拾种的配方解锁提示 |
| `FoliaSpatialService` | 0 | 依赖执行域服务，登记空间索引并恢复已加载区块 |
| `FoliaPerformanceService`、`FoliaPerformanceBar` | 0 | 采样服务依赖执行域服务，性能条依赖采样服务 |

新增初始化器使用 `@TeaNekoInitializer(dependsOn = ...)`。例如，读取已注册物品的组件可声明 `@TeaNekoInitializer(dependsOn = IFoliaItemRegistry.class)` 并通过构造器注入该接口。

业务接口继承 [IFoliaInitializerDependency](../src/main/java/org/zexnocs/teaneko/mc/core/initializer/api/IFoliaInitializerDependency.java)。默认由初始化器自身提供接口。若独立的只读对象实现该接口，初始化器可覆写 `publication()` 返回已经注入的对象，参见 `FoliaContentLoader`。扫描阶段不能在该方法中初始化资源或访问运行状态。普通 Bean 需由初始化器显式发布才能作为启动依赖。具体类依赖仍指向初始化器本身。

同一提供者的不同接口合并为一项依赖。缺失、多个提供者、重复声明同一类型、自依赖或循环都会令本次扫描失败。依赖就绪后才比较优先级。可选依赖失败会跳过消费者，必须组件无法就绪则逆序回滚。重扫失败保留已发布的完整计划，正在运行的组件不会重新启动。 `publication()` 不得重入扫描。若启动回调请求关闭，当前回调退出后终止后续初始化，已启动的组件由启动流程统一逆序释放。

`FoliaStationService` 是必需初始化器。即使没有工作站配方，已发放的特殊物品也需要保护。内容目录、物品身份或配方编译失败导致保护无法安装时，插件停止启用。服务未就绪或已关闭时入口明确失败。所有可复用声明应保持稳定，并允许不同区域并发读取。项目层次与资源归属见 [项目结构](architecture.md)。

`FoliaExecutionService` 在 Global、Entity、Region 和 Async 操作中恢复提交时的 `TaskScope` 标记。传送、菜单确认和方块唤醒被替换时的后续阶段也按分支交接。外部阶段在注册回调前用 `ScopedStage.from(stage)` 接入，只能交付回调或执行器时使用 `TaskContext.capture()`。详见[跨线程交接](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#跨线程交接)。标记只用于识别调用关系，访问玩家或方块仍须进入相应执行域。

实体调度保持一个游戏刻的延迟，排队期间保留可取消的 Folia 句柄。玩家退休、取消和关闭都结束对应请求。传送交给服务端后只撤回本插件的回执观察。菜单动作默认借用，点击独占的操作可用 `withOwnedAction` 或模板的 `ownedAction` 绑定，见[菜单](menu.md)。需要同时撤回外部工作的扩展应明确交付取消权，见[取消与期限](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#取消与期限)。

## 全局性能与 BossBar

`FoliaPerformanceService` 每 20 个全局刻采样一次。Folia 26.3 #31 按调用所在区域提供指标，全服共用 **Global Region** 的读数。MSPT 取近 5 秒的平均每刻耗时，单位为毫秒。TPS 取近 1 分钟的平均每秒刻数。各玩家所在区域独立运行，读数不代表所有区域的平均值或最慢区域的负载。

需要性能数据的初始化器声明 `@TeaNekoInitializer(dependsOn = FoliaPerformanceService.class)` 并注入该服务。任意执行域可用 `latest()` 读取最近一次快照，首轮采样前和关闭后返回空。服务只在内存中保留最新一轮。需要跟随刷新时，在全局区域调用 `onSample(listener)`，每轮回调收到同一份快照。回调在全局区域执行，使用方关闭时释放返回的订阅句柄。

展示其他内容时，业务模块持有自己的 `new FoliaBossBar(execution, players, logger)`，在全局区域周期调用 `update(title, progress, color)`。标题为 Adventure `Component`，进度为 0 到 1，颜色使用 `BossBar.Color`。新连接在下次刷新时加入。内容相同时跳过已显示的连接，慢区域只保留最新内容。结束时先停止数据来源，再在全局区域调用 `close()`。

正常关闭展示时，执行域服务向仍在线的原连接提交隐藏操作。单独停用插件时，Folia 已拒绝插件任务，`FoliaExecutionService` 将一次撤回操作移交原连接的实体调度器。实体退休后结束清理，重新登录的连接不受影响。整服停止时由连接关闭清除界面，不再登记任务。升级 Folia 时需复核 26.3 服务端公开的 `taskScheduler.schedule` 入口，并用在线玩家分别验证停用插件和停服。

需要按玩家控制显示时，构造器的第四个参数可传入 `Predicate<Player>`。首次投递时在玩家实体域读取一次。设置变化后在同一实体域调用 `refreshVisibility(player)`，立即隐藏或恢复最新内容。已隐藏的连接不再接收周期更新，其他状态条不受影响。

[性能条](../src/main/java/org/zexnocs/teaneko/mc/feature/performance/FoliaPerformanceBar.java)默认开启。玩家输入 [`/tpsbar`](../src/main/java/org/zexnocs/teaneko/mc/feature/performance/command/FoliaTpsBarCommand.java) 切换自己的显示状态，无需参数。权限 `teaneko.tpsbar.use` 默认开放。选择保存在玩家 PDC 的布尔字段 `teaneko:performance/tpsbar_visible`，随玩家数据正常保存和恢复，未设置时按开启处理。

性能条标题中的 MSPT 和 TPS 保留两位小数。进度按标题中的 TPS 计算，20 TPS 为满条。原始 MSPT 超过 50 毫秒时转红，其余时间为绿色。标题、进度和颜色均未变化时跳过重复投递，采样服务仍向其他订阅者提供原始精度。服主可在 `plugins/TeaNekoMC/i18n/zh_cn/performance.json` 覆盖[内置标题与指令提示](../src/main/resources/i18n/zh_cn/performance.json)。修改标题时保留 `performance.global` 键和 `{mspt}`、`{tps}` 两个参数，下次启动生效。

## 注册和创建自定义物品

`IFoliaItemDefinition` 声明稳定的 `key()`、正整数 `version()` 和 `createStack()`。平台初始化时调用工厂校验材料，之后每次创建取得独立副本，填写数量及身份。工厂可能被不同区域并发调用，只能创建本次调用拥有的物品，不访问世界、玩家或共享库存。

物品实现类可以用 `@FoliaItemModel` 选择外观。初始化时解析目标类型的注解，创建时只在副本上应用已保存的模型。多个身份可以引用同一个模型，未声明时保留工厂外观。`iconTemplate` 让主图和变体共用底图，`stages` 与 `stageTemplate` 为每个形态生成阶段模型。模板只在构建时使用，见[共用种子袋](../resourcepack/README.md#共用种子袋)。

`IFoliaItemRegistry` 提供两份只读分类快照。[物品浏览器](menu.md#物品浏览器)在初始化阶段合并[分类图标声明](../resourcepack/README.md#分类与图标)，翻页按需调用 `create(key, 1)`，无需重新扫描类型。

| 快照 | 收录条件 | 使用方 |
| --- | --- | --- |
| `modelCategories()` | 带模型的全部注册物品，按 `category` 分组 | 管理员模型预览 |
| `recipeCategories()` | 显式指定非空 `recipeCategory` 的注册物品 | 玩家图鉴分类和「全部物品」 |

只声明模型的测试物品默认不会出现在玩家目录中。原版原料和产物仍由具体配方提供。自定义 `IFoliaItemRegistry` 实现升级时须实现 `recipeCategories()` 并重新编译，无公开物品时返回空表。

运行时可以组合已登记的工厂。同一次同步创建中，若 A 调用 B 后又要求创建 A，平台会报告循环涉及的物品标识。调用结束后标记随分支释放，其他区域独立创建相同物品不受影响。

```java
// itemKey 来自已注册的扩展定义；生成的物品由当前调用方独占。
ItemStack created = items.create(itemKey, amount);
Optional<NamespacedKey> identified = items.keyOf(created);
```

内容和配方的 `recipes(IFoliaItemRegistry items)` 以及原料匹配器共用物品注册表。注入该接口可创建物品、查询已注册标识与版本，并区分普通、已知和损坏的物品身份。直接使用时需在物品服务就绪后调用。

`FoliaItemService.create` 只接受已注册标识和堆叠上限内的正数数量。平台使用插件命名空间下的 `item/type` 与 `item/version` PDC 字段，物品定义不得预写这些保留字段。外观、名称和其他数据组件由扩展工厂提供，运行期间不能改变已声明的载体材料。

`keyOf` 对普通物品返回空，对损坏标记、未知身份、版本不符或材料不符明确抛出。`hasIdentity` 只判断是否存在任一平台身份字段，损坏或暂未注册的物品也返回真，适合从普通原料匹配中排除。平台当前不自动升级旧物品格式；版本迁移由扩展显式处理。

## 在当前区域访问已加载的方块

`FoliaBlockPosition` 使用世界 UUID 和三个整数坐标标识方块，适合保存、作为集合键或传给异步业务。可在原有区域回调中用 `FoliaBlockPosition.capture(block)` 捕获位置。负坐标也按 Minecraft 的区块划分计算。

`FoliaExecutionService.visitLoadedBlock(world, position, action)` 面向已经持有目标区域的调用方。它在当前回调内检查服务状态、世界身份、区域归属和高度，然后查询区块加载状态。当前区域内的区块未加载时返回 `false`；世界不符、高度越界或未持有目标区域时抛出异常。访问没有活动区域的位置也会触发归属错误。回调内使用的 `Block`、`World` 和库存活对象仅在所属执行域有效。

该方法不提交调度任务，也不请求加载区块。需要切换区域时，`runAtBlock(position, action)` 从任意执行域接收位置快照，在 Global 解析世界后进入目标 Region；世界或区块不可用时以取消结束。`runAtBlockLater(block, delayTicks, action)` 从当前所属区域安排一次延迟回调，到期重新读取位置，只在回调期间借用方块。

`forEachLoadedChunk(action)` 用于启动或显式恢复：先读取已加载区块坐标快照，再到各自 Region 复核加载状态并调用。它不负责识别自定义方块，区块加载期间的重复恢复由使用方去重；`FoliaBlockService` 已为自己的生命周期处理这一点。以上入口均不主动加载缺失区块。

需要主动加载远处区块时，使用 [FoliaExecutionService](../src/main/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionService.java) 的 `supplyAtChunk(snapshot, eligible, action)`。`eligible` 在区域内筛选边界和连接状态，只能读取无需加载目标区块的信息。区块未加载时服务异步请求生成，回执到达后重新调度并复核归属、加载状态和条件。`action` 返回不可变查询结果，不能将方块或世界活对象交给下一阶段。[随机传送](../src/main/java/org/zexnocs/teaneko/mc/feature/rtp/RtpService.java) 使用该接口逐次检查落点。

目录发布的 `FoliaOnlinePlayerRef` 带连接标识，指令发送者和在线玩家参数均绑定本次登录。两参数构造器仍可用于只按 UUID 查找的操作。传送到其他玩家身边时，在目标玩家的实体执行域捕获位置，再用 `teleportPlayer(player, snapshot, allowed)` 在移动方的实体执行域复核条件。见[玩家传送请求](../src/main/java/org/zexnocs/teaneko/mc/feature/tpa/TpaService.java)。

## 接入单格方块生命周期

需要在放置或拆除前预留业务资源时，同时实现 `IFoliaBlockGuard`。可取消阶段只做内存判定和预留。最终取消、`canBuild=false` 或其他放置条件改变时，按原票号释放或标为待核。嵌套分派按事件分别处理。`onPlaced` 在真实实例产生后接管登记，`onRemoved` 不能再发放已经由平台交付的掉落。跨区限额和恢复实例见[工坊开发指南](workshop-development.md)。


`FoliaExecutionService.visitOwnedPlayer(reference, action)` 供玩家发起的同步事件短暂借用玩家。只有在线、连接匹配且当前区域持有玩家时才调用动作并返回 `true`。动作接收绑定本次连接的引用和玩家，回调以外只传递引用。其他执行域需要通过 `runForPlayer` 等入口调度。

默认情况下，`IFoliaBlockDefinition` 使用与物品定义相同的标识，`carrier()` 必须是同键物品的可放置方块材料。

对[育种田](crop-breeding.md#扩展与存档)这类在原有地形上登记的方块，覆写 `programmaticOnly()` 返回 `true`。这种定义只需声明非空气的方块载体，不要求同键物品。扩展在目标区域完成交互授权和环境检查，再调用 `attach(block, type, null)`。平台拒绝用放置物登记这类方块，扩展负责处理材料的扣除和失败撤销。

`FoliaBlockService` 为每次放置生成 `FoliaBlockInstance`，其中包含类型、实例 UUID 和存档时的载体。迟到的工作应核对实例，避免把同一坐标后来放置的方块当作旧实例。

现场恢复需要核对可能丢失的业务索引时，可在目标 Region 调用 `FoliaBlockService.findAll(chunk, type)`。它只读取这一已加载区块的持久身份字段，返回指定类型的位置和实例快照，包含尚未激活的实例。条目损坏时报告位置并中断本次查询。调用方应保留待核状态，不能把查询失败当成区块为空。常规交互已有位置，沿用 `find(block)`。

| 回调 | 执行域 | 用途 |
|---|---|---|
| `placementProblem` | 方块所属 Region | 可撤销放置阶段只读检查，返回空值放行，返回中文原因则取消并反馈。程序化登记由调用方自行检查 |
| `onPlaced` | 方块所属 Region | 身份写入后初始化字段。物品放置时提供单件副本，程序登记时可为空 |
| `onLoaded` | 方块所属 Region | 恢复已存实例，读取状态并按需重新唤醒 |
| `onInteract` | 方块所属 Region | 处理主手右键。输入包含玩家引用、蹲伏状态和 `itemAllowed`。使用手持物前须确认该值允许 |
| `drops` | 方块所属 Region | 在可取消的破坏阶段读取状态并准备全部掉落 |
| `onRemoved` | 方块所属 Region | 身份解除后清理业务字段与实例资源 |
| `onUnloaded` | 方块所属 Region | 释放已激活实例的运行期资源，保留持久状态 |
| `close` | Global 生命周期 | 幂等释放定义拥有的运行期资源 |

若物品的原版放置载体与落地后的碰撞要求不同，可在 `IFoliaBlockDefinition.installedData` 返回另一种非空气方块的数据，默认保持原状。平台在新登记及恢复仍用放置载体的实例时调用。恢复前由扩展检查业务配对，返回新载体时保留原实例编号和业务字段。身份写入或新放置回调失败会还原旧载体。后续核验用实例上的 `carrier()`，放置校验用定义上的 `carrier()`。

放置、交互和破坏事件尊重入口的取消结果。有放置物的方块默认掉落同键物品，创造模式不掉落。载体固定在当前坐标，活塞不能搬运带平台身份的方块。框架还处理区块加载/卸载、爆炸、烧毁、自然消退和实体替换等入口。爆炸保留服务端原版掉落规则，平台只清理身份，不自动返还自定义物品；其他非玩家破坏入口同样不自动生成自定义掉落。只支持单格声明，多格结构需要扩展自行编排。

`attach(block, type, sourceItem)` 只给已经存在的载体登记身份，不放置原版方块，也不代做权限检查。实际物品会以数量一的独立副本进入 `onPlaced(block, instance, sourceItem)`；程序化登记没有来源时显式传 `null`。扩展在回调中提取需要的耐久、附魔或自定义数据保存为自己的状态，不长期缓存物品副本。平台不自动序列化整个来源物品。

`drops(block, instance, defaultItem)` 默认返回同键工厂物品。仅程序登记的方块默认无掉落，覆写时直接提供掉落列表，不调用 `defaultItem`。扩展可读取自身字段并保留个体数据，空列表表示不掉落。此阶段可能被后续保护插件取消，不能消费业务状态。平台准备并校验独立副本，只有最终破坏事件确认且实例一致时才解除身份并交付。准备失败会取消破坏，创造模式和禁止掉落的事件不调用掉落工厂。

`detach(block, reason)` 只解除身份并调用移除回调，实际方块改变与掉落由调用方完成。`find(block)` 能读出暂未注册类型的持久身份；损坏格式会抛出并保留原记录。直接修改世界的其他扩展应显式调用这些入口；未经事件的同材质覆盖不能仅靠材质比较识别。

身份变更期间，`onPlaced` 或 `onRemoved` 不能在同一位置再次挂接或解除身份。需要替换时，在回调退出后通过正确的 Region 执行域重新校验再处理。字段读写与调度唤醒仍遵循各自契约。

`onPlaced` 失败时平台撤销身份，扩展已经写入的业务字段和已创建的资源须自行回滚。方块身份、业务字段、物品消费和世界存档之间没有跨系统原子事务。定义可能同时处理多个 Region 的回调，关闭也可能与已进入的回调重叠，扩展必须协调其共享资源；`close` 不能直接访问区域世界对象。

## 为方块提供外观

[一次声明接入两端](examples/render/README.md)提供两个独立示例。新方块定义只需在具体类上声明单个默认朝向的静态基础 `@FoliaViewModel` 即可自动绑定。动态外观由定义或独立 Bean 实现 [IFoliaBlockViewProvider](../src/main/java/org/zexnocs/teaneko/mc/core/block/api/IFoliaBlockViewProvider.java)，显式提供器优先。所属 Region 提交实物状态后调用 `FoliaBlockService.refreshView(block, instance)`。平台自动处理登记、恢复和移除。

对需要自行管理快照或触发摆动的扩展，继续在所属 Region 内完成状态写入后，调用 `FoliaRenderService.show` 提交基础模型和可选部件。拆除时用 `remove` 传入原实例 UUID，区块恢复时重新发布当前外观。把效果参数留空即可避免补播动画。上方另有独立方块时，使用该方块自己的坐标和实例。

[方块展示接入指南](block-rendering.md#扩展接入)给出独立模型、拼接边框、分层堆叠和阶段部件的写法。业务模块持有实物身份，网格编号和展示编号由渲染模块管理。

## 给普通方块保存状态

`FoliaBlockField<T>` 通过扩展提供的 `NamespacedKey` 和 `PersistentDataType` 描述一个字段。可在初始化时创建并复用字段描述，读写时传入当前区域借用的已加载区块和 `FoliaBlockPosition`。字段值保存在该区块的持久数据容器（PDC）中，可以用于没有方块实体的普通方块。

- `read` 返回当前位置的可选值。`write` 写入或替换该位置的字段，`remove` 只删除该字段。同一坐标可分别保存类型标识、时间等独立数据。
- 已知坐标时直接按键读写。`positions(chunk)` 用于在区块加载等低频入口找回该字段的位置，返回不可变快照。它遍历当前区块的 PDC 键，无需遍历区块内的方块。
- 字段随坐标保存。方块被拆除、替换或移动时，由拥有该字段的扩展删除或迁移记录；下次使用前应核对当前位置的实际方块。字段名和持久类型属于扩展的存档约定。扩展在同一命名空间下直接操作区块 PDC 时，应为这些字段保留 `block/<十位十六进制坐标>/<字段路径>` 格式的键。

## 按世界查询空间索引

[FoliaSpatialIndex](../src/main/java/org/zexnocs/teaneko/mc/core/spatial/FoliaSpatialIndex.java) 为每个世界 UUID 维护一棵三维[动态 KD 树](../src/main/java/org/zexnocs/teaneko/core/framework/README.md#7-spatial)。索引仅包含已加载区块中的记录。世界名、客户端展示和区块加载票都不参与索引维护。

### 声明和恢复

在 Spring 扫描范围内的配置类中声明一个索引 Bean。以下示例直接读取已有的字符串字段。持久键由扩展维护，索引标识必须唯一。相同类型有多个 Bean 时，用 Spring `@Qualifier` 区分注入点。

```java
private static final NamespacedKey KEY = new NamespacedKey("example", "site");
private static final FoliaBlockField<String> SITE = new FoliaBlockField<>(KEY, PersistentDataType.STRING);

@Bean
public FoliaSpatialIndex<String> sites() {
    return new FoliaSpatialIndex<>(KEY, SITE);
}
```

也可以传入 `chunk -> Collection<FoliaSpatialEntry<T>>` 形式的读取器，由扩展从现有存档提取该区块的全部记录。读取器在所属 Region 同步执行，禁止阻塞、跨区访问、保留区块或反过来修改索引。条目由 `FoliaBlockPosition` 和不可变值组成，可以保存实例 UUID 或只读摘要。同一坐标的不同值分别登记，位置和值均相等的条目只保留一次。

需要在初始化器中使用索引时，声明 `@TeaNekoInitializer(dependsOn = FoliaSpatialService.class)` 并直接注入对应的索引。所有声明共用一次已加载区块枚举和一组事件监听器。没有声明时不扫描也不监听。启动扫描期间快照只包含已恢复的区块。需要等待这次枚举的调用方可组合 `FoliaSpatialService.recovery()`，禁止阻塞等待。该阶段不等待今后才加载的区块。损坏记录会使本次枚举阶段异常结束，其他区块和索引仍会继续恢复。修复数据后在所属 Region 显式调用 `index.refresh(chunk)`。

### 存档变更与查询

在所属 Region 提交存档后，同一回调中同步该区块的差量。下面的 `index` 是注入的 `sites`，`position` 属于当前 `chunk`。

```java
var old = SITE.read(chunk, position)
        .map(value -> new FoliaSpatialEntry<>(position, value));
SITE.write(chunk, position, newValue);
index.update(chunk, old.stream().toList(), List.of(new FoliaSpatialEntry<>(position, newValue)));
```

删除时先移除持久字段，再将原条目放入删除集合，新增集合传 `List.of()`。批量修改后也可以用 `index.refresh(chunk)` 整块重读。区块内先删后加，一次性发布。错误的世界、区块或高度会拒绝整批变更。首次写入早于启动扫描时会先核对该区块存档。不同区块独立提交，跨区移动不提供跨区原子性。

```java
var view = index.snapshot(position.worldId());
var nearest = view.nearest(position);
var covered = view.anyWithin(position, 8);
var nearby = view.within(position, 8);
var inside = view.range(minPosition, maxPosition);
```

- 快照可在任意执行域取得，查询全程只读内存。球形查询使用方块三维直线距离，包含圆心和边界。长方体的上下界也包含在内。等距最近邻任选一个，结果没有业务排序。大范围遍历和后续计算放入 Async。
- 一份快照始终对应同一版本，卸载后仍可读到旧记录。长期保存快照会延迟旧节点的回收。操作实物前通过 `FoliaExecutionService.runAtBlock` 等入口在目标 Region 复核加载状态与实例身份。查询和维护均不强制加载区块。
- 区块卸载只从运行期索引移除该区块的成员，世界卸载和插件关闭会撤销相关任务。重新加载或服务器重启时从业务存档恢复，树形和删除标记无需持久化。较大失衡子树的常规重建由 Async 合并执行，旧版本无法覆盖新写入。Core 的深度保护仍可能同步重建过深的路径。

## 绑定一次放置的状态

`FoliaBlockState<T>(blocks, fieldKey, persistentType)` 在坐标字段基础上加入实例 UUID 隔离，适用于属于某次放置的进度和个体属性。读写均在所属 Region 进行，字段描述只持有服务与类型信息。

```java
var progress = new FoliaBlockState<>(blocks, progressKey, PersistentDataType.INTEGER);
progress.write(block, instance, completed);
Optional<Integer> saved = progress.read(block, instance);
```

`write` 复核当前位置的身份和载体，旧实例不能写入新实例的位置。`read` 与 `remove` 只访问传入实例自己的字段，允许 `onRemoved` 在身份解除后读取并清理旧数据。扩展应在移除和放置失败时清理自己拥有的字段；卸载通常保留数据。持久类型错误明确传播，平台不把损坏数据当作空值，也不提供通用格式迁移。

## 配方声明与原料保护

将 `IFoliaRecipeProvider` 注册为 Spring Bean，或在现有 `IFoliaContentModule` 覆写 `recipes(items)`。两者均在物品服务就绪后返回 `Collection<? extends IFoliaRecipe>`，同一集合可混合工作站与机器配方。已有仅返回 `Collection<FoliaProcessingRecipe>` 的提供器可以继续使用。下列参数、配方标识和注册物品均由扩展提供，示例不会自动加载。

```java
IFoliaRecipeProvider provider = items -> {
    var part = FoliaIngredientMatchers.custom(inputKey);
    var paper = FoliaIngredientMatchers.material(Material.PAPER);
    return List.of(
            FoliaStationRecipe.shaped(craftingId, items.create(outputKey, 1),
                    Map.of('A', part, 'P', paper), " A ", "PPP"),
            new FoliaProcessingRecipe(processingId, scope,
                    List.of(new FoliaIngredient(part, 2, true), new FoliaIngredient(paper, 1, false)),
                    List.of(items.create(outputKey, 1))));
};
```

[FoliaStationRecipe](../src/main/java/org/zexnocs/teaneko/mc/core/recipe/api/FoliaStationRecipe.java) 构造器入口如下。工作站配方的原料每格消耗一件，单次产物必须能装入一个物品堆。

| 工厂方法 | 声明约定 |
|---|---|
| `shaped(id, result, symbols, rows...)` | 一到三行、每行一到三格的等宽图案，空格表示空槽。允许平移和水平镜像，不能保留整条空白外边 |
| `shapeless(id, result, conditions...)` | 一到九项条件，重复原料分别占格，候选重叠时重新分配可用槽 |
| `cooking(id, station, result, input, experience, ticks)` | 使用 `Station.FURNACE`、`BLAST_FURNACE`、`SMOKER` 或 `CAMPFIRE`，经验非负，刻数为正 |
| `stonecutting(id, result, input)` | 切石机，一种输入条件 |
| `smithing(id, result, template, equipment, addition)` | 固定产物的锻造转换，按模板、装备和添加材料声明，不从原装备继承数据组件 |

两种配方共用 [FoliaIngredientMatchers](../src/main/java/org/zexnocs/teaneko/mc/core/recipe/api/FoliaIngredientMatchers.java)。

- `material(material)` 按普通材料匹配，允许改名等组件差异，排除平台身份。
- `plain(material)` 匹配原版默认物品的完整组件，排除改名及平台身份。
- `exact(stack)` 复制样本并按完整组件匹配，样本数量不参与匹配。
- `custom(key)` 接受指定注册身份，核对材料与数据版本。声明引用了未知身份会在初始化时失败。
- `anyOf(...)` 接受多个候选条件中的任意一种。

自定义 `IFoliaIngredientMatcher` 在 `examples(items)` 中返回候选样品。平台在编译时校验样品能匹配该条件，为每个槽单独收集允许的特殊身份，运行时仍检查实际输入。工作站每个条件至少需要一个样品。没有样品的旧机器条件只能使用普通物品，在图鉴中显示「自定义条件」，无法按该条件反查原料。需要接收特殊物品的旧匹配器请改用 `custom(key)` 或补齐样品。匹配器可能在多个区域并发执行，不能修改物品或访问玩家、世界和外部存储。

### 注册、合成与查询

`FoliaStationRecipe.shaped(...)` 或 `shapeless(...)` 返回的声明可追加 `.workbenchOnly()`。此限制只允许工作台九格制作，背包四格及原版合成器均拒绝。图鉴也按该标记说明制作场所。原有配方不调用此方法时沿用原范围。


- `FoliaRecipeService.entries()` 按配方标识排序，机器与工作站的标识必须全局唯一。所有原料和产物校验成功后才发布完整索引，重建失败保留上一份完整快照。
- `FoliaStationService` 在全局生命周期检查服务端重名后批量注册，禁止覆盖已存在的配方。失败时撤回本轮监听和已写入的配方，停用时旧原料谓词失效。修改工作站声明后需重启服务端，单独重建查询索引不会重装服务端配方。
- 物品只要携带平台身份或版本字段，就不能进入未声明的原版和第三方配方。缺失字段、错误版本或未知身份同样受保护。只设置同款名称或模型的原版物品按普通材料处理。
- 玩家背包、工作台、锻造台和切石机在预览或选配方以及取出时检查实际原料。自动合成器和烧制在方块事件中检查。带身份的物品也不能作为普通熔炉燃料。工作站匹配后仍由服务端完成扣料与产出。平台不接管其他插件自行直接修改库存的逻辑。
- [图鉴](menu.md#物品浏览器)与执行路径共用声明。`producing(item)` 查产物，`using(item)` 查消耗品、催化剂及备选，每条配方只出现一次。用 `new IFoliaRecipeItem.Registered(key)` 查注册物品，或 `new IFoliaRecipeItem.Vanilla(Material.PAPER)` 查插件配方中的普通纸。普通物品按材料归类，具体组件要求看配方样品。图鉴不导入原版配方全集。
- [JEI 配方目录](jei.md#新增配方)与原有声明一起编译。`FoliaRecipeService.catalog()` 只含公开展示所需的数据。加工 `scope` 对应公开机器时，`using()` 也能按机器查询加工方法。机器不会加入配方原料。

## 多原料与多产物加工

`FoliaProcessingRecipe` 的加工范围 `scope` 由扩展定义。`recipes(scope)` 返回按标识排序的不可变列表，`find(id)` 仅查询机器加工规则。

`FoliaIngredient` 声明匹配器、正数数量及是否消耗。数量可以跨槽凑齐，`consumed = false` 表示催化剂，其数量仍被占用，不能同时分给另一个输入。

候选条件可以重叠，分配会重新安排已占用原料，避免因声明顺序误判缺料。输出列表包含全部产物及返还容器，构造和读取时均复制物品。输入列表允许为空，输出必须非空；是否允许无输入加工由扩展自己的业务规则决定。

```java
// 此提供器须由扩展注册为 Spring Bean；标识和物品样本均由扩展提供。
IFoliaRecipeProvider provider = items -> List.of(new FoliaProcessingRecipe(
        recipeKey, scope,
        List.of(new FoliaIngredient(FoliaIngredientMatchers.custom(inputKey), required, true),
                new FoliaIngredient(FoliaIngredientMatchers.exact(catalyst), 1, false)),
        List.of(items.create(outputKey, produced), returnedContainer)));
```

调用方用 `FoliaInventorySlots` 明确选择输入和输出槽。同一个库存可以划分为互不重叠的两组槽；两个不同视图背后也必须是物理上互不重叠的储物空间。`storage(inventory)` 仅适用于全部槽位均可自由储物的普通容器，专用槽位由调用方显式选择并遵守其存放规则。

```java
// 两次调用都必须处于同时拥有输入和输出库存的执行域，服务不会自行切换线程。
var inputs = FoliaInventorySlots.of(inventory, 0, 1, 2);
var outputs = FoliaInventorySlots.of(inventory, 6, 7, 8);
var planned = recipes.plan(scope, inputs, outputs);
if (planned.isPresent()) {
    boolean completed = recipes.commit(planned.get(), inputs, outputs);
    // completed 为 false 时库存条件已变化，下次加工需要重新生成计划。
}
```

`plan` 只计算当前范围内首条可完整加工的规则，不修改库存。全部原料、催化剂及产物空间都满足才返回计划；过量堆叠的输入保持原样。`commit` 复核注册版本、所有读取槽位及输出堆叠上限，每个计划最多尝试一次，不能重复提交。库存发生变化返回 `false`，旧版本或已使用计划则抛出；部分写入失败时逆序恢复已触碰的槽，恢复失败附在原异常中。该回滚只覆盖本次内存库存写入，不构成跨区块存档事务。

计划不持有库存活对象；`FoliaInventorySlots` 只在所属执行域回调期间借用。可以之后重新进入相同库存所属执行域再尝试提交，不能在 Async 中读写库存。关闭会清空注册表并拒绝新调用；已经通过状态检查的同步提交允许完成写入或回滚，服务不关闭调用方的库存，也不阻塞 Global 等待提交。

每次计划只加工一份。扩展可结合 `ElapsedPeriods` 和自己的工作量上限循环结算，不能用无上限循环占满 Region。仅需普通单原料转换时，可使用下面的 `FoliaBatchProcessor` 一次结算多份。

加工计划和批处理共用 [FoliaInventoryPacking](../src/main/java/org/zexnocs/teaneko/mc/core/inventory/FoliaInventoryPacking.java) 与 [FoliaInventoryChanges](../src/main/java/org/zexnocs/teaneko/mc/core/inventory/FoliaInventoryChanges.java)。前者在槽位副本上先补同类堆叠，再使用空槽，只装入完整份数。后者仅在当前执行域内借用库存，写入失败时按逆序恢复，完成后释放引用。扩展通常直接使用配方服务或批处理器，由它们负责输入校验与数量预算。

## 在独立库存之间批量转换

扩展自行声明转换关系，构造一次 `FoliaBatchProcessor`，在需要结算时调用。插件本身不注册这些配方。下面的参数由调用方提供。

```java
var rule = new FoliaBatchRecipe(inputMaterial, inputCount, outputMaterial, outputCount);
var processor = new FoliaBatchProcessor(List.of(rule));

// 在同时持有两个容器的区域回调内调用。
int completedBatches = processor.process(inputInventory, outputInventory);
```

- 每种原料在同一处理器内对应一个结果，重复声明会在构造时报告。单份投入和产出都须为正数。
- 输入和输出必须是普通、互不重叠的储物空间。调用方负责确认两个容器的区域归属及访问权限。熔炉、工作台等有专用槽位的界面需要各自的适配。
- 同种原料可以跨槽凑份。不同配方按原料首次出现的槽位顺序使用剩余空间，成品优先填已有同类堆。数量受原料、物品堆叠上限和容器容量共同约束。返回值为完成份数。
- 匹配时比较原版物品的完整组件。改名或含自定义数据的原料与成品堆会保留。输入不足或输出已满时可在下次事件重新调用。
- `process(input, output, maxBatches)` 给本次所有配方设置总份数上限，返回实际完成数。限额为零时跳过槽位读取。

## 按需唤醒一个方块实例

调用 `blocks.cancelWake(block, instance)` 可在等待条件消失时撤销该实例的待执行工作。检查时若发现位置已经换成另一实例，保留新实例的任务。

在所属 Region 中调用 `blocks.wakeAfter(block, instance, delayTicks)`，延迟至少一 tick。同位置的新请求替换尚未开始的旧请求；到期前复核服务状态、持久实例和实际载体，再执行一次 `onWake`。实例被替换、区块卸载、显式取消或服务关闭时，尚未开始的返回阶段以取消结束。`onWake` 可以为同一实例安排下一次唤醒，本次已经开始的工作仍反馈自己的完成结果。

唤醒只在扩展明确请求时创建任务，不周期扫描全部方块，也不保持区块加载。未加载期间不会执行回调，唤醒任务本身不持久化。需要停服或卸载后恢复进度时，扩展用 `FoliaBlockField` 保存检查点或截止时间，在 `onLoaded` 中结合当前时间重新计算并安排下一次工作。跨区域容器传输和具体机器耗时、能量、配方选择都由扩展定义。

## 菜单、输入与前端模板

库存菜单通过 `FoliaMenuService.openSession` 取得会话句柄。异步结果只更新原会话的按钮，旧会话不会改写新窗口。平台支持一至六行的普通箱子、其他容器布局、铁砧输入和书本确认。管理员使用 `/menutemplate` 编辑模板并保存到插件数据目录，文件变化后自动更新使用该模板的菜单。

- 需要玩家从背包交货时，用[投料菜单](menu.md#投料菜单)指定确认格。业务校验原料、存量和权限，再由库存事务提交。
- 需要浏览较多条目时，用[巨型箱子菜单](menu.md#巨型箱子菜单)复用已有分页。配套 Render 提供滚动视图，传入公开检索字段后才提供搜索。普通客户端始终可以翻页。

完整的菜单契约、注解接入、代码定制、管理指令、关闭语义和客户端限制统一见 [菜单与前端模板](menu.md)。

## 按经过时间结算

`ElapsedPeriods` 在一次调用内算出到期的完整周期，适合从已有交互或区块事件触发。初次放置或启用时写起算时间；之后在同一时钟、同一单位下计算。持久化毫秒时间适合计入停服时长，游戏 tick 时钟适合按世界实际运行时间计数。时钟回拨时，可用份数为零，直到时间重新越过原周期边界。

例如，扩展可在初始化时声明一个时间字段，然后在同时持有目标区块和两个容器的区域回调里使用它。下例中的 `now`、`period`、`limit` 和 `processor` 均由扩展提供。

```java
var lastCycle = new FoliaBlockField<>(new NamespacedKey(plugin, "last_cycle"), PersistentDataType.LONG);

// 首次启用该位置时写入一次。
lastCycle.write(chunk, position, now);
```

```java
// 后续访问已启用的位置时结算。缺失字段代表尚未启用。
lastCycle.read(chunk, position).ifPresent(checkpoint -> {
    var due = new ElapsedPeriods(checkpoint, now, period, limit);
    int completed = processor.process(input, output, due.available());
    if (completed > 0) {
        lastCycle.write(chunk, position, due.checkpointAfter(completed));
    }
});
```

若起算时间为 100，第 155 个时间单位再访问，每 10 个单位一份，本次上限为 3 份，输出只容得下 2 份，则新起算时间为 120。同一时刻腾出空间后还可结算 3 份，剩下 5 个时间单位带入下一次。是否计入停机、缺料或未加载期间的时间由扩展决定；恢复时可显式重设起点。库存写入与时间字段更新分别由服务端保存，跨区块存档没有原子提交保证。

## 串行化同一业务对象的操作

`KeyedStageQueue<K>` 位于 Core，可用玩家 UUID、方块位置或其他稳定业务键组织异步操作。每个拥有者维护自己的队列。相同键按入队次序启动，不同键可同时执行。一个操作应返回覆盖全部副作用的完成阶段。

```java
return writes.submit(key, () -> executionService.supplyAsync(operation)
        .thenCompose(stage -> stage));
```

队列只安排先后顺序。选择 Folia 执行域、提交数据库任务和处理失败由调用方负责。某次操作失败后，同键后续项可以继续。取消调用方拿到的结果视图不会让后项提前运行。`close()` 拒绝新提交并结束等待项，已经启动的操作仍反馈真实结果。队列可识别跨键、跨实例及经原生 Future 组合形成的等待环。外部手动转发须显式声明已知前驱。具体边界见 [Core 任务说明](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md)。

## 绑定当前上下文的数据

持久化扩展通过构造注入取得 `IEasyDataService`，用 `new GeneralEasyData(dataService, namespace)` 绑定业务命名空间，再按对象标识取得 DTO。Home 的读写、名称预加载和数量限制共用一条按玩家分组的队列。数据库表结构、写入任务与 DTO 的用法见 [Core 数据库文档](../src/main/java/org/zexnocs/teaneko/core/database/README.md)。
