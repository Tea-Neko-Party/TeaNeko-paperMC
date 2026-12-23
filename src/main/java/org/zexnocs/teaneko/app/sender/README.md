# 消息发送

[ISendData<R>](api/ISendData.java) 描述请求，`R` 是响应列表中的元素类型。[ISendTransport](api/ISendTransport.java) 只负责投递请求。[IClient](../client/api/IClient.java) 实现该契约，默认将请求序列化一次并传给 `send(String)`。平台也可覆盖结构化发送入口，或在单向通道中直接实现 `ISendTransport<ISendData<?>>`。

## 从提交到完成

1. 通过 [ISenderService](interfaces/ISenderService.java) 的 `send(data, delay, maxRetryCount, retryDelay)` 创建标准 [SentEvent](api/SentEvent.java)，或通过事件重载提交自定义事件。[AbstractSender](AbstractSender.java) 为业务发送器提供两个重载的默认委托。
2. [SenderService](SenderService.java) 为每次请求创建任务 UUID，通过[响应服务](../response/README.md)登记本地请求标识、映射器和响应类型。占用标识后才允许提交事件。
3. 每轮实际投递时，响应服务为该轮分配独立的协议 `echo`。标准事件获得 `taskKey`，同步监听结束且事件未取消时，将绑定本轮 `echo` 的视图交给通道的 `sendAsync`。通道可以稍后序列化这个视图。
4. 投递成功并收到首份回执后得到 `ITaskResult<List<R>>`。失败回执按指定次数与间隔重试，每次尝试等待 5 分钟。提前回执不能掩盖随后的投递失败。取消、投递异常或解码失败都会结束等待。

使用 `sendWithFuture(...).finishStage()` 继续组合，或在 `finish()` 结果上直接取消或设置期限。普通和转发构建器的 `send()` 会把撤回传给本次回执等待。标准发送同时撤销未结束的事件任务和实际写入。取消后才交回的写入句柄也会立即收到撤销请求。已经交给平台的消息可能仍会送达。只提交时，`ISender.send(...)` 登记默认异常处理。

## 平台适配器

[AbstractJsonSendData](AbstractJsonSendData.java) 为原请求生成稳定的本地 UUID，编码时只在本次序列化范围内使用传入的 `echo`。自定义 [ISendData](api/ISendData.java) 需要实现 `toSendString(String echo)`，把参数原样写入协议，保持原对象不变。通道、映射器和响应类型不参与序列化。

同步通道保留 `send(data)` 和现有 lambda 用法。默认的 `sendAsync(data)` 在同步投递返回后完成。异步通道覆盖 `sendAsync`，返回覆盖实际写入的阶段。通道接收 `ISendData<?>` 视图，延迟序列化时保留该视图，平台原样返回本轮 `echo`。

若平台提供独立写入结果与取消方法，按实际协议声明期限和必需前驱。以下示例中，`transport`、`timeout` 和 `ready` 由适配器提供。只有写入确实需要等到 `ready` 时才传入它。

```java
@Override
public CompletionStage<Void> sendAsync(ISendData<?> data) {
    var write = transport.write(data.toSendString());
    return ScopedStage.external(write.result(), timeout, write::cancel, ready);
}
```

标准事件已完成交接。自定义发送事件在 `_afterNotify()` 中调用 [SendAttempt.deliver(getData())](api/SendAttempt.java)，每轮交付一次写入。上下文只保留两个标识和交接对象的弱引用。直接发布且没有托管结果的事件沿用同步通道。自行管理投递的适配器可通过 `SendAttempt.payload` 取得协议视图，再向 `IResponseService.dispatch` 交付实际投递任务。借用共享结果时只交付独立的[观察句柄](../../core/actuator/README.md#取消与期限)。

## 发送构建器接口

[IMessageSenderBuilder](api/sender_box/IMessageSenderBuilder.java) 统一延迟、重试、失败记录和提交方式。普通消息和转发构建器都保留链式设置的具体类型。`send()` 返回 `CompletionStage<Void>`，用于将投递结果接入指令。需要平台消息标识时只调用一次 `sendWithFuture()`，不要对同一个构建器再次提交。

| 接口 | 作用 |
|:---:|---|
| `IEasyMessageSenderBuilder` | 一次性构建文本、图片、提及和引用。快捷发送方法同样返回完成阶段。 |
| `IForwardMessageSenderBuilder` | 构造机器人节点、用户节点、外显文本和摘要。适配器的 `sendByPart(int)` 需要返回所有分段的完成阶段，并传播发送失败。 |
| `IGetMessageSender` | 按 ID 查询通用消息数据，查询结果无需关联客户端。 |
| `IGetGroupMemberInfoSender` | 获取单个群成员信息。 |
| `IGetGroupMemberListSender` | 获取群成员列表。 |
| `IPlatformUserGetSender` | 获取平台用户信息。 |
