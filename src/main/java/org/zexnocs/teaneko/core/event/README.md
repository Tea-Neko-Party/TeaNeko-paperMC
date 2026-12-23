# 一. Event 结构介绍

`event` 是 TeaNeko Core 的事件分发模块。它使用 `actuator` 提交事件处理任务，使用扫描器发现事件类型和事件监听器，并支持取消、优先级、异步监听器和事件链。

| 区域 | 作用 |
|:---:|---|
| `interfaces` | 事件、事件服务和泛型类型服务接口。 |
| `core` | `@Event`、`@EventListener`、`@EventHandler` 和对应扫描器。 |
| `AbstractEvent` | 快速实现事件的抽象基类。 |
| `EventService` | 事件推送和监听器调度实现。 |
| `EventGeneralizedTypeService` | 解析并缓存 `IEvent<T>` 的泛型实际类型。 |

# 二. 事件模型

| 类或接口 | 作用 |
|---|---|
| `IEvent<T>` | 事件接口，提供 data、取消状态、通知前后钩子和下一事件。 |
| `AbstractEvent<T>` | 默认实现 data 和取消逻辑，提供 `_beforeNotify()`、`_afterNotify()`、`_getNextEvent()` 默认空实现。 |
| `@Event(value, namespace)` | 标记事件类。`value` 可被 `EventScanner` 注册为 key；`namespace` 用于事件处理任务阶段链。 |
| `@EventListener` | 标记监听器 Bean。 |
| `@EventHandler(async, priority, ignoreCancelled, taskChainNamespace)` | 标记监听方法。 |
| `EventScanner` | 同一轮发布事件名索引和任务命名空间，重复的非空标识导致本轮失败。 |
| `EventHandlerScanner` | 读取监听器目标类的声明，调用仍经过 Spring Bean。按事件继承链合并每层直接声明的处理器，并按优先级排序。 |
| `IEventService` / `EventService` | 推送事件，返回或自动处理 `TaskFuture`。 |

# 三. 执行流程

```markdown
1. 调用 eventService.pushEventWithFuture(event) 或 pushEvent(event)。
2. EventService 从索引读取事件命名空间，未指定时使用 event-process-default。
3. 事件处理和异步监听器按命名空间绑定已发布的阶段列表，再提交到 TaskService。
4. 处理线程调用 event._beforeNotify()。
5. EventHandlerScanner 返回当前事件类的监听器列表，包括父类事件监听器。
6. 同步监听器按 priority 从大到小执行。
7. 异步监听器使用独立任务，默认阶段为 event-listener-default。原事件只负责提交，不等待异步处理结束。
8. 若事件被取消，默认跳过不允许 ignoreCancelled 的监听器，并停止后续事件链。
9. 调用 event._afterNotify()。
10. 如果 event._getNextEvent() 返回非空值，在当前任务继续处理后继。每条分支含首个事件最多 10 层。
```

同一分支包括后继事件、监听器内发起的事件，以及经过[托管任务](../actuator/README.md)转发的事件。回传已出现的事件实例或进入第 11 层时，派发任务以 `IllegalStateException` 结束。后继在当前任务中报告，另行推送的事件在自己的 `TaskFuture` 中报告。不同分支可使用同类新实例，独立根请求可再次使用原实例。

分支按对象身份判断，路径只保存弱引用。任务与队列保存提交时的标记。第三方回调在交出控制权前通过 `TaskContext.capture()` 包装，外部阶段通过 `ScopedStage.from(stage)` 接入后再组合。回调仍在原分支中检查重入，线程复用处理的下一个独立请求不继承该路径。参见[跨线程交接](../actuator/README.md#跨线程交接)。

# 四. 主要 API

| API | 说明 |
|---|---|
| `IEventService.pushEventWithFuture(IEvent<?>)` | 推送事件并返回 `TaskFuture<ITaskResult<Void>>`，调用方应在链尾 `finish()`。 |
| `IEventService.pushEvent(IEvent<?>)` | 推送事件并自动 `finish()`，适合不关心结果的场景。 |
| `IEvent.isCancelled()` / `setCancelled(boolean)` | 事件取消控制。 |
| `IEvent.getAndSetCancelled(boolean)` | 原子读写取消状态。 |
| `IEvent._beforeNotify()` | 通知监听器前的钩子。 |
| `IEvent._afterNotify()` | 通知监听器后的钩子。 |
| `IEvent._getNextEvent()` | 返回下一个事件，形成事件链。 |
| `EventHandlerScanner.getEventHandlerList(...)` | 获取指定事件类的监听器列表。 |
| `EventGeneralizedTypeService.getGeneralizedActualType(...)` | 获取 `IEvent<T>` 的 `T` 类型。 |

# 五. 使用示例

```java
@Event(value = "user-login", namespace = "audit")
public class UserLoginEvent extends AbstractEvent<User> {
    public UserLoginEvent(User data) {
        super(data);
    }
}

@EventListener
public class UserEventListener {
    @EventHandler(priority = 100)
    public void onLogin(UserLoginEvent event) {
        // handle
    }

    @EventHandler(async = true, taskChainNamespace = "async-audit")
    public void audit(UserLoginEvent event) {
        // async handle
    }
}
```

# 六. 注意事项

| 场景 | 说明 |
|---|---|
| 异步监听器取消 | 异步监听器启动后，后续取消不保证能影响已经提交的异步任务。 |
| 任务撤销 | 在进入下一监听器、通知后处理及后继事件前检查当前任务是否仍有效。外部代码清除线程中断也不会恢复已经撤销的任务。事件本身的取消仍受 `ignoreCancelled` 约定控制。 |
| 监听方法签名 | 使用 `public void method(SomeEvent event)`。扫描器跳过编译器生成的桥接和合成方法，泛型实现只登记一次。 |
| 优先级 | 同步监听器按 `priority` 降序执行；异步监听器虽然会先被提交，但并发顺序不保证。 |
| 父类事件 | 子类事件会继承父类事件的监听器。 |
| 异常 | 任一同步监听器异常会中断当前事件处理，并通过事件处理任务的 `TaskFuture` 暴露。 |
