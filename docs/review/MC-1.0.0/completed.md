# 已完成的重构和扩展迁移

[下一步实施与实机验收](next.md) · [审查依据](evidence.md) · [目录地图](../../architecture.md)

## 审查发现与处理

| 原有问题 | 本次处理 |
|---|---|
| 扫描器清空旧集合后再逐项写入，首次失败和重扫失败缺少明确边界 | [扫描发现](../../../src/main/java/org/zexnocs/teaneko/core/scanner/README.md) 与 [索引发布](../../../src/main/java/org/zexnocs/teaneko/core/reload/README.md) 分开。首次失败明确报告未就绪，显式重载可恢复。重扫失败继续使用上一份完整快照。 |
| Spring 代理可能遮蔽监听器注解，普通类扫描与组件扫描范围不同 | 统一根包和类加载器，通过目标类型发现声明，调用代理可执行的方法。保留 Folia 提供的 Bukkit 类资源读取路径。 |
| 指令帮助、执行、注册与补全重复解析，正则默认方法遗漏检查 | [指令模块](../../../src/main/java/org/zexnocs/teaneko/core/command/README.md) 共享注册清单与预编译的参数声明。前缀和正则默认方法共用客户端类型、作用域与权限检查。 |
| 权限包写入和查询的键不一致，App 自行组装作用域数据库任务 | 统一为现有查询格式。权限与作用域管理器绑定当前上下文，App 负责解析群组，写入阶段由 Core 返回。 |
| 阶段准备失败可能留下未完成的任务，缓存服务反向依赖计时器 | 提交时统一处理准备与执行失败，同键可重新提交。定时清理由 [CacheCleanupTask](../../../src/main/java/org/zexnocs/teaneko/core/actuator/timer/CacheCleanupTask.java) 驱动，缓存服务维护注册表。 |
| 非玩家回复携带发送者，传送等待可能跨越停服 | [执行域服务](../../../src/main/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionService.java) 管理短期回复句柄。全局查询、实体或区域调度共用一次启动的状态，关闭时取消插件的等待。 |
| 配方与批量加工分别实现装入及失败回滚 | [库存模块](../../../src/main/java/org/zexnocs/teaneko/mc/core/inventory/) 在副本上计算完整批次并统一写入和逆序恢复。配方版本、材料校验、工作量限制仍由各调用方负责。 |
| 平台菜单依赖管理指令，预览和运行时重复构造外观 | [管理员编辑器](../../../src/main/java/org/zexnocs/teaneko/mc/feature/menueditor/README.md) 拥有草稿、权限和编辑流程。[平台菜单](../../../src/main/java/org/zexnocs/teaneko/mc/core/menu/README.md) 拥有会话、模板读写与渲染。 |
| 消息数据同时引用客户端和回复工具，历史查询也需要传递收件上下文 | [通用消息](../../../src/main/java/org/zexnocs/teaneko/app/message/README.md)只提供消息字段。[收件上下文](../../../src/main/java/org/zexnocs/teaneko/app/inbound/README.md)关联客户端，工具箱和回复构建器可独立读取已有消息。 |
| 发送任务与响应表互相依赖，重复登记和构造任务名时会序列化正文 | [发送通道](../../../src/main/java/org/zexnocs/teaneko/app/sender/README.md)处理协议投递。[响应服务](../../../src/main/java/org/zexnocs/teaneko/app/response/README.md)登记解码元数据，统一释放关联标识。任务名称和重复登记异常不再包含请求正文。 |
| 平台在投递回调结束前返回失败状态，会在未就绪的任务上触发重试 | 等本次任务体完成后再安排重试。提前完成或取消的任务不会再次进入等待状态。 |
| 普通与转发构建器重复定义策略，部分指令在平台反馈前完成 | 统一消息构建器和完成阶段。配置指令按已发布的客户端范围选择消息渠道，字段操作和反馈异常分开处理。 |
| 目录在构造期直接收集定义，会与注入服务的扩展互相依赖 | [加载器](../../../src/main/java/org/zexnocs/teaneko/mc/core/content/FoliaContentLoader.java)依赖模块和独立声明，服务只依赖目录的只读接口。初始化器可以发布独立对象的多个接口，消费者只等待同一提供者一次。 |
| 任务配置、阶段、阶段链和任务实例首尾相连 | [阶段链](../../../src/main/java/org/zexnocs/teaneko/core/actuator/task/api/ITaskStageChain.java)只提供标识、名称、重试信息和继续执行入口。每次尝试有独立的阶段游标。 |
| 指令事件持有具体分发器，参数元数据依赖执行过程 | 事件持有本次分发的后续操作，监听器仍可取消或替换处理器。执行与补全读取同一份[参数声明](../../../src/main/java/org/zexnocs/teaneko/core/command/metadata/CommandArgumentPlan.java)。 |
| EasyData 的声明依赖运行服务，ItemData 的缓存与创建接口要求传入具体 DTO | [EasyData 声明](../../../src/main/java/org/zexnocs/teaneko/core/database/easydata/api/)只依赖数据契约。物品读写共用视图接口，写任务与具体 DTO 同包，缓存返回不可变的类型集合。 |
| MC 指令快照和补全声明反向引用注册与运行逻辑 | [指令上下文](../../../src/main/java/org/zexnocs/teaneko/mc/core/command/api/)和[补全契约](../../../src/main/java/org/zexnocs/teaneko/mc/core/command/completion/api/)均可脱离扫描器和分发器引用。 |
| 方块服务与状态对象互相引用，库存菜单接口和布局互相引用 | 方块字段归入[存储包](../../../src/main/java/org/zexnocs/teaneko/mc/core/block/storage/)，状态对象仍在写入前向方块服务复核实例与载体。库存菜单与布局、按钮同包，模板声明独立保留。 |
| 定时器、文件配置和指令异常的说明引入了反向依赖 | 用调用契约说明行为与失败条件，移除仅用于 JavaDoc 的反向导入。 |
| 任务订阅、执行和重试三个 Bean 相互注入 | [订阅服务](../../../src/main/java/org/zexnocs/teaneko/core/actuator/task/TaskService.java)负责提交、状态切换和最终通知。执行器只返回一次尝试的结果，策略只判断是否重试。拒绝提交、过期和迟到回执均按对应的订阅收尾。 |
| 数据库配置回指具体服务，快捷写入绕过事务代理，缓存失败可能重放已提交的事务 | 快捷与组合任务均由独立的[事务组件](../../../src/main/java/org/zexnocs/teaneko/core/database/base/DatabaseTransaction.java)执行。缓存回调在提交后运行，失败时向调用方报告。EasyData 写入更新当前视图，物品 DTO 通过工厂创建写任务。 |
| 方块监听器持有整套服务，菜单句柄和服务互相依赖 | [方块运行状态](../../../src/main/java/org/zexnocs/teaneko/mc/core/block/FoliaBlockRuntime.java)由一次启动独占。菜单句柄只接收绑定会话的更新、替换和关闭操作，调用方式不变。 |
| 嵌套实现反向读取外层对象，旧登录事件在重启后仍能触发预加载 | 单独绑定任务过期回调、参数匹配环境、缓存写入、回复表和监听轮次。内置原料工厂与匹配接口分开。 |
| 监听器可把事件经后继、托管任务或执行域切换送回原分支，泛型监听器可能重复触发 | [事件服务](../../../src/main/java/org/zexnocs/teaneko/core/event/EventService.java)按分支核对事件实例和深度。托管任务、队列和 Folia 调度恢复提交时的标记，空快照隔离无关请求。扫描跳过桥接与合成方法。 |
| 队列等待自己的后继、跨队列相互等待、同步重试层层堆叠 | [串行队列](../../../src/main/java/org/zexnocs/teaneko/core/actuator/task/KeyedStageQueue.java)与任务组合使用同一套等待关系，覆盖映射、延迟组合、失败恢复和多个候选。队列内部按前项结果推进，调用方取消观察不提前放行。任务重试信号依次消费。 |
| 原生阶段组合、转发或迟到的投递隐藏同队列等待 | [阶段视图](../../../src/main/java/org/zexnocs/teaneko/core/actuator/task/result/ScopedStage.java)和原生 Future 组合跟踪实际输入。手动转发可声明必需前驱，动态投递会重查响应所在分支。 |
| 取消订阅后工作仍占用执行器，指令和菜单结束后仍保留调度 | [StageScope](../../../src/main/java/org/zexnocs/teaneko/core/actuator/task/result/StageScope.java)按请求或启用周期管理独占句柄。任务撤回可中断工作线程，指令和投递覆盖迟到的句柄。Folia 实体任务可撤销，传送保留服务端原操作。 |
| 第三方视图只在转换时提供依赖，取消后仍强引用等待回调 | [适配器入口](../../../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#取消与期限)允许声明必需前驱、期限与独立撤销操作。声明本身不向外部源登记回调，撤回观察时摘除本次转发。 |
| 工作处理了中断后仍进入后续阶段，旧窗口留下队列和交互回调 | 任务和事件在继续处理前检查本次执行权。窗口按会话撤回排队任务、独占动作与共享观察。过期书本回调在访问玩家前先验证会话。 |
| 关闭后 HTTP 线程仍存活，旧容器仍被兼容入口持有 | 网络线程与连接池归当前实例管理。EasyData 兼容工厂与配置键构造入口在容器销毁时撤销本轮登记。 |
| 动态登记重入、初始化早于扩展创建、扫描回调持锁 | [重载服务](../../../src/main/java/org/zexnocs/teaneko/core/reload/README.md)在容器刷新时发现组件，保留嵌套注册成功的独立条目。定时器、缓存与模板通知共用[回调登记](../../../src/main/java/org/zexnocs/teaneko/core/framework/lifecycle/CallbackRegistry.java)。 |
| 提前回执掩盖投递失败，旧响应结算了重试或复用标识的新请求 | [响应服务](../../../src/main/java/org/zexnocs/teaneko/app/response/README.md)分开管理本地标识和每轮协议 `echo`，投递成功后凭单次任务凭据提交结果。过期、取消、重复和迟到解码不会完成新尝试。 |
| 第三方切换线程后，事件、指令、菜单或方块回调继承了外部线程的标记 | [任务上下文](../../../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#跨线程交接)保存登记分支。未显式绑定时沿用阶段的创建分支，退出回调恢复执行线程原有的标记。 |
| HTTP 旧结果覆盖新缓存、不同参数共用响应，空响应或关闭未结束订阅 | [HTTP 服务](../../../src/main/java/org/zexnocs/teaneko/core/api_response/README.md)按请求内容匹配，按登记顺序更新缓存，空响应明确失败，关闭或取消撤回网络订阅。 |
| 关闭和注册交错、旧指令继续分发、模板自刷新与方块身份重入 | [指令](../../../src/main/java/org/zexnocs/teaneko/mc/core/command/README.md)按注册轮次隔离。[菜单](../../menu.md)共用监听生命周期，按渲染分支和通知路径识别反馈。方块服务隔离同一位置的身份变更。 |
| 扩展收集期间重入、关闭后重新发布、物品工厂互相调用 | 内容、方块、配方、物品和补全共用[单实例登记](../../../src/main/java/org/zexnocs/teaneko/core/framework/lifecycle/RegistrationSlot.java)。在锁外构建和绑定，失败撤回本次登记。物品工厂按当前同步调用分支检查重复进入。 |
| 登录监听器或预加载在注销后仍更新缓存，提供器查询触发重新扫描 | 玩家目录和 Home 各自绑定本轮监听器，注销和回滚使旧预加载失效。指令补全只查询初始化时发布的提供器和定义。 |

## 扩展迁移

包名均省略 `org.zexnocs.teaneko.` 前缀。直接引用下列类型或实现相应接口的扩展需要更新源码并重新编译。 仅使用普通订阅、`IEasyDataDto`、菜单句柄或内容声明的调用方可沿用原入口。旧版 `pushQuickTask` 调用即便忽略结果，仍须重新编译。

| 原使用方式 | 当前入口 |
|---|---|
| `core.actuator.task.interfaces` 的 `ITask`、`ITaskConfig` 和任务根包的 `TaskConfig`、`TaskRetryStrategy` | 统一从 `core.actuator.task.api` 导入。服务接口仍在 `core.actuator.task.interfaces` |
| `core.actuator.task.interfaces.ITaskResult` 和任务根包的 `TaskResult`、`EmptyTaskResult`、`TaskFuture` | 从 `core.actuator.task.result` 导入。继续用 `finish()` 取得可取消的 Future，交给其他调用方组合时用 `finishStage()`。`thenCompose` 接受 `CompletionStage` |
| 自定义 `ITaskStage.process(TaskStageChain)` 或调用 `chain.getTask()` | 使用 `process(ITaskStageChain chain)`。通过 `getTaskKey()`、`getTaskName()`、`getCurrentRetryCount()`、`getMaxRetries()` 读取信息，通过 `next()` 继续执行。阶段可以抛受检异常 |
| 自定义 `ITaskService` 或按可复用 UUID 接收结果 | 实现[任务服务](../../../src/main/java/org/zexnocs/teaneko/core/actuator/task/interfaces/ITaskService.java)的四参数 `subscribeWithFuture` 及按 `TaskRegistration` 完成、撤回的重载，并实现 `currentAttempt(subscription)`。发送时取本轮凭据，回执使用该凭据，整次撤回使用订阅凭据。原三参数订阅仍可用。手动构造 `TaskExecuteService` 时补充受管理的 `ScheduledExecutorService` |
| 在 Bean 构造或依赖注入期间读取扫描结果 | 把读取放到初始化或其后。需要早于容器刷新注册映射的入口显式初始化所需索引，见 [WebSocket 配置](../../../src/main/java/org/zexnocs/teaneko/app/_app_config/WebSocketConfig.java) |
| 经过外部执行器或阶段转发结果 | 交接前用 `core.actuator.task.context.TaskContext.capture()` 包装回调或执行器。先用 `core.actuator.task.result.ScopedStage.from(stage)` 接入外部阶段，再组合队列操作。手动转发用 `dependsOn` 声明必需前驱，等待多项用 `ScopedStage.allOf`。`KeyedStageQueue.submit` 签名保持不变 |
| 指令或消息适配器返回共享任务 | 只交付 `ScopedStage.readOnly` 视图或独立观察句柄。指令、投递和构建器会撤回本次独占的操作。详见[取消与期限](../../../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#取消与期限) |
| `ITaskExecuteService.__executeTask`、`__executeTaskRetry` | 合并为 `execute(ITask<?> task)`，返回 `CompletableFuture<ITaskResult<?>>`。正常完成值允许为 `null`，表示等待外部回执。订阅撤回时须响应 `cancel(true)`，正常提前回执用 `cancel(false)`，执行器主动取消不重试 |
| `ITaskRetryService.__retryTaskWithResult`、`__retryTaskWithException` | 实现两个 `shouldRetry(task, result)`、`shouldRetry(task, failure)` 重载。订阅服务使用判断结果安排重试。执行器和策略的构造器移除反向服务参数 |
| 直接构造 `TaskSubmittedState` 或读取其执行结果 | 由订阅服务传入 `CompletionStage<TaskExecutedState>` 标记本次退出。业务结果通过订阅返回的 `TaskFuture` 获取 |
| `core.command.CommandData` 与 `core.command.interfaces.ICommandClient` | 从 `core.command.api` 导入 |
| `core.command.CommandMapData` 和 `core.command.CommandArgumentPlan` | 从 `core.command.metadata` 导入 |
| 直接调用 `CommandDispatchEvent.getDispatcher()` 或 `CommandDispatcher.__dispatchForEvent` | 统一从 `ICommandDispatcher.dispatch` 进入。监听器取消事件后用 `setCompletionStage` 交回异步反馈。手动构造事件的首参改为 `Function<CommandDispatchEvent, CompletionStage<Void>>`，只在未取消时执行 |
| `core.database.easydata.BaseEasyDataObject` 和 `easydata.core.interfaces` 中的 `IEasyDataDto`、`IEasyDataDtoTaskConfig` | 从 `core.database.easydata.api` 导入。服务入口仍为 `core.database.easydata.core.interfaces.IEasyDataService` |
| `IDatabaseService.pushQuickTask(...)` 原返回 `void` | 返回 `CompletionStage<ITaskResult<Void>>`，可直接组合后续反馈。由 Spring 注入 `IDatabaseService`，不再手动构造 `DatabaseService` |
| `IDatabaseTaskConfig.__getTaskConfig()`、`IDatabaseService.__executeTaskWithTransaction`、`__executeTaskWithCache`、`__getMaxRetryCount` | 改用 `DatabaseTaskConfig` 的 `addTransactionTask`、`addCacheTask` 和 `pushWithFuture()`。阶段常量使用 `IDatabaseService.TASK_STAGE_NAMESPACE`，重试配置仍为 `tea-neko.database.max-retry-count` |
| `core.database.itemdata.data` 的 `ItemDataDTO`、`ItemDataDTOTaskConfig` 和 `itemdata.interfaces.IItemDataConfigService` | 三者移至 `core.database.itemdata`。业务侧继续使用 `core.database.itemdata.interfaces.IItemDataDTO`，JPA 实体保留在 `data` |
| 手动构造 `ItemDataDTO<T>` | 优先通过 `IItemDataDtoService.createItemDataDto(...)` 获取视图。构造器首参为 `BiFunction<ItemDataDTO<T>, String, IItemDataDtoTaskConfig<T>>`，可传入 `configService::buildDatabaseTaskConfig` |
| 自定义 `IItemDataCacheService`、`IItemDataCreateService` 或 `IItemDataDtoService` | `putCache` 和 `createIfAbsent` 接收 `IItemDataDTO<?>`，`createItemDataDto` 返回 `IItemDataDTO<T>` |
| `mc.core.command` 的 `FoliaCommandActor`、`FoliaCommandClient`、`FoliaCommandContext` | 从 `mc.core.command.api` 导入 |
| `mc.core.command.completion.interfaces` 的 `IFoliaCommandCompletionProvider`、`IFoliaCommandArgumentTypeHandler` 和 `completion.model.FoliaCommandCompletionContext` | 从 `mc.core.command.completion.api` 导入。补全注册元数据仍在 `completion.model` |
| `mc.core.block.state.FoliaBlockField` | 改为 `mc.core.block.storage.FoliaBlockField`。状态入口仍为 `mc.core.block.state.FoliaBlockState` |
| `mc.core.menu.api.IFoliaInventoryMenu` | 改为 `mc.core.menu.IFoliaInventoryMenu`。模板接口和注解仍在 `mc.core.menu.api` |
| `app.message.api.ITeaNekoMessageData` 的客户端和回复能力 | 通用字段仍在 `app.message.api.ITeaNekoMessageData`。收件适配器实现 `app.inbound.api.ITeaNekoReceivedMessage`，默认实现使用 `TeaNekoReceivedMessage.builder().client(...)`，补齐其余通用字段。历史记录仍使用 `TeaNekoMessageData`，其构造器不再接收客户端 |
| `app.message.TeaNekoMessageReceiveEvent` 和 `app.sender.SentEvent` | `app.inbound.TeaNekoMessageReceiveEvent` 和 `app.sender.api.SentEvent`。需要回复的指令使用 `CommandData<ITeaNekoReceivedMessage>` |
| 请求通过 `ISendData.getClient()` 使用整个客户端 | 返回类型为 `ISendTransport<ISendData<?>>`。已有 `IClient` 实现可继续作为通道，默认使用 `send(String)` |
| 自定义 `ISendData`、发送事件或传输通道 | 实现 `toSendString(String echo)`，编码传入标识。标准 JSON 请求已经支持。标准事件调用 `SendAttempt.deliver(getData())`。异步通道覆盖 `sendAsync` 并交付本次写入的取消权，同步通道和 lambda 沿用原入口。详见[平台适配器](../../../src/main/java/org/zexnocs/teaneko/app/sender/README.md#平台适配器) |
| 第三方异步操作另建结果或单独提供撤销函数 | 已知前驱可通过 `dependsOn` 声明。需要期限和撤销操作时使用 `ScopedStage.external(source, timeout, abort, required)`。普通共享操作只交付 `ScopedStage.observe` |
| HTTP 适配器 | 单次等待毫秒数必须为正，重试次数和间隔必须非负。重试耗尽保留最后一次实际错误，处理超时时可直接识别 `TimeoutException` |
| 会话持有的异步按钮工作 | 默认继续借用。独占的单次操作使用 `withOwnedAction` 或模板的 `ownedAction`，见[菜单说明](../../menu.md) |
| 直接登记或删除 `echo`，或实现 `IResponseService` | 业务方沿用 `ISenderService.send`。`dispatch` 的投递参数从 `Supplier` 改为接收本轮标识的 `Function`。自管任务调用 `register` 后在每轮投递前调用 `beginAttempt(registration)`。平台必须原样返回本轮标识。撤回时传原登记实例 |
| 自定义 `IFoliaCommandService` 或直接创建平台指令适配器 | [IFoliaCommandDispatcher](../../../src/main/java/org/zexnocs/teaneko/mc/core/command/interfaces/IFoliaCommandDispatcher.java)提供 `isActive()` 与 `dispatch`。服务继承此接口并保留 `registerAll`，适配器接收本轮分发器 |
| 直接使用 `IFoliaCommandCompletionProviderRegistry` | 首次查询和清理后再次查询前调用 `initialize()`。`resolve` 仅查询已发布快照，未初始化时明确失败。标准[补全编译器](../../../src/main/java/org/zexnocs/teaneko/mc/core/command/completion/FoliaCommandCompletionDefinitionCompiler.java)自动完成初始化 |
| 普通和转发构建器的 `void send()`、快捷发送和 `void sendByPart(int)` | 共用 `IMessageSenderBuilder`。覆盖这些方法的适配器返回 `CompletionStage<Void>`，分段发送需等所有分段完成。需要回执时继续用 `sendWithFuture()` |
| 手工构造 App 指令和服务 | 优先由 Spring 注入。`SenderService` 注入响应和事件服务，`TeaNekoConfigCommand` 增加 `TeaNekoConfigNamespaceScanner`，`TeaNekoCommandConverter.getScopeId` 接收 `ITeaNekoUserData` |
| 运行服务直接注入 `FoliaContentCatalog` | 按需使用 `IFoliaItemDeclarations`、`IFoliaBlockDeclarations` 或 `IFoliaRecipeDeclarations`。方块和配方读取 `IFoliaItemRegistry`。内容扩展仍提交原有模块或独立定义 |
| 直接初始化 `FoliaContentCatalog` 或以其具体类型声明初始化依赖 | 容器注入无构造依赖的目录和负责装载的 `FoliaContentLoader`。依赖声明优先使用上面的只读接口。必须依赖具体初始化器时使用 `FoliaContentLoader.class` |
| `@TeaNekoInitializer.dependsOn` 只接受具体初始化器 | 仍然支持具体类型。跨模块可依赖继承 `IFoliaInitializerDependency` 的业务接口，独立发布对象由初始化器的 `publication()` 返回。默认返回自身 |
| `core.utils.scanner`、其下的 `inerfaces` 和 `exception` | `core.scanner`、`core.scanner.interfaces` 和 `core.scanner.exception` |
| `core.database.configdata.IConfigFieldCheckerScanner` | `core.database.configdata.scanner.ConfigFieldCheckerScanner` |
| `core.framework.lifescycle`、`LambdaPausable` | `core.framework.lifecycle`、`ILambdaPausable` |
| 自定义扫描器分两步清空和填充 | 继承 `AbstractScanner<S>`，在 `scan()` 返回完整快照，通过 `snapshot()` 读取 |
| 自定义缓存服务承担定时任务 | 实现 `ICacheService.autoCleanAll(Instant)`，由计时器模块触发 |
| 手工拼装指令元数据、按方法反复解析 | 通过 `CommandScanner.getCommands()` 取得声明，别名共享一个对象。使用 `getSubCommands()` 读取只读子指令表。手动构建时提供目标类型 `commandType`。自定义 `ICommandArgumentProcessor` 实现接收 `CommandArgumentPlan` 的重载 |
| 直接构造权限或作用域管理器 | 优先注入管理器接口。构造器接收 `IEasyDataService`。自定义 `ICommandScopeManager` 实现需提供 `setScopeAllowed` 和 `setScopeBanned` |
| `mc.core.menu.editor` 与 `mc.core.menu.command` | `mc.feature.menueditor`、`mc.feature.menueditor.command` 和其下的 `completion` |
| `mc.core.command.TeaNekoStatusCommand` | `mc.feature.status.command.TeaNekoStatusCommand` |
| 通过执行域服务转发指令回复 | 将 `FoliaCommandActor.sendMessage(...)` 接入返回的完成阶段 |
| 内容模块、配方提供器和原料匹配器接收 `FoliaItemService` | 将 `recipes`、`matches` 和 `validate` 中的物品参数改为 [IFoliaItemRegistry](../../../src/main/java/org/zexnocs/teaneko/mc/core/item/api/IFoliaItemRegistry.java)。物品定义和注册生命周期由平台管理 |
| `IFoliaIngredientMatcher.plain/exact/custom/anyOf` | 使用同包 [FoliaIngredientMatchers](../../../src/main/java/org/zexnocs/teaneko/mc/core/recipe/api/FoliaIngredientMatchers.java) 的同名静态工厂。自定义条件继续实现 `IFoliaIngredientMatcher` |

插件入口、三个 Minecraft 指令及其 Bukkit 权限节点不变。包迁移不改变数据库表、现有命名空间、物品或配方标识。没有增加具体机器、作物或配方，也没有更改模板文件格式。
