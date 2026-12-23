# 模块审查依据与验证记录

最近复核于 2026 年 12 月 22 日。[下一步实施](next.md) · [重构与迁移](completed.md) · [首轮归档](../../plan/old/module-review.md) · [消息与声明解耦](../../plan/old/message-content-decoupling.md) · [包级解耦](../../plan/old/package-decoupling.md) · [Folia 升级](../../plan/old/folia-26.3.md)

## 静态依赖核对

对比提交 `ae8320a` 与本次工作区的 `src/main/java/org/zexnocs/teaneko`。提交包含 400 个生产 Java 文件，开始审查时工作区已有 401 个，差异包括未提交的 Spring 资源加载修复。本次保留了该修复。首轮整理后共有 408 个生产 Java 文件。消息与声明解耦后共有 418 个，分布为 Core 232、App 82、MC 104。包级解耦新增阶段链接口，生产文件共 419 个，分布为 Core 233、App 82、MC 104。 类与 Bean 解耦后共有 423 个生产文件，其中 Core 234、App 82、MC 107。

从每个文件的包向项目内的显式导入包连边，包含静态导入，忽略同包边。按包统计一次，再将 Core 和 App 合并到各自下一级功能名，将 `mc.core` 和 `mc.feature` 合并到各自下一级能力或扩展名，入口与构建工具单列。将互相可达、至少包含两个节点的强连通分量各计为一组。

| 统计口径 | 提交基线 | 首轮整理 | 消息与声明解耦 | 包级解耦 |
|---|---:|---:|---:|---:|
| 功能模块数 | 37 | 41 | 42 | 42 |
| 功能模块之间的循环组数 | 5 | 2 | 0 | 0 |
| 位于循环中的功能模块数 | 19 | 8 | 0 | 0 |
| 位于循环中的 Core 功能模块数 | 6 | 0 | 0 | 0 |
| Java 包之间的循环组数 | 11 | 10 | 9 | 0 |
| 位于循环中的 Java 包数 | 54 | 41 | 27 | 0 |
| 位于循环中的 App 包数 | 15 | 14 | 0 | 0 |

第二轮将收件上下文独立为 `app.inbound`。原先的四个 App 模块和四个 MC 模块全部退出循环。第三轮开始时，134 个生产包中仍有 Core 的 18 个包与 MC 的 9 个包互引，均在单个功能内部。

| 第三轮开始时的功能 | 原循环内的包 | 编译依赖也有环 |
|---|---|---|
| Core 任务 | `actuator.task` 与其 `api`、`interfaces` | 有 |
| Core 定时器 | `actuator.timer` 与其 `interfaces` | 仅 JavaDoc 导入 |
| Core 指令 | `command` 与其 `api`、`event`、`exception`、`interfaces` | 有，其中 `exception` 仅因 JavaDoc 加入 |
| Core 通用数据 | `database.easydata` 与其 `api`、`core.interfaces` | 有 |
| Core 物品数据 | `database.itemdata` 与其 `data`、`interfaces` | 有 |
| Core 文件配置 | `file_config.exception` 与 `file_config.interfaces` | 仅 JavaDoc 导入 |
| MC 方块 | `block` 与其 `state` | 有 |
| MC 指令 | `command` 与其 `interfaces`、`utils`、`completion.interfaces`、`completion.model` | 有 |
| MC 菜单 | `menu` 与其 `api` | 有 |

上表按所属功能省略 `core.` 或 `mc.core.` 前缀。[扩展迁移表](completed.md#扩展迁移)列出调整后的入口。第三轮后共有 137 个包，分别为 Core 67、App 24、MC 46。

使用 JDK 25 的 `jdeps -verbose:package -filter:none --multi-release 25 --ignore-missing-deps build/classes/java/main` 另查编译结果。编译依赖的循环从 7 组降至 0 组。最终有 479 条跨包边、152 条跨功能模块边。将显式导入与编译引用合并复核，490 条跨包边和 153 条跨功能模块边仍无环。

[ModuleBoundaryTest](../../../src/test/java/org/zexnocs/teaneko/ModuleBoundaryTest.java) 随常规测试核对源码目录、包名与依赖方向，使用 JDK 的 `jdeps` 读取类引用。源码和字节码分别构图，按功能模块和完整 Java 包做深度优先遍历，遇到环时报告完整路径。导入检查覆盖仅用于 JavaDoc 的关联，字节码检查可以发现源码导入遗漏的实际引用。静态依赖图无法证明运行时对象之间无环，也不能用于推算 CPU 降幅。

在独立目录用旧版输入验证检测能力。将提交 `ae8320a` 的定时器服务和接口作为源码输入，再将消息与声明解耦后的 Shadow JAR 中的 507 个项目类作为字节码输入。两项测试分别拒绝了以下路径。

- 源码导入出现 `core.actuator.timer → core.actuator.timer.interfaces → core.actuator.timer`。
- 编译引用出现 `core.actuator.task → core.actuator.task.api → core.actuator.task`。

另从两版 Shadow JAR 分别提取项目类，用 `jdeps` 复核。消息与声明解耦后的版本复现了表内 7 组编译循环，包级解耦后为 0 组。

## 类与装配依赖

本轮从包级整理后的工作区继续，见[归档计划](../../plan/old/class-bean-decoupling.md)。按顶层类型合并嵌套实现，以 JDK 25 `jdeps -verbose:class -filter:none` 检查生产编译目录。重构前 419 个顶层类型中有 12 个参与下列 5 组循环。重构后 423 个顶层类型共有 1,376 条项目内依赖，循环为 0 组。App 原有的 82 个顶层类型未出现类级循环，消息投递、回执和重试路径参与回归验证。

| 原循环 | 解除方式 |
|---|---|
| `ITaskConfig → ITaskStage → ITaskStageChain → ITask → ITaskConfig` | 阶段只接触本次执行的只读信息和继续执行入口。 |
| `DatabaseService ↔ DatabaseTaskConfig` | 服务负责创建执行配置，写任务通过接口提交，事务组件独立。 |
| `IItemDataConfigService ↔ ItemDataDTO` | 由 DTO 创建服务绑定写任务工厂，DTO 无需引用配置服务。 |
| `FoliaBlockService ↔ FoliaBlockListener` | 监听器直接操作当轮的 `FoliaBlockRuntime`。 |
| `FoliaMenuService ↔ FoliaMenuSession` | 会话句柄保存绑定当前玩家和会话标识的操作。 |

[类型检查](../../../src/test/java/org/zexnocs/teaneko/ModuleBoundaryTest.java)另用 JDK 类文件 API 读取成员引用、类型签名、继承和实现关系。对照旧包反汇编，拆开了 8 处嵌套实现互引，涉及任务缓存、指令匹配、EasyData 目标缓存和写配置、发送者回复、玩家目录、Home 预加载以及原料匹配工厂。重构后手写实现检查通过。

在类与装配审查时，直接将每个 `.class` 作为独立节点执行 `jdeps`，仍会列出 58 组位于同一顶层类型内的关联。JVM 的嵌套归属元数据会双向记录外层与内部类。剔除纯归属信息后，反汇编复核剩下的 17 组均包含 Lombok 生成的构建器。测试依据类上的 `lombok.Generated` 标记识别生成实现，跨顶层引用仍参加检查。

[Spring 装配测试](../../../src/test/java/org/zexnocs/teaneko/SpringBeanBoundaryTest.java)关闭循环引用和全局懒初始化，在测试容器中直接解析项目注入点。原有 5 个延迟注入点中，任务订阅、执行和重试构成同一组循环，存在 `TaskService → TaskExecuteService → TaskService` 与 `TaskService → TaskRetryService → TaskExecuteService → TaskService` 两条路径。生产代码已移除这 5 处延迟注入。内容目录原先的四个延迟提供器也改为加载器直接接收声明列表。后者是带扩展的装配风险，未计为默认应用的第二组循环。

[Bean 图检查](../../../src/test/java/org/zexnocs/teaneko/SpringBeanGraph.java)从容器读取实际依赖，穿过非项目工厂与代理继续追踪。完整应用与[注入运行服务的四类扩展](../../../src/test/java/org/zexnocs/teaneko/mc/core/content/FoliaContentCatalogTest.java)均通过。独立加载发布包的两轮 H2 上下文各包含 367 个 Bean 定义，其中 113 个项目 Bean 有 169 条项目内直接依赖。沿全部已登记依赖追踪，未出现回到起始项目 Bean 的路径。普通事件与任意运行时回调未计入装配图。

在独立目录复用同一组测试，旧包的 505 个项目类复现了任务阶段循环，单独提取执行服务的 4 个类还复现了回复句柄回指执行服务。严格装配旧包时出现 `BeanCurrentlyInCreationException`，涉及 `taskService`。该轮 Shadow JAR 的 509 个项目类通过两项类级检查，严格装配和 Bean 图检查也通过。

## 运行时回调与动态注册

[本轮记录](../../plan/old/runtime-decoupling.md)从类与 Bean 解耦后的 245 项测试继续。按调用路径安排回调顺序，观察完成阶段、实际调用次数、注册状态、文件快照与释放结果。以下路径可以同时涉及多个模块，逐项验证，不把它们计作静态依赖图中的循环组。

| 复现场景 | 修复后的可观察结果与测试入口 |
|---|---|
| 泛型监听被调用两次，同一事件经后继或异步任务返回，监听每次复制新事件 | [EventTest](../../../src/test/java/org/zexnocs/teaneko/core/event/EventTest.java)验证具体方法只执行一次，重复实例和第 11 层明确失败，后续独立请求仍能处理。 |
| 队列直接等待同键后项、跨键依赖、自身或关闭中的阶段。前一回执启动后项 | [KeyedStageQueueTest](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/KeyedStageQueueTest.java)验证拒绝循环等待，正常后续项仍可执行，后项保留自己的标记或空快照。 |
| 同步失败连续要求重试，策略抛错，登记失败和取消时立即复用标识 | [TaskTest](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/TaskTest.java)验证 4,096 次立即完成的尝试、原订阅结果、关闭清理和旧凭据失效。 |
| 扫描途中重新扫描、优先级失败后再次发现、回调中增减登记或再次启动批次 | [AbstractScannerTest](../../../src/test/java/org/zexnocs/teaneko/core/reload/AbstractScannerTest.java)和[定时清理测试](../../../src/test/java/org/zexnocs/teaneko/core/actuator/timer/CacheCleanupTaskTest.java)验证锁外回调、已发布快照、失败恢复与批次隔离。 |
| 同步回执先于投递失败、重复回执、登记期间关闭或撤回、过期后解码才结束 | [SenderServiceTest](../../../src/test/java/org/zexnocs/teaneko/app/sender/SenderServiceTest.java)和[ResponseServiceTest](../../../src/test/java/org/zexnocs/teaneko/app/response/ResponseServiceTest.java)覆盖真实任务与发送事件。误伤同 UUID 任务、旧尝试干扰新请求和未结束投递反复重试均有回归用例。 |
| 监听上下文经过 Async、Entity、Global、Region 以及延后的传送结果 | [FoliaExecutionServiceTest](../../../src/test/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionServiceTest.java)使用可控调度器运行真实执行域服务，操作读到原分支，结束后标记恢复。 |
| 启动回调要求关闭，指令绑定期间再次注册，旧分发或补全在重新启用后到达 | [初始化器](../../../src/test/java/org/zexnocs/teaneko/mc/core/initializer/FoliaInitializerLifecycleTest.java)与[平台指令](../../../src/test/java/org/zexnocs/teaneko/mc/core/command/FoliaCommandServiceTest.java)验证逆序释放、绑定回滚和旧分发失效。 |
| 模板通知交叉写回、定制器自刷新、扫描与开窗交错、窗口关闭通知再次调用服务 | [模板文件](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/template/FoliaMenuTemplateServiceTest.java)、[声明菜单](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaTemplatedMenuServiceTest.java)与[库存会话](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuServiceTest.java)验证文件与会话快照、合并刷新、注销归属和锁外关闭。 |
| 方块放置或移除回调再次修改相同位置的身份，注册监听器时关闭 | [方块服务测试](../../../src/test/java/org/zexnocs/teaneko/mc/core/block/FoliaBlockServiceTest.java)验证变更期间拒绝重入，失败后原位置仍可正常使用。中途关闭不会启动后续恢复任务。 |
| 声明收集重入、物品校验或配方编译时关闭、两个工厂互相创建物品 | [内容目录](../../../src/test/java/org/zexnocs/teaneko/mc/core/content/FoliaContentCatalogTest.java)、[物品](../../../src/test/java/org/zexnocs/teaneko/mc/core/item/FoliaItemServiceTest.java)与[配方](../../../src/test/java/org/zexnocs/teaneko/mc/core/recipe/FoliaRecipeServiceTest.java)验证撤销待发布结果、释放登记位置、拒绝工厂回传与允许独立创建。 |
| 旧登录事件重放、在线预加载中断、注销后异步读取才结束 | [玩家监听](../../../src/test/java/org/zexnocs/teaneko/mc/FoliaPlayerLifecycleTest.java)与[Home 缓存](../../../src/test/java/org/zexnocs/teaneko/mc/feature/home/HomeServiceLifecycleTest.java)验证旧事件失效、中断后续提交、回滚清理和过期结果不回填。 |
| 扫描补全提供器时清理或递归登记，未初始化时查询 | [补全服务](../../../src/test/java/org/zexnocs/teaneko/mc/core/command/completion/FoliaCommandCompletionServiceTest.java)验证清理不等待扫描锁、取消的定义不会再发布，查询不会触发扫描。 |

本轮共 430 个生产源文件，Core 238 个、App 82 个、MC 110 个。合并源码导入与字节码引用后，42 个功能模块的 162 条边和 137 个包的 501 条边均未成环。顶层类型的 1,406 条字节码依赖未成环。直接对 529 个编译类运行 `jdeps` 得到 65 组同一顶层类型内部的关联。剔除嵌套归属元数据后，反汇编剩余 17 组均涉及生成的构建器。手写嵌套实现通过原有测试，未为本次重构增加排除项。

两轮独立发布包容器各有 367 个定义、113 个项目 Bean 和 169 条项目间直接依赖。经框架回到项目的装配环为 0 组。外部线程、网络重复帧、跨队列或经任意第三方阶段包装的等待关系不在该轮结论内。

## 异步调用链

[异步调用链计划](../../plan/old/async-chains.md)从 300 项测试继续。通过可控的完成阶段、独立执行器、实际任务与事件派发，以及本机回环 HTTP 服务安排回调顺序。测试在有界时间内检查最终结果、原始异常、实际执行次数和下一次独立请求。

| 路径 | 复现与结果 |
|---|---|
| [串行队列](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/KeyedStageQueueTest.java) | 跨队列双向、三个线程交叉、映射后返回及延迟组合曾等待超时。修复后闭环以 `IllegalStateException` 结束。两个必需后继都被拒绝，排在它们前面的独立操作仍执行。另验证任一分支可完成、只提交不等待、取消观察、异常恢复及 2,000 项连续出队。 |
| [任务服务](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/TaskTest.java) | 外部执行器返回结果、读取回执和异常链曾读到外部线程的标记。回调现在回到各自的分支。验证组合任务经 `finish()` 交回队列仍能查环、取消后不执行待启动回调、解码与超时只有一方能结算、提前收到失败回执时未退出的执行仍会过期。 |
| [事件](../../../src/test/java/org/zexnocs/teaneko/core/event/EventTest.java)与[指令](../../../src/test/java/org/zexnocs/teaneko/core/command/CommandDispatchTest.java) | 同一事件经外部阶段返回原分支被拒绝，线程复用后的独立派发成功。指令错误反馈和[平台回复](../../../src/test/java/org/zexnocs/teaneko/app/inbound/ReceivedMessageTest.java)保留原指令分支。 |
| [发送](../../../src/test/java/org/zexnocs/teaneko/app/sender/SenderServiceTest.java)与[响应](../../../src/test/java/org/zexnocs/teaneko/app/response/ResponseServiceTest.java) | 重试曾把迟到的 99 当成本轮的 2。取消后复用标识也曾收到旧值 11。现分别取得 2 和 22。未投递、重复、过期至重发间的旧帧不解码。慢解码失败不能终止新尝试，读取本轮响应失败则释放原登记。 |
| [HTTP](../../../src/test/java/org/zexnocs/teaneko/core/api_response/APIResponseServiceTest.java) | 两个请求倒序到达，各自收到自己的结果，缓存保留后发结果。验证参数哈希碰撞、请求头和方法的隔离。空响应明确失败，关闭时在途等待结束。 |
| [Folia 调度](../../../src/test/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionServiceTest.java)、[方块](../../../src/test/java/org/zexnocs/teaneko/mc/core/block/FoliaBlockServiceTest.java)、[书本](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/book/FoliaBookMenuServiceTest.java)和[模板](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/template/FoliaMenuTemplateServiceTest.java) | 受控执行域验证传送切换、方块唤醒被替换、书本确认与取消均保留原分支。文件操作经模板服务交回队列可以查环。 |

扩大验证通过 38 个套件的 247 项测试，随后选取其中 11 个套件的 128 项连续复跑两轮，均通过。另用本机 `build/AsyncQueueCheck.java` 直接加载 Shadow JAR，三个工作线程通过屏障同时放行三个独立队列的前项。重复 1,000 轮，3,000 个互等操作全部明确失败，3,000 个同键后续请求全部完成，工作线程和独立请求都未读到其他分支标记。此抽验未计入 JUnit 数量。

本轮生产源文件共 435 个，Core 242、App 83、MC 110。顶层类型有 1,433 条字节码依赖。合并显式导入和字节码后，42 个功能模块有 163 条跨模块依赖，138 个包有 510 条跨包依赖。三种口径均为 0 组循环。对 536 个编译类直接执行 `jdeps` 得到 66 组同一顶层内部关联。去除纯嵌套归属元数据后，17 组都涉及生成的构建器，既有手写类型守卫通过。

独立加载发布包的两轮内存 H2 上下文各有 367 个定义、113 个项目 Bean 和 169 条项目间直接依赖，经框架回到项目的装配循环为 0 组。外部平台须按原值回传每轮的 `echo`。本轮之后对原生组合的补充验证见下节。

## 异步等待与关闭

[本轮计划](../../plan/old/async-lifetime.md)从 334 项测试继续。新增与加强的用例通过受控的完成阶段、可中断工作线程、真实指令事件链和可手动推进的 Folia 调度验证以下路径。

| 入口 | 复现与验证结果 |
|---|---|
| [队列](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/KeyedStageQueueTest.java) | 原生映射复制、异步组合、异常恢复、双输入组合都曾掩盖互等。现能拒绝循环并保留独立候选。手动转发可声明必需前驱，委派视图转换一次，聚合结果保留所有必需等待。 |
| [操作生命周期](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/StageScopeTest.java) | 迟到依赖造成的循环同时结束最终结果。对不透明转发显式设置期限后队列可继续，共享输入仍能独立完成。外部句柄拒绝或抛出取消异常时，其他工作和本地结果仍能结束。 |
| [任务](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/TaskTest.java) | 取消、调用方超时、缓存过期和服务关闭原先都未中断实际工作。修正后四条路径均保持原始原因并中断可中断任务。替换执行器主动取消时，提交次数由三次降为一次。 |
| [平台响应](../../../src/test/java/org/zexnocs/teaneko/app/response/ResponseServiceTest.java)与[回复](../../../src/test/java/org/zexnocs/teaneko/app/inbound/ReceivedMessageTest.java) | 响应等待与本轮投递形成队列环时明确失败。取消、超时、过期和关闭能撤回在途或迟到的投递。扩大验证发现一次过期通知先于旧句柄释放，已调整正常结算顺序并连续复跑。 |
| [指令](../../../src/test/java/org/zexnocs/teaneko/core/command/CommandDispatchTest.java)与[调度](../../../src/test/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionServiceTest.java) | 撤回传播至实际指令和迟到的反馈。实体任务超时或关闭会撤销排队句柄，旧回调不再访问实体。服务端主动取消传送仍可观察，插件关闭仅结束本地等待。 |
| [书本](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/book/FoliaBookMenuServiceTest.java)、[模板目录](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/template/FoliaMenuTemplateServiceTest.java)与[渲染](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaTemplatedMenuServiceTest.java) | 替换或关闭撤回打开、确认、文件读取和实体渲染。单独取消观察不会取消会话，迟到窗口仍会清理。 |

过期顺序修正后，12 个套件的 127 项连续通过三轮。扩大到 39 个套件的 276 项后通过，最终又对 12 个套件的 130 项定向复核。各次结果有重叠。最终 JAR 另做 1,000 轮三队列并发抽验，3,000 个互等操作全部被拒绝，3,000 个后续请求全部完成。

生产源码为 Core 245、App 83、MC 110 个顶层类型。438 个顶层类型共 1,451 条字节码依赖。合并导入和字节码后，42 个模块有 163 条跨模块依赖，138 个包有 511 条跨包依赖，三种口径均无循环。直接分析 539 个编译类仍有 66 组同一顶层内部关联，去除嵌套归属元数据后为 17 组，手写类型守卫通过。独立发布包两轮 H2 各有 367 个定义、113 个项目 Bean、169 条项目直接依赖，经框架回到项目的装配循环为 0 组。

## 第三方适配与重启

2026 年 12 月 21 日从上一轮 364 项测试继续，范围见[归档计划](../../plan/old/adapter-lifecycle.md)。本轮重点是确认实际工作能否被撤回，以及旧回调还能访问哪些对象。

| 入口 | 复现与验证结果 |
|---|---|
| [队列](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/KeyedStageQueueTest.java)与[外部操作](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/StageScopeTest.java) | 第三方视图只在转换时提供前驱，原来会等到测试超时。改为立即拒绝闭环并保留后续请求。外部结果拒绝取消时原来还挂着两个回调。独立撤回观察后，直接声明和再次包装的转发回调均降为零，后续新观察可正常完成。 |
| [任务](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/TaskTest.java)与[事件](../../../src/test/java/org/zexnocs/teaneko/core/event/EventTest.java) | 执行中的扩展清除中断后，原来仍进入任务体或下一个监听器。现在会在下一步前停止，使用同一执行线程的独立任务仍可运行。 |
| [HTTP](../../../src/test/java/org/zexnocs/teaneko/core/api_response/APIResponseServiceTest.java) | 本机回环请求验证无效策略、单次等待期限、重试次数、取消后停止重试。重试耗尽时保留原始超时。关闭服务后，处理响应的网络线程在有界等待内退出，借用的调度器仍然可用。 |
| [发送与回执](../../../src/test/java/org/zexnocs/teaneko/app/sender/SenderServiceTest.java) | 真实事件、任务和响应服务配合受控异步通道。提前回执未覆盖写入失败。撤销晚交付的句柄，超时后可复用请求，同队列依赖明确失败。重建容器后，旧回执不能结束同一请求的新投递。 |
| [箱子](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuServiceTest.java)、[铁砧](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/anvil/FoliaAnvilMenuServiceTest.java)与[书本](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/book/FoliaBookMenuServiceTest.java) | 受控实体队列复现旧调度、共享操作留有回调、旧书本确认读取玩家。停用和重新初始化时，撤销排队工作并保留实际窗口清理。独占按钮内部先关闭窗口也可撤回随后返回的工作。 |
| [旧入口](../../../src/test/java/org/zexnocs/teaneko/LegacyServiceLifecycleTest.java) | 同一 JVM 两个容器交错关闭。原先五个兼容入口在关闭后仍有绑定。修正后旧容器销毁不会清除当前服务，最后一轮关闭后访问明确失败。 |

扩大验证 298 项通过。补充模板独占按钮后，15 个套件的 181 项定向测试连续三轮通过。补充组合适配器撤回验证后，同一范围的 182 项测试通过。各轮与全量测试有重叠。

发布包另跑两组各 1,000 轮抽验。并发登记、撤回与关闭时，外部取消动作只执行一次，借用的原结果仍能完成，相同服务重登记后旧句柄不影响新绑定。三队列交叉等待的 3,000 个互等操作被拒绝，3,000 个后续请求全部完成。

当前仍有 Core 245、App 83、MC 110 个生产顶层类型，合计 438 个。顶层类型字节码依赖 1,464 条，合并源码和字节码后，42 个模块间有 163 条依赖，138 个包间有 517 条依赖。这三个层级均未检测到循环。直接分析含嵌套类的 541 个编译类型时有 66 组同一顶层内部关联，去除嵌套归属元数据后为 17 组，手写嵌套实现依赖守卫通过。两轮独立内存 H2 分别检查了 367 个 Bean 定义、113 个项目 Bean 和 169 条项目直接依赖，未发现装配循环。

## 复现与回归

| 证据 | 复现或验证结果 |
|---|---|
| [扫描器重载](../../../src/test/java/org/zexnocs/teaneko/core/reload/AbstractScannerTest.java) 与 [真实 Spring 扫描](../../../src/test/java/org/zexnocs/teaneko/core/scanner/ScannerIntegrationTest.java) | 首次失败可以显式恢复。重扫中和重扫失败后仍可读取旧快照。代理监听器最初只触发 1 个预期回调，修正后 2 个回调按优先级各执行一次。 |
| [配置校验](../../../src/test/java/org/zexnocs/teaneko/core/database/configdata/ConfigFieldCheckerTest.java) | 已声明的校验器不可用或拒绝值时中止写入。 |
| [任务订阅](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/TaskTest.java) 与 [过期重试](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/ExceptionTaskTest.java) | 阶段查找失败原本导致测试超时，现以异常结束并可重用原键。另验证各次重试独立执行前后阶段、受检异常传播、返回值类型不符时保留订阅、强制结束后同键可再次注册。 |
| [指令事件链](../../../src/test/java/org/zexnocs/teaneko/core/command/CommandDispatchTest.java) | 模拟作用域拒绝，修复前默认正则方法仍执行 1 次。修复后拒绝路径执行 0 次，合法请求执行 1 次。取消后等待反馈，替换处理器后传播原始异常，清空反馈仍执行权限检查。三种操作各发布一次分发事件。 |
| [物品类型缓存](../../../src/test/java/org/zexnocs/teaneko/core/database/itemdata/ItemDataCacheServiceTest.java) | 区分尚未加载和已加载的空集合。完整查询与局部视图合并，外部修改和后续写入不影响已返回的集合。 |
| [权限和作用域](../../../src/test/java/org/zexnocs/teaneko/core/command/CommandAccessTest.java) | 旧写法提交后立即查询仍被拒绝。使用记录实际目标和键的 EasyData 测试替身验证写入、读取、撤销、禁止、上下文与作用域隔离。 |
| [执行域关闭](../../../src/test/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionServiceTest.java) 与 [指令适配器](../../../src/test/java/org/zexnocs/teaneko/mc/core/command/FoliaBukkitCommandAdapterTest.java) | 模拟传送已提交但服务端未返回，修复前关闭后仍等待。修复后取消插件等待，服务端完成不会改变旧结果。另覆盖回复释放、实体退休和关闭后迟到的回调。 |
| [配方](../../../src/test/java/org/zexnocs/teaneko/mc/core/recipe/FoliaRecipeServiceTest.java) 与 [批处理](../../../src/test/java/org/zexnocs/teaneko/mc/core/machine/FoliaBatchProcessorTest.java) | 两个生产入口覆盖容量、提交和部分写入失败时的恢复。 |
| [模板文件](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/template/FoliaMenuTemplateServiceTest.java) 与 [编辑器](../../../src/test/java/org/zexnocs/teaneko/mc/feature/menueditor/FoliaMenuEditorServiceTest.java) | 验证模板更新、保存冲突、草稿和编辑流程。 |
| [消息片段](../../../src/test/java/org/zexnocs/teaneko/app/message/ContentPartScannerTest.java) 与 [收件上下文](../../../src/test/java/org/zexnocs/teaneko/app/inbound/ReceivedMessageTest.java) | 五个原注册标识、文本 JSON、历史数据构建回复、指定与默认发送环境、指令来源和错误反馈阶段均通过。 |
| [配置反馈](../../../src/test/java/org/zexnocs/teaneko/app/config/ConfigMessageTest.java) | Spring 扫描一次，群组与私聊读取各自范围，分段失败传播至指令。发送异常不会被重复翻译为字段错误。 |
| [发送与响应](../../../src/test/java/org/zexnocs/teaneko/app/sender/SenderServiceTest.java) | 在实际任务与事件系统中验证投递一次、重复登记、回执解码、旧取消回调、关闭与失败清理。同步失败响应原先在 `TaskSubmittedState` 触发 `TaskIllegalStateException`。修复后一次重试执行两次投递，最终返回失败状态及空列表。 |
| [初始化扫描](../../../src/test/java/org/zexnocs/teaneko/mc/core/initializer/TeaNekoInitializerScannerTest.java) 与 [生命周期](../../../src/test/java/org/zexnocs/teaneko/mc/core/initializer/FoliaInitializerLifecycleTest.java) | 两个契约共用一个提供者只产生一项依赖。缺失或冲突时保留原计划，依赖失败时跳过消费者，已启动组件逆序关闭。 |
| [内容目录](../../../src/test/java/org/zexnocs/teaneko/mc/core/content/FoliaContentCatalogTest.java) | 用 Spring 注入真实目录和三个运行服务，校验接口共享同一目录。物品版本无效时配方工厂和方块恢复均未执行，已发布目录在关闭前仍可用。 |
| [单次执行](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/TaskTest.java)和[过期回调](../../../src/test/java/org/zexnocs/teaneko/core/actuator/task/ExceptionTaskTest.java) | 复现过期回调立即重用标识时的冲突、替换执行器后订阅超时和延迟提交被拒后等待超时。修复后同键可用、异常可观察，提前到达的失败回执会等当前阶段退出。 |
| [事务与缓存](../../../src/test/java/org/zexnocs/teaneko/SpringBeanBoundaryTest.java) | 快捷写入时事务有效，提交后缓存读取到 3。组合任务后续抛出受检异常，数据库与缓存仍为 3。缓存回调抛出重试异常时事务只执行一次，值为 4。组装后刷新的 EasyData 视图仍可接收写入和删除。 |
| [玩家监听](../../../src/test/java/org/zexnocs/teaneko/mc/FoliaPlayerLifecycleTest.java)和[方块恢复](../../../src/test/java/org/zexnocs/teaneko/mc/core/block/FoliaBlockServiceTest.java) | 使用实际注册的监听器重放旧轮次事件。旧登录不再触发 Home 预加载，旧退出不移除新连接，旧区块回调不能激活新一轮方块。 |

## 最终构建与运行

使用 Java 25 和本机缓存强制执行以下命令。

```powershell
.\gradlew.bat --offline compileJava test processResources shadowJar --rerun-tasks --console=plain
git diff --check
git diff --cached --check
```

- 消息与声明解耦完成时共 51 个测试套件、229 项测试，发布包内有 507 个项目类。
- 包级解耦后，Gradle 强制执行 9 个任务。JUnit XML 共 52 个测试套件、234 项测试，失败、错误和跳过均为 0。旧版 `ItemDataTest`、`TestFileTest` 和夹具 `DefaultTestFileConfig` 仍通过[构建配置](../../../build.gradle.kts)排除，未计入该数字。
- 包级整理时迁移 26 个生产类型，连同此前的 15 个生产文件和 4 个测试文件逐项核对。原路径及内部类、已删除的任务缓存工厂和指令匿名处理器均未残留。419 个生产源文件与顶层编译类型一一对应，剔除构建工具后，发布包内 505 个项目类与编译输出一致。既有 `@since` 均保留。
- 类与 Bean 解耦后，9 个 Gradle 任务均重新执行。JUnit XML 共 54 个测试套件、245 项测试，失败、错误和跳过均为 0，沿用上面的三个排除项。423 个源文件各有对应顶层类型。512 个编译类剔除 3 个构建工具类后，与发布包内 509 个项目类一致。已核对旧的方块区块键和配方匹配匿名类未残留，原有 `@since` 均保留。
- 运行时解耦后重新执行全部 9 个 Gradle 任务，56 个测试套件共 300 项测试，失败、错误、跳过均为 0，沿用既有构建排除项。430 个顶层类型与源文件对应。529 个编译类剔除 3 个构建工具类后，与发布包内 526 个项目类一致。
- 异步调用链重构后强制执行全部 9 个 Gradle 任务。JUnit XML 共 57 个套件、334 项测试，失败、错误、跳过均为 0，沿用既有构建排除项。435 个顶层类型与生产源文件一致，536 个编译类去掉 3 个构建工具类后与发布包的 533 个项目类完全一致。旧队列内部类和调整前的阶段路径均未残留。
- 异步等待与关闭重构后强制重新编译、测试、生成资源和打包。9 个 Gradle 任务全部执行，JUnit XML 为 58 个套件、364 项测试，失败、错误、跳过均为 0。438 个顶层类型均有对应源码，539 个编译类扣除构建工具后与 JAR 内的 536 个项目类一致。旧的 `ScopedStage$Observer` 及先前迁移的类均未残留。
- 第三方适配和重启清理完成后，强制执行全部 9 个 Gradle 任务。JUnit XML 为 59 个套件、387 项测试，失败、错误和跳过均为 0。438 个生产顶层类型与源码一致，541 个编译类去除 3 个构建工具类后与包内 538 个项目类一致。
- `build/libs/TeaNeko-MC-1.0.0.jar` 包含入口和 Spring 资源加载器，未包含开发配置、Bukkit API 类或描述生成器。包内 `plugin.yml` 与生成结果一致，机器名为 `TeaNekoMC`，版本为 `MC-1.0.0`，API 版本为 `26.2`，已声明 Folia 支持。模板管理权限默认为 `op`。
- 在 JUnit 之外，直接加载发布 JAR，使用同一内存 H2 先后创建两个独立 Spring 应用上下文。第一轮授予权限和作用域许可后设置显式禁止。第二轮重建上下文，确认禁止仍生效，解除禁止后再次读到原许可，随后撤销许可。两轮分别用 JDBC 核对 `command_data` 中四组命名空间、目标、键及布尔值，每组恰好一行。两轮均通过。 同一内存库还验证了 EasyData 在组装写入后刷新缓存、提交文本和数字、重建上下文后读回，以及显式删除和赋空后的持久化结果。
- 同一内存 H2 还通过物品写任务验证。先设置 7、增加 3、扣减 2，得到 8。一次事务中增加 1 再扣减 10 触发数量不足，数据库与缓存都保持 8。重建上下文后读回 8，再扣减 5，按拥有者和类型查询并与 JDBC 核对均为 3。以上是独立抽验，未连接部署数据库。
- 在独立目录使用 Folia 26.2、回环地址和外部 `prod` 配置指定的内存 H2。插件完成 Spring 启动并注册三个指令。控制台执行 `teaneko` 收到 Core 就绪反馈，`home` 和 `menutemplate list` 分别返回玩家和游戏内管理员限制。随后正常执行 `stop`，进程退出码为 0。已核对独立服加载的 JAR 与最终 Shadow JAR 的 SHA-256 相同。
- 运行时重构后的独立服日志位于本机 `build/folia-modules-jj51efjq/logs/latest.log`。三个控制台指令均收到预期反馈，正常停服退出码为 0。与发布 JAR 对照的 SHA-256 为 `99ea182b65b512869ac8dc47d33cfdd6670e94975b73d354e8b22233f8794e45`。
- 异步调用链重构后的独立服日志位于本机 `build/folia-modules-wtvkkvst/logs/latest.log`。三个指令均收到预期反馈，正常停服退出码为 0。测试服插件和发布 JAR 的 SHA-256 均为 `88c671aaf4a2dd23a920429ecc443fdca21c269067b0209a4fefdc7e5b12b5a4`。
- 异步等待与关闭重构的独立服日志位于本机 `build/folia-modules-0s2gy2t3/logs/latest.log`。三个控制台反馈均符合预期，正常停服退出码为 0。测试服和发布 JAR 的 SHA-256 均为 `5e24d8f5d5f9127b22184f669c3fb756a87e7eeeb50c1f0c2978cd6201dd8b01`。
- 第三方适配和重启清理的独立服在同一目录正常启停两轮，两次均收到三个控制台反馈，退出码均为 0。第二轮日志位于本机 `build/folia-modules-frv_trnb/logs/latest.log`。实际加载的插件与发布 JAR 的 SHA-256 均为 `cf359fb641e5e6fba51c2738e4ef34960245dd4da4a59252b6197a80cfb6d10d`。
- 本机 `run` 下没有散落的 class 文件。`run/plugins/TeaNeko-MC-1.0.0_RunServer_plugin.jar` 仍是旧调试包，含旧目录类。测试只使用本次构建的 Shadow JAR，没有替换运行目录或部署服务器。

## Folia 26.3 部署验证

2026 年 12 月 22 日，以 Java 25 和 `26.3.build.31-stable` 强制重新编译、测试、生成资源和打包。59 个套件共 387 项测试，失败、错误和跳过均为 0，沿用原有集成测试排除项。已离线检查 `runFolia` 任务图，未启动本地调试世界。

- Shadow JAR 的 SHA-256 为 `0d8ec115752fa1e53358e2762f9b1b57d6e74a6b618959144250a0f88acfd3de`。包内 538 个项目类与编译输出逐项一致。入口类和生成的 `plugin.yml` 齐全，声明 Folia 支持与 API 26.3，未带入开发配置、Bukkit API 或描述生成器。
- 更新脚本的 7 项测试覆盖稳定版与预览版筛选、补丁版本排序、禁止降级、下载损坏、断网回退及新旧安装写入记录失败时的恢复。在 Linux 隔离目录使用真实核心，模拟写入失败后还原 26.2，再正常升级至 26.3 #31，核对了备份、Mojang 缓存和世界标记。后续 26.4 的版本选择使用模拟发布数据验证。
- 隔离环境通过插件加载、指令响应、并发启动拦截和正常停服检查。更新程序保留已有世界。[实机验收](next.md#仍需实机验证)单独安排。
