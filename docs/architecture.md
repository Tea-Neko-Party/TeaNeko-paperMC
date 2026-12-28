# 项目结构与扩展边界

TeaNeko MC 以 Folia 插件与资源包提供完整玩法。可选的 Fabric 客户端独立构建。代码按通用能力、应用装配、平台基础与具体扩展划分职责，内容模块通过声明接口接入同一套服务。

## 代码职责

| 位置 | 负责什么 | 依赖边界 |
|---|---|---|
| `org.zexnocs.teaneko.core` | 异步任务、串行队列、数据库、配置、扫描、事件与指令契约 | 不依赖 Bukkit、Folia、App 或 MC |
| `org.zexnocs.teaneko.app` | Spring 应用装配、平台收件、消息发送与响应解码 | 通过 Core 接口使用通用能力 |
| `mc.core.handler` | 将插件启停接到 Spring 与初始化器生命周期 | 只负责装配与资源所有权，不承载玩法 |
| `mc.core.execution` | 执行域切换、玩家目录与安全玩家引用 | 在受控入口访问 Bukkit 活对象。跨执行域任务沿用提交时的插件生命周期，关闭时结束等待，已交给服务端的传送由服务端负责 |
| `mc.core.performance` | 采集 Folia 全局区域的 MSPT 和 TPS | 一次采样发布一份不可变快照，供各模块读取或订阅 |
| `mc.core.bossbar` | [全服 BossBar](extension-foundations.md#全局性能与-bossbar) 的显示、更新与隐藏 | 全局区域发布内容，按登录连接隔离，在玩家实体域更新可变状态条 |
| `mc.core.spatial` | [按世界查询空间索引](extension-foundations.md#按世界查询空间索引)，维护区块条目和并发快照 | 扩展拥有原始存档，Region 提交本区块变更，Core 负责树结构，Async 维护较大子树 |
| `mc.core.world` | 世界位置快照与方块坐标 | 用位置值连接执行域与业务状态，不持有世界活对象 |
| `mc.core.command` | 指令发送者、平台适配、参数及补全 | 组合 Core 指令契约和 Folia 执行域 |
| `mc.core.content` | `FoliaContentLoader` 收集声明，`FoliaContentCatalog` 发布三个只读视图 | 运行服务只注入所需的声明接口，运行期不查询容器 |
| `mc.core.inventory` | 计算整份产物的可用空间，提交库存写入并在失败时回滚 | 只由所属执行域同步借用，不依赖配方或机器 |
| `mc.core.item/block/menu/machine` | 身份、实例状态、菜单会话与批量转换 | 各服务维护自己的校验和运行规则 |
| `mc.core.recipe` | [统一配方声明与原料保护](extension-foundations.md#配方声明与原料保护) | 声明一次编译为产物、用途和[JEI 公开目录](jei.md#新增配方)。机器按范围提交库存计划，`station` 负责工作站的注册与事件校验。`sync` 与独立引导负责[普通配方同步](jei.md#普通配方与数据包) |
| `mc.feature.itembrowser` | [配方图鉴与管理员模型预览](menu.md#物品浏览器) | 合并分类、图标与检索项。[配方通道](../src/main/java/org/zexnocs/teaneko/mc/feature/itembrowser/FoliaRecipeChannel.java)按连接和浏览权限提供公开目录。领取物品单独复核权限 |
| `mc.feature.breeding` | [田间杂交与双尾麦](crop-breeding.md) | `api` 定义物种、品系和[作物 ESC](crop-esc.md) 扩展契约，`config` 读取[共享育种规则](breeding-rules.md)，`HybridReloadService` 管理异步校验和整代发布，`genetics` 从配对快照计算潜力、三项补正、特性、留种和概率。`CropTutorial` 用已登记的物种与特性编排[三册手册](crop-breeding.md#杂交选育三册手册)。`CropField` 用区块字段和到期唤醒管理接粉、生长和减速。`BreedingField` 统一田块与架上的交互，`LegacyCropRacks` 迁移历史架，`CropVisuals` 按实物状态提供土面、作物和杂草快照 |
| `mc.feature.workshop` | [低级机器与实际交付](workshop-development.md) | `api` 统一归属、实存和操作号。`planter` 负责栽培，`logistics` 负责路由、仓储和箱桶，`transfer` 管理玩家储物槽的改槽前后像。[新增机型](workshop-development.md#新机最少要做什么)声明持久字段和可选生产规则，复用同主队列、条件写入和同号恢复。 |
| `mc.feature` | 具体扩展的定义、业务状态及行为 | 组合平台契约，平台不反向引用扩展 |
| `mc.build` | 扫描生产类，生成插件描述与[物品模型资源包](../resourcepack/README.md) | 仅构建期运行。服务端映射与客户端目录同源，插件包含映射、摘要和目录，生成器和美术资源独立于运行时 |
| [src/renderProtocol](../src/renderProtocol/java/org/zexnocs/teaneko/view) | 外观目录、控制消息与分层快照的编解码 | 两端从同一源集编译。只依赖 JDK，不包含游戏类或业务数据 |
| [client-mod](../client-mod/README.md) | Fabric 资源监听、连接协商、网格与 GPU 缓存 | 只接收当前世界的可见外观。异步合并只读顶点，游戏资源与 GPU 由客户端线程管理 |

应用入口用 `TeaNekoAppApplication.ROOT_SCAN_PACKAGE` 统一 Bean、普通类、JPA 实体和仓库的扫描范围。构建期共用该根包，指令扫描顶层类，物品模型还检查嵌套定义。
Spring 使用插件类加载器读取配置和自动配置清单。扫描组件时，如果插件资源中找不到所需的类文件，
则从提供 Folia API 的类加载器读取其字节码，以便解析菜单服务等组件实现的 Bukkit 接口。

```mermaid
flowchart TD
    Entry[插件入口] --> Bridge[Spring 与生命周期装配]
    Bridge --> Core[Core 通用能力]
    Bridge --> Platform[Folia 平台服务]
    Extension[具体扩展] --> Contracts[内容声明与回调契约]
    Loader[声明加载器] --> Contracts
    Loader --> Catalog[内容目录]
    Catalog --> Contracts
    Catalog --> Inputs[各运行服务声明的只读接口]
    Platform --> Inputs
    Platform --> Core
    Platform --> Domain[Global / Entity / Region / Async]
```

图中的箭头表示调用或使用关系。平台通过接口回调扩展，源码不导入具体扩展类。当前没有独立发布某个基础库的要求，因此这些职责仍放在一个 Gradle 工程中；目录划分、依赖声明与生命周期测试共同约束边界。

## 按功能模块组织目录

目录沿用 Core、App 的功能模块规划。服务、扫描器和核心实现通常位于模块根包，独立职责再按需要建立子包。`api` 放对外声明、注解和扩展契约，`interfaces` 放服务协作接口；不为每个模块统一套用 `service`、`impl` 或 `model` 层。

| 模块内部位置 | 归属内容 |
|---|---|
| `core.actuator.task.api`、`core.actuator.task.result` | [任务](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md)的声明和阶段接口与结果链分开。执行器独占每次尝试的游标。 |
| `core.command.api`、`core.command.metadata` | [指令](../src/main/java/org/zexnocs/teaneko/core/command/README.md)分别保存客户端输入契约和注册期编译的参数声明。分发事件只接收后续操作。 |
| `core.database.easydata.api`、`core.database.itemdata.interfaces` | [数据库](../src/main/java/org/zexnocs/teaneko/core/database/README.md)向调用方提供数据视图和写任务，持久化及提交后的缓存更新由实现负责。 |
| [core.esc](../src/main/java/org/zexnocs/teaneko/core/esc/README.md) | 提供有类型的组件快照和按事件执行的系统。业务模块负责实体身份、事件时机和存档。 |
| [core.framework.spatial](../src/main/java/org/zexnocs/teaneko/core/framework/README.md#7-spatial) | 动态 KD 树提供最近邻、范围查询和并发快照。调用方负责空间隔离、实例存档和恢复时机。 |
| `core.scanner`、`core.reload` | 在通用 Core 中分别负责发现类型与 Bean、管理索引的初始化和重载。 |
| `mc.core.content.api`、`mc.core.item.api` | 声明内容与物品，向配方和方块提供 `IFoliaItemRegistry`。 |
| `mc.core.block.api` | 方块定义、实例身份及交互和移除回调数据。 |
| `mc.core.block.storage`、`mc.core.block.state` | 坐标存储只访问目标区块。实例状态写入时通过方块服务复核身份，与服务共用坐标存储。 |
| [mc.core.npc](npc.md) | 负责公共角色的实例与档案、真身认领、逐人切换外观、实际命中和跟随移动。业务按 [IFoliaNpcRole](../src/main/java/org/zexnocs/teaneko/mc/core/npc/api/IFoliaNpcRole.java) 声明类型与简介。 |
| [mc.core.placement](../src/main/java/org/zexnocs/teaneko/mc/core/placement/) | 在玩家所属执行域借用当前右键事件。手杖通过同批独立引导预判落点并执行原生放置，保护插件可拒绝每次单格或多格放置。[铲子还田](crop-breeding.md#铲子快速还田)在事件返回后复核许可，接管成功时拦下同次点击的副手操作。 |
| [mc.core.render](block-rendering.md) | `api` 声明稳定外观与瞬时效果。场景按区块维护快照，原版实现按高度和水平位置建立基础网格，可按实际共边动态合并。在原版组合编码前分出单格外观，[按玩家连接选择输出](../client-mod/README.md#数据和绘制)。布局与临时展示均不写回实物。渲染模块的 `bridge` 只处理引导的网络通知和展示传输。 |
| [mc.core.storage](../src/main/java/org/zexnocs/teaneko/mc/core/storage/) | 连接同一运行代的执行域、停服排空和原生保存。通过 `bridge` 传递存储单元、票、槽位和实物存盘证明。停写工具可独立读取原版事实，交易结论由[工坊](workshop-development.md#做一次可靠的交付)裁定。 |
| [src/foliaBootstrap](../src/foliaBootstrap/) | 独立启动层在世界开放前接管停服调用点、原版库存保护、玩家与区块写入和区域文件重做。区块展示通知单独接入。Mixin、协议字段及服务端实现依赖留在该源集。 |
| `mc.core.recipe.api` | `IFoliaRecipe` 统一工作站和机器声明。`IFoliaIngredientMatcher` 约定条件与样品，`IFoliaRecipeItem` 区分注册物品与普通材料。 |
| `mc.core.command.api`、`mc.core.command.completion.api` | [指令接入](../src/main/java/org/zexnocs/teaneko/mc/core/command/README.md)和补全扩展分别使用自己的上下文。编译后的补全定义留在 `completion.model`。 |
| `mc.core.menu`、`mc.core.menu.api` | [库存布局](menu.md)与会话和按钮同包。模板注解和定制接口依赖公开构建器。 |

执行服务与玩家目录共用包内句柄。方块服务和监听器都使用当前轮次的 `FoliaBlockRuntime`，旧区块回调无法进入新一轮。菜单服务在创建句柄时绑定当前玩家和会话的操作。配方服务创建并提交计划。这些协作类型留在同包以保持封装。

[依赖检查](../src/test/java/org/zexnocs/teaneko/ModuleBoundaryTest.java)随 `test` 分析生产源码导入和 JDK 25 `jdeps` 提取的字节码引用。两种输入分别检查功能模块和完整 Java 包。编译结果还检查同包与跨包的顶层类型，并用 JDK 类文件 API 检查嵌套实现的成员引用、签名与继承关系。编译器记录的嵌套归属关系和 Lombok 生成的构建器按所属实现处理。

[Spring 装配检查](../src/test/java/org/zexnocs/teaneko/SpringBeanBoundaryTest.java)以独立 H2 上下文启动应用，禁用循环引用和全局懒初始化，并直接解析项目注入点。完整应用和[接入扩展的内容容器](../src/test/java/org/zexnocs/teaneko/mc/core/content/FoliaContentCatalogTest.java)共用实际 Bean 依赖图检查，沿工厂和代理继续追踪项目依赖。运行时事件和异步等待由场景测试单独验证。

业务扩展按 `mc.feature.<模块>` 组织。服务和状态归模块所有，指令放在 `command`，补全放在 `command/completion`。

| 扩展模块 | 模块内部职责 | 复用的底层能力 |
|---|---|---|
| [npc](../src/main/java/org/zexnocs/teaneko/mc/feature/npc/) | 茶茶猫、玩家可读的角色简介和 `/tnnpc` | [角色管理](npc.md)、通用菜单、指令与权限、语言表 |
| [wand](../src/main/java/org/zexnocs/teaneko/mc/feature/wand/) | [暮铃手杖](schema/building-wand.md)的配方、同面相连位置、放置上限和整批结算 | 物品身份、工作台配方、[仅本人可见的预览](block-rendering.md#本人可见的方块虚影)、玩家原生放置 |
| [mainmenu](../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/FoliaMainMenuService.java) | [玩家主菜单与教程](menu.md#主菜单与教程)和[管理员菜单](menu.md#管理员菜单)共用注解，按入口归属和各自权限分开展示 | 启动扫描、不可变快照、库存会话、玩家实体域权限复核 |
| [home](../src/main/java/org/zexnocs/teaneko/mc/feature/home/README.md) | 位置、名称规则、数量限制和名称补全 | 玩家引用、串行队列、EasyData |
| [modeltest](../src/main/java/org/zexnocs/teaneko/mc/feature/modeltest/MatchaKittenItem.java) | 猫猫抹茶样品和模型测试分类 | 独立物品定义、分类图标、[资源包生成](../resourcepack/README.md#猫猫抹茶) |
| [rtp](../src/main/java/org/zexnocs/teaneko/mc/feature/rtp/RtpService.java) | 搜索范围、落点检查、按玩家计时和同一玩家的并发限制 | 区块异步加载、区域查询、实体传送 |
| [tpa](../src/main/java/org/zexnocs/teaneko/mc/feature/tpa/TpaService.java) | 双向传送请求、按请求标识单次确认、过期与拒绝 | 在线玩家参数、连接快照、聊天指令按钮、实体读写与传送 |
| [menueditor](../src/main/java/org/zexnocs/teaneko/mc/feature/menueditor/README.md) | 管理员权限、编辑窗口、单人草稿、保存及补全 | 菜单渲染、模板文件与执行域 |
| [status](../src/main/java/org/zexnocs/teaneko/mc/feature/status/command/TeaNekoStatusCommand.java) | 插件状态查询 | 通用指令分发及发送者反馈 |
| [performance](../src/main/java/org/zexnocs/teaneko/mc/feature/performance/FoliaPerformanceBar.java) | 显示全局区域性能，[`/tpsbar`](../src/main/java/org/zexnocs/teaneko/mc/feature/performance/command/FoliaTpsBarCommand.java) 切换个人显示设置 | 共用性能快照，在玩家实体域读写个人存档并刷新 BossBar |

源码阅读入口见 [MC 模块总览](../src/main/java/org/zexnocs/teaneko/mc/README.md)、[平台核心模块](../src/main/java/org/zexnocs/teaneko/mc/core/README.md) 和 [业务扩展模块](../src/main/java/org/zexnocs/teaneko/mc/feature/README.md)。接口签名与接入方式见 [扩展基础 API](extension-foundations.md)。

[模块审查](review/MC-1.0.0/README.md) 记录本次边界、兼容性与验证结果。此前路径调整见 [目录整理记录](plan/old/module-layout.md)。

## 扫描、发布与读取

- [通用扫描器](../src/main/java/org/zexnocs/teaneko/core/scanner/README.md) 在装配和显式重扫期间读取 Spring Bean、目标类型或普通类。各模块负责解释自己的注解和冲突规则。
- [重载服务](../src/main/java/org/zexnocs/teaneko/core/reload/README.md) 触发扫描。每个 `AbstractScanner<S>` 先构造完整索引，再替换自己发布的快照。首次失败时查询报告未就绪，重扫失败时继续使用上一次成功结果。不同扫描器依次完成，整轮重载没有跨模块事务。
- [指令扫描器](../src/main/java/org/zexnocs/teaneko/core/command/README.md) 发布按声明去重的清单、名称索引、预编译正则和方法参数声明。帮助、Folia 注册、执行与补全复用这些信息。事件的命名空间和监听器列表也在扫描期准备。
- Core 重扫更新业务索引。已经安装的 Bukkit 绑定和正在运行的初始化器由插件生命周期管理。新增或更改指令声明仍需重建描述文件、打包并重启，外观模板则可独立热更新。

## 运行时回调边界

| 入口 | 允许的回调 | 防止重复执行或等待的边界 |
|---|---|---|
| [事件](../src/main/java/org/zexnocs/teaneko/core/event/README.md)与[任务](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md) | 后继、监听器转发、回执和重试 | 分支记录事件实例和深度，重试和回执沿用订阅标记。跟踪跨队列及原生 Future 组合等待，独占任务按生命周期撤回 |
| [重载](../src/main/java/org/zexnocs/teaneko/core/reload/README.md)与[回调注册](../src/main/java/org/zexnocs/teaneko/core/framework/lifecycle/CallbackRegistry.java) | 批次间增减成员、显式恢复失败扫描 | 先认领实例，锁外执行回调，读取已发布快照，拒绝重入同一批次 |
| [单实例登记](../src/main/java/org/zexnocs/teaneko/core/framework/lifecycle/RegistrationSlot.java) | 内容声明、配方重建、玩家监听和补全编译 | 登记期间拒绝重复进入。关闭撤销正在构建的实例，失败回滚本次绑定，读者只看完整快照 |
| [平台响应](../src/main/java/org/zexnocs/teaneko/app/response/README.md) | 同步或异步回执、失败重试 | 每次投递使用独立的协议 `echo`，事件和实际写入成功后凭本轮凭据结算，结束请求时撤回未完成的投递 |
| [HTTP 请求](../src/main/java/org/zexnocs/teaneko/core/api_response/README.md) | 乱序响应、取消和关闭 | 结果分别交给原调用方，同一缓存键只接受更晚登记的成功响应 |
| [指令](../src/main/java/org/zexnocs/teaneko/mc/core/command/README.md)、[菜单](menu.md)和[方块](extension-foundations.md) | 独立注册、热刷新、生命周期回调 | 旧绑定不接管新请求，同一渲染分支或方块身份变更不能回到自身 |
| [物品创建](extension-foundations.md)与[玩家预加载](../src/main/java/org/zexnocs/teaneko/mc/feature/home/README.md) | 工厂组合、独立并发创建和异步读取 | 同一同步分支不能重复进入同一物品工厂。旧监听器和已失效的预加载不能回填新一轮名称缓存 |

外部回调在交接前保存 `TaskContext`，外部阶段先用 `ScopedStage.from` 接入。原生 Future 的实例组合保留队列等待关系，手动转发可用 `dependsOn` 补充已知的必需前驱。由第三方提供独立撤销函数时，`ScopedStage.external` 同时登记必需前驱、期限和撤回动作。独占工作使用 `StageScope` 接管取消，借用阶段用 `ScopedStage.observe` 建立可撤销的单次观察或交付只读视图。详见[跨线程交接与串行队列](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#跨线程交接)和[取消与期限](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#取消与期限)。

[HTTP 适配器](../src/main/java/org/zexnocs/teaneko/core/api_response/README.md)持有本实例的连接池和网络线程，借用容器调度器。旧版 EasyData 静态工厂与配置键构造入口通过[登记对象](../src/main/java/org/zexnocs/teaneko/core/framework/README.md)解除当前容器的绑定。交错关闭时，旧容器不能清除新容器的服务。

## App 消息依赖方向

[通用消息](../src/main/java/org/zexnocs/teaneko/app/message/README.md)只描述数据。[收件上下文](../src/main/java/org/zexnocs/teaneko/app/inbound/README.md)将数据与来源客户端关联，指令通过它取得普通回复或转发构建器。平台工具只需读取通用消息数据，因此也能处理历史消息。

客户端实现发送模块的 `ISendTransport`。标准事件把本轮载荷视图交给通道。`ResponseRegistration.echo()` 在本地去重，平台原样返回每一轮独立的协议标识。适配器可以独立更换传输实现、消息片段或响应映射器。模块接入与事件流见 [App 导航](../src/main/java/org/zexnocs/teaneko/app/README.md)。

## 构造与初始化是两个阶段

构造器只连接依赖。任务订阅服务管理状态、过期和结果，单次执行器返回可取消的执行阶段，重试策略只负责判断。数据库的快捷任务和组合任务都通过独立的事务 Bean 执行，提交成功后才更新缓存。App 响应处理通过本次登记的凭据提交回执，无需持有执行器。

内容定义可以注入运行服务。例如，方块定义可以在交互时调用 `FoliaBlockService` 请求唤醒。服务构造时只需要只读目录，目录不依赖任何定义。加载器接收 Spring 排好序的模块和独立定义，等初始化时才读取声明。定义构造器不能调用尚未就绪的运行入口。

`@TeaNekoInitializer.dependsOn` 接受具体初始化器类型，或继承 `IFoliaInitializerDependency` 的业务接口。具体类按初始化器类型精确匹配。接口可由初始化器自身实现，也可由其 `publication()` 返回的对象实现。扫描器每次扫描只读取一次发布对象，按实际初始化器去重。每个接口都必须有唯一的提供者。

依赖先于消费者执行，`priority` 和稳定类名顺序只用于已满足依赖的候选。可选组件失败时跳过依赖它的消费者。必须组件无法启动时，逆序释放已成功组件。

定义收集、物品注册、配方编译与方块事件接入分别完成自己的校验。任一注册表只有构造完成后才发布，不通过高频查询补做扫描或重试。

## 内容模块组织

[FoliaContentLoader](../src/main/java/org/zexnocs/teaneko/mc/core/content/FoliaContentLoader.java) 负责装载和关闭。[FoliaContentCatalog](../src/main/java/org/zexnocs/teaneko/mc/core/content/FoliaContentCatalog.java) 实现三个只读声明接口。下表中的接口用于构造注入，也用于初始化依赖解析。等待目录的消费者实际等待加载器完成。

| 运行服务 | 读取的声明 | 其他启动依赖 |
|---|---|---|
| `FoliaItemService` | [IFoliaItemDeclarations](../src/main/java/org/zexnocs/teaneko/mc/core/item/interfaces/IFoliaItemDeclarations.java) | 无 |
| `FoliaRecipeService` | [IFoliaRecipeDeclarations](../src/main/java/org/zexnocs/teaneko/mc/core/recipe/interfaces/IFoliaRecipeDeclarations.java) | `IFoliaItemRegistry` |
| `FoliaStationService` | `FoliaRecipeService.entries()` 编译后的配方 | `FoliaRecipeService`、`IFoliaItemRegistry`，保护不可用时停止启用 |
| `FoliaBlockService` | [IFoliaBlockDeclarations](../src/main/java/org/zexnocs/teaneko/mc/core/block/interfaces/IFoliaBlockDeclarations.java) | `IFoliaItemRegistry`、`FoliaExecutionService` |

一个 `IFoliaContentModule` Bean 可以贡献相关物品、方块及配方。参数化定义可以共享实现，由模块提供不同参数。独立的 `IFoliaItemDefinition`、`IFoliaBlockDefinition` 和 `IFoliaRecipeProvider` Bean 仍使用同一收集入口；同一对象不要同时以模块成员和独立 Bean 重复登记。

模块只负责声明。实例状态放入自身命名空间的字段，运行资源由其拥有者释放，配置和数据版本由具体扩展维护。模块方法不能在内容目录收集时调用物品、方块或配方的运行服务；配方生成方法在物品注册完成后调用，通过 `IFoliaItemRegistry` 创建带身份的产物。原料匹配器同样依赖该接口，物品服务的初始化与关闭保留在平台内部。

## 实例数据与世界表示

物品类型、方块放置实例和业务状态各有独立身份。普通原版方块是世界中的载体，区块 PDC 保存身份与字段，平台不要求附加显示实体。

```mermaid
flowchart LR
    Item[实际放置物的单个副本] --> Placed[放置回调]
    Placed --> Instance[独立实例 ID]
    Instance --> State[扩展拥有的实例字段]
    State --> Loaded[加载与按需唤醒]
    State --> Drops[破坏前准备掉落]
    Drops --> Removed[确认事件后解除身份与清理]
```

`FoliaBlockField` 适合确实属于坐标的字段。`FoliaBlockState` 用于一次具体放置的数据，写入前核对当前实例，旧实例的读与清理也不会命中新实例字段。字段归属不等于跨系统事务；扩展仍需处理自己的格式版本、失败回滚及世界存档边界。

## 当前扩展范围

当前提供响应式库存菜单、铁砧输入、书本确认和前端模板管理，以及借用库存上的加工计划与提交、实例生命周期和按需唤醒。模板编辑器只编辑图标副本。[工坊](workshop-development.md)用独立的实存和交付协议处理玩家、箱桶与机器之间的移交，界面点击只发起请求。区块级批调度同样需要单独的工作量限制与实机测量。

[巨型箱子菜单与投料菜单](menu.md#巨型箱子菜单)分别负责大量条目的浏览和本人背包原槽的选择。前者按连接和窗口协商增强视图，后者保留真实物品在原槽直至提交。图鉴决定公开集合，工坊负责库存、交付与恢复。

工坊以 `WorkshopMachine` 固定实物生命周期，`IWorkshopRecords` 为机型声明库存、设置和离线核验规则。可选的 `IWorkshopProduction` 按机型、字段和持久类型绑定。加载目录时校验归属与冲突，业务只在 `IWorkshop.submit` 回调中准备写集。从放置者队列退出前完成原号结案，已受理的工作由停服流程跟踪。发生不确定结果时保留原号，在开放下次写入前核清。

[普通机身和加工机](workshop-development.md#从机身接入到开放生产)分别使用机型登记和可缺省的库存。加工机按已确认批次逐份结算，菜单和工作态由库存变化更新。木芯与原木的对应关系供单格合成和机器提取共用，二者各有独立的配方标识。

[回收机](schema/recycler.md)复用工坊的库存和玩家交付。启动时从登记物种取得主产物及阶位，种袋按本粒品系读取，回收时按原槽确认。余量与芽珀一同保存，计分和发放不依赖定时任务。

[实物存盘与原版库存](workshop-delivery.md)共用物理区块的写入次序。先保存实物与锚点，再登记可交付机器。同区块的箱桶共享一次物理写入的排他权，各自保留封签。工坊决定库存语义，平台负责在所属执行域取得快照、持久保存及复读。区域文件的重做覆盖共享文件头及外置区块，不依赖具体机器或菜单。

平台菜单按 `api`、`anvil`、`book`、`template` 分工。库存布局共用会话服务，原生输入及书本确认各自管理会话。管理员编辑流程属于 `feature.menueditor`，预览和代码绑定共享同一模板渲染入口。接口与管理流程见 [菜单文档](menu.md)。

具体接口、初始化顺序和接入示例见 [扩展基础 API](extension-foundations.md)。
