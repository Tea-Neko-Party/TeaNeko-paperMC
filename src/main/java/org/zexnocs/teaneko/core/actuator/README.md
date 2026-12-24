# 一. Actuator 结构介绍

`actuator` 是 TeaNeko Core 的异步执行与定时调度模块，主要负责把业务逻辑包装成可追踪、可重试、可串联的任务。

| 模块 | 作用 |
|:---:|---|
| `task` | 异步任务模型。提供 `TaskConfig`、`TaskService`、`TaskFuture`、任务阶段链和重试策略。 |
| `timer` | 定时器模型。按固定频率、固定延迟、智能频率或 Cron 表达式周期性提交 task。 |

# 二. Task 模块

## 1. 核心模型

[task/api](task/api/) 定义任务配置、重试策略和阶段契约。[task/result](task/result/) 提供执行结果与完成链。[task/interfaces](task/interfaces/) 提供订阅、执行和重试服务的协作接口，执行器和扫描器位于 [task](task/)。

| 类或接口 | 作用 |
|:---:|---|
| `TaskConfig<T>` / `ITaskConfig<T>` | 描述一次任务的执行配置，包括名称、`MethodCallable<ITaskResult<T>>`、延迟、重试、阶段链和过期时间。 |
| `Task<T>` / `ITask<T>` | 一份订阅的标识、执行状态、重试次数、当前尝试的完成阶段和调用方可观察的 `TaskFuture`。 |
| `TaskResult<T>` / `ITaskResult<T>` | 任务结果。`isSuccess()` 决定是否成功，`getResult()` 返回业务结果。 |
| `EmptyTaskResult` | 无返回值任务的成功结果，结果类型是 `Void.class`。 |
| [TaskFuture](task/result/TaskFuture.java) | 用 `thenApply`、`thenCompose`、`thenComposeTask`、`exceptionally`、`handle` 和 `whenComplete` 组合结果。`finishStage()` 交给后续异步流程，`finish()` 保留原生 Future 的完成权。 |
| [StageScope](task/result/StageScope.java) | 以单次请求或一个组件的启用周期为单位登记自有句柄。需要汇合动态工作时绑定最终结果。 |
| `TaskService` / `ITaskService` | 登记订阅，协调执行、回执、重试和过期，统一完成原订阅。 |
| [TaskRegistration](task/api/TaskRegistration.java) | 每次订阅和每次尝试分别使用独立凭据，按实例认领。过期、已处理或属于旧订阅的尝试不能结算新结果。 |
| `TaskExecuteService` / `ITaskExecuteService` | `execute(task)` 只调度一次阶段链，返回可取消的 `CompletableFuture`。替换执行器时无需操作订阅状态。 |
| `TaskRetryService` / `ITaskRetryService` | 两个 `shouldRetry` 重载根据结果或异常判断是否重试，不提交任务。 |
| [ITaskStageChain](task/api/ITaskStageChain.java) | 通过 `getTaskKey()`、`getTaskName()`、`getCurrentRetryCount()`、`getMaxRetries()` 读取执行信息，通过 `next()` 继续。每次尝试使用独立游标。 |
| `TaskStageScanner` | 从 `@TaskStage` 声明生成按命名空间分组、按优先级排序的不可变列表，重扫失败时继续使用旧列表。 |

任务的实际状态类位于 `task/state`：

| 状态 | 含义 |
|:---:|---|
| `TaskCreatedState` | 任务已创建，等待延迟结束或等待提交执行。 |
| `TaskSubmittedState` | 任务已经提交到执行线程。 |
| `TaskExecutedState` | callable 已执行完，等待直接完成、间接完成或重试判定。 |
| `TaskFinishedState` | 任务已从 `TaskService` 缓存中移除并完成。 |

## 2. 任务执行流程

1. 用 `TaskConfig` 声明任务体、任务名、阶段命名空间、重试和过期参数。
2. 调用 `ITaskService.subscribeWithFuture(...)` 或 `subscribe(...)`。订阅服务按标识原子登记，重复标识会被拒绝。
3. 首次延迟与重试间隔由 `taskExecutor` 计时，到期后由 `virtualExecutor` 执行单次尝试。零延迟直接提交，计时取消时从队列移除。拒绝提交会结束本次尝试。
4. 执行器从配置或已发布的阶段索引取得执行顺序。阶段通过 `next()` 进入下一阶段或任务体，结果按调用顺序反向返回。
5. 非空结果经类型检查后交给重试策略。任务体返回 `null` 时等待外部回执。在登记回调保存订阅凭据，每次发送前调用 `currentAttempt(subscription)` 取得单次凭据，把它交给该轮的回调。迟到的回调不得重新查询最新凭据。
6. 提前到达的失败回执等当前执行退出后再触发重试。同步完成的多次尝试依次提交，保留原订阅和执行上下文。重试策略自身抛错时直接结束原订阅。
7. 等待回执时过期可按异常策略重试。执行中过期、订阅取消或服务关闭会撤回定时提交并请求中断本次工作。执行器主动取消也直接结束订阅。提前到达的正常回执仅阻止尚未开始的任务，不中断正在收尾的工作。
8. 链尾通过 `finish()` 或 `finishStage()` 登记一次异常处理。默认处理器跳过正常取消，显式处理器仍能收到取消原因。订阅结束后可以在回调中复用标识，服务关闭后拒绝新登记。

### 跨线程交接

[TaskScope](task/TaskScope.java) 通过 `where(value)` 绑定只读标记，使用 `orElse(defaultValue)` 读取。每轮重试、结果读取和重试策略沿用首次提交的上下文。组合回调优先使用登记时显式绑定的分支，包括显式恢复的空快照。没有显式绑定时沿用阶段的创建分支。回调退出即恢复执行线程原有的标记。

对外部阶段先调用 [ScopedStage.from](task/result/ScopedStage.java)，再注册回调。只能传入回调或执行器时，用 [TaskContext.capture()](task/context/TaskContext.java) 在交接前保存快照。执行器仍由原所有者关闭。

```java
var context = TaskContext.capture();
var worker = context.executor(externalExecutor);
return ScopedStage.from(externalResult)
        .thenApplyAsync(this::decode, worker)
        .thenCompose(value -> files.submit(fileId, () -> write(value)));
```

外部库直接接收函数时可用 `context.consumer(handler)` 或 `context.biConsumer(handler)`，单个操作也可用 `TaskScope.capture(action)`。快照只传播本项目标记，禁止放入玩家、连接等活资源。访问实体或世界仍需通过 Folia 执行域服务。

### 串行队列的等待关系

[KeyedStageQueue](task/KeyedStageQueue.java) 按键串行，不同键可独立推进。提交后续工作不代表等待它。只有返回的阶段依赖该工作时才建立等待关系，跨不同键、队列实例及键类型同样有效。观察者取消不会提前放行下一项。关闭时取消排队项，已启动操作仍由执行方收尾。

- 在返回的阶段上继续使用 `thenApply`、`thenCompose`、异常恢复和双分支组合。组合函数异步返回新目标时再次检查。需要两边都完成的组合会检查所有必需分支，任一结果即可的组合允许独立候选完成。
- 闭合等待环的操作以 `IllegalStateException` 结束，直接形成回路的未启动项会被拒绝。无关的前项、仅提交而未等待的操作和后续新请求保留顺序。
- 队列结果转成 `CompletableFuture` 后，实例上的映射、`copy()`、异步组合、异常恢复和双输入操作仍能跟踪队列依赖。原生回调需要跨线程传递分支时仍应使用 `TaskContext`。第三方视图若在转换时交回原跟踪句柄，组合时复用同一次转换。
- 只交付观察权时用 `ScopedStage.readOnly(future)`。汇合多个必需输入用 `ScopedStage.allOf(a, b)`。JDK 静态聚合、`minimalCompletionStage()` 或外部库自行新建的结果可能丢失依赖。已知外部结果必须等待某个前驱时，返回 `ScopedStage.from(relay).dependsOn(required)`。第三方视图若通过 `toCompletableFuture()` 暴露队列句柄，声明时也能识别。这只声明关系，适配器仍负责实际转发结果。不要把可独立完成的候选声明为必需前驱。

### 取消与期限

| 所有权 | 处理方式 |
|---|---|
| 借用缓存、队列或多个调用方共享的工作 | 长期对外提供 `ScopedStage.readOnly(future)`。单次借用可用 `ScopedStage.observe(stage)`，取消时摘除本次转发回调，原操作仍由所有者管理。 |
| 一次操作独占多个句柄 | 用 `StageScope.track(stage)` 登记。绑定一个最终结果后，登记的工作均视为该结果的必需前驱。迟到的句柄仍会被撤回。 |
| 一个服务管理多个互相独立的工作 | 每个启用周期新建一个 `StageScope`，只调用 `track` 并在关闭时调用 `close()`。各工作互不等待。 |
| 转换一次性任务 | `TaskFuture.thenAcceptOwned(action)` 接管原任务。后续还会启动独占工作时用 `thenComposeOwned(scope, action)`，可以提前向相同的 `scope` 登记句柄。普通 `thenAccept` 和 `thenCompose` 允许多个分支独立观察。 |

第三方库只交付一个结果和独立的撤销方法时，使用 `ScopedStage.external`。下例中的 `write` 是已经发起的调用，`required` 是平台必须等待的阶段。前驱可以有多个，也可以省略。每次调用绑定独立的取消权。

```java
return ScopedStage.external(write.result(), timeout, write::cancel, required);
```

`timeout` 必须是正的 `Duration`。期限到达时本地结果以 `TimeoutException` 结束。取消或超时时，若原操作还未结束，会在登记上下文中调用一次非阻塞的撤销方法。自然完成和自然失败保留原结果。第三方内部不公开的依赖无法自动反查，必须由适配器如实声明。不要直接在共享结果上设置期限。

需要把多个独占句柄合并为一次操作时，可以用同一 `StageScope` 管理。以下示例中，`transport` 和 `receipt` 均属于同一次请求。

```java
var work = new StageScope();
work.track(transport);
var response = work.bind(receipt);
return ScopedStage.from(response.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS));
```

`bind` 交付的结果结束时自动关闭本组工作。调用方若自行关闭，即使外部任务拒绝取消，也会结束本地等待并摘除框架的转发回调。正常完成、取消和超时分别保留相应终态。中断依赖工作线程配合，已提交的事务、平台发送和服务端传送无法靠取消回滚。仍可能产生写入的串行操作必须等待实际写入结束，不能用观察者的超时放行下一次写入。

托管任务体在进入下一阶段前校验取消状态。扩展的长循环可在每批之间调用 `TaskScope.checkCancelled()`，在 `finally` 中释放已创建的资源。检查只作用于本次任务体，不随上下文快照传播到独立任务。

## 3. TaskConfig 主要参数

| 参数 | 默认值 | 说明 |
|:---:|:---:|---|
| `name` | 必填 | 任务名称，用于日志和排查。 |
| `callable` | 必填 | 实际执行逻辑，返回 `ITaskResult<T>`；返回 `null` 表示稍后间接提交结果。 |
| `delayDuration` | `Duration.ZERO` | 初次执行前延迟。 |
| `maxRetries` | `0` | 自动重试次数。 |
| `retryStrategy` | `ALWAYS_RETRY` | 重试触发策略。 |
| `retryInterval` | `Duration.ZERO` | 重试之间的等待时间。 |
| `taskStageNamespace` | `"default"` | 自动注入阶段链的 namespace。 |
| `taskStages` | `null` | 手动指定阶段链。非 `null` 时优先使用该列表。 |
| `expirationDuration` | `10` 分钟 | 任务最大存活时间，超时后会异常完成或重试。 |

## 4. Task API

| API | 说明 |
|---|---|
| `ITaskService.subscribeWithFuture(UUID, ITaskConfig<T>, Class<T>)` | 指定 key 注册任务并返回 `TaskFuture<ITaskResult<T>>`。 |
| `subscribeWithFuture(key, config, type, registered)` | 成功登记后、首次执行前在锁外调用 `registered`。回调抛错会释放本次登记。自定义 `ITaskService` 须实现此重载。 |
| `ITaskService.subscribeWithFuture(ITaskConfig<T>, Class<T>)` | 使用随机 key 注册任务。 |
| `ITaskService.subscribe(...)` | 注册任务并自动在 returned future 上调用 `finish()`，适合不关心结果的任务。 |
| `ITaskService.complete(UUID, ITaskResult<?>)` | 间接提交成功或失败结果。需要重试时返回 `false`。失败结果早于当前任务体返回时，本次执行结束后才安排下一次尝试。 |
| `ITaskService.completeExceptionally(UUID, Throwable)` | 间接提交异常；可能触发重试。 |
| `ITaskService.forceCompleteExceptionally(UUID, Throwable)` | 强制异常完成，不再重试。 |
| `currentAttempt(subscription)` | 返回本轮可用的单次凭据。未登记、已认领、结束或订阅不匹配时为空。重试时换新凭据。 |
| `complete(credential, result)` / `forceCompleteExceptionally(credential, failure)` | 单次凭据与超时竞争认领，前者按策略处理，后者直接结束。整次订阅凭据可用于撤回请求。仅凭 UUID 或订阅身份无法区分重试轮次。 |
| `TaskFuture.finish()` | 返回本次任务结果，默认将未处理的非取消异常交给 `ILogger#errorWithReport`。 |
| `TaskFuture.finish(Consumer<Throwable>)` | 自定义异常处理。 |
| `TaskFuture.finishStage()` | 登记默认异常处理，返回带上下文和等待关系的 `CompletionStage`。 |
| `TaskFuture.bind(scope)` | 把当前任务作为本次操作的最终结果，沿用原有分支和异常处理信息。 |
| `TaskFuture.unwrapException(Throwable)` | 解包 `CompletionException`、`ExecutionException`、`TaskRetryRuntimeException`、`TaskNoRetryRuntimeException`。 |

## 5. TaskStage API

| API | 说明 |
|---|---|
| `@TaskStage(value = "...", priority = n)` | 将类注册为任务阶段。`value` 是 namespace 列表，`priority` 越大越先进入。 |
| `ITaskStage.process(ITaskStageChain chain)` | 阶段处理方法。通常先做前置逻辑，再调用 `chain.next()`，最后做后置逻辑。 |
| `@SetTaskStage("namespace")` | 标注在 `MethodCallable` 对应方法上，强制该任务使用指定阶段 namespace。 |

```java
@TaskStage(value = "audit", priority = 100)
public class AuditStage implements ITaskStage {
    @Override
    public @Nullable ITaskResult<?> process(ITaskStageChain chain) throws Exception {
        // 只在当前执行线程内推进，保留等待外部完成的空结果。
        return chain.next();
    }
}
```

阶段可直接抛出受检异常，外层阶段可处理该异常。首次提交和重试共用任务调度入口。阶段列表准备失败和任务执行失败都走原订阅的异常完成路径。事件派发按命名空间绑定已发布的阶段列表，普通方法引用保留 `@SetTaskStage` 的阶段选择规则。

# 三. Timer 模块

[CacheCleanupTask](timer/CacheCleanupTask.java) 在 `TaskStageScanner` 发布完整快照后才登记[缓存清理任务](../cache/README.md#二-工作方式)。缓存模块只接收每轮清理时间。定时器使用 [生命周期契约](../framework/lifecycle/) 判断任务是否存活及是否暂停。

## 1. 定时器类型

| 类 | 触发规则 |
|:---:|---|
| `FixedRateTimer` | 每隔固定 `rate` 触发一次，不等待上一轮任务完成。可能并发执行。 |
| `FixedDelayTimer` | 上一轮任务完成后再等待固定 `delay`。保证同一个定时器不会并发执行。 |
| `SmartRateTimer` | 每隔固定 `rate` 尝试触发；若上一轮未完成则等待。保证单线程语义。 |
| `CronTimer` | 使用 Spring `CronExpression` 计算下一次触发时间，时间工具统一使用中国时区。 |

## 2. Timer API

| API | 说明 |
|---|---|
| `ITimerService.register(ITimer<?>)` | 注册自定义定时器。 |
| `registerByRate(...)` | 快速注册 fixed-rate 定时任务。 |
| `registerByDelay(...)` | 快速注册 fixed-delay 定时任务。 |
| `registerBySmartRate(...)` | 快速注册 smart-rate 定时任务。 |
| `registerByCron(...)` | 快速注册 Cron 定时任务。 |
| `ITimerTaskConfig.setTaskFutureChain(...)` | 配置每次任务返回后执行的 future 链。链尾由 timer 自动调用 `finish()`。 |
| `ITimerTaskConfig.setLivable(...)` | 设置生命周期；`isAlive()` 为 `false` 后定时器会被移除。 |
| `ITimerTaskConfig.setPausable(...)` | 设置暂停逻辑；`isPaused()` 为 `true` 时跳过本轮触发。 |

`TimerService.timerLoop()` 使用 `@Scheduled` 和单线程 `timerScheduler`。`tea-neko.timer.update-delay-ms` 控制上次检查结束至下次检查开始的间隔，默认 10 ms。相同实例只登记一次，检查中新增的定时器从下一轮生效。关闭后释放登记。

## 3. 使用示例

```java
timerService.registerBySmartRate(
        "refresh-cache",
        "default",
        () -> EmptyTaskResult.INSTANCE,
        Duration.ofSeconds(30),
        EmptyTaskResult.getResultType()
).setTaskFutureChain(future ->
        future.whenComplete((result, error) -> {
            // 每次定时任务完成后的处理
        })
);
```

# 四. 注意事项

| 场景 | 建议 |
|---|---|
| 不需要返回值 | 返回 `EmptyTaskResult.INSTANCE`，不要返回 `null`。 |
| 需要异步等待外部回调 | 任务体返回 `null`，按尝试凭据交付回执，按订阅凭据撤回整次请求。 |
| 需要统一错误日志 | 调用 `finish()` 或 `finishStage()`。 |
| 任务可中断 | callable 内部主动检查 `Thread.currentThread().isInterrupted()`，阻塞点要正确处理 `InterruptedException`。 |
| 数据库任务 | 优先使用 `database` 模块的 `DatabaseTaskConfig`，它已经接入事务、缓存任务和重试阶段。 |
