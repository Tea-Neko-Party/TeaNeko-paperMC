# 收件上下文

[ITeaNekoReceivedMessage](api/ITeaNekoReceivedMessage.java) 扩展 [ITeaNekoMessageData](../message/api/ITeaNekoMessageData.java)，为一条消息关联来源客户端。平台适配器可以实现该接口，或使用 [TeaNekoReceivedMessage](TeaNekoReceivedMessage.java) 的构建器。历史查询、已保存数据、引用和提及只需要通用消息字段。

## 适配器接入

```java
var message = TeaNekoReceivedMessage.builder()
        .time(time)
        .messageId(messageId)
        .messages(parts)
        .messageType(type)
        .scopeId(scopeId)
        .userData(user)
        .client(client)
        .build();
return new TeaNekoMessageReceiveEvent<>(message);
```

在 `IClient.handle` 中返回事件，由调用方或 `AbstractWebsocketClient._handle` 推送。监听全部平台使用 [TeaNekoMessageReceiveEvent<?>](TeaNekoMessageReceiveEvent.java)。只处理特定平台时声明并监听对应的事件子类，事件分发按运行时类匹配，泛型实参无法区分平台。

## 回复与转发

| 用途 | 收件上下文入口 |
|---|---|
| 普通回复 | `message.getMessageSender().addReplyTextMessage(text)` |
| 提及并回复 | `message.getMessageSender().addAtReplyTextMessage(text)` |
| 转发 | `message.getForwardMessageSender().addBotText(text)` |
| 选择发送环境 | `getMessageSender(token)` 或 `getForwardMessageSender(token)` |

无参数入口沿用客户端工具箱的默认选择。可以用 `return message.getMessageSender().sendReplyMessage(text)` 直接返回指令回复阶段。需要平台回执时改用构建器的 `sendWithFuture().finishStage()`，可在返回阶段继续组合。处理历史消息时可以把通用数据交给目标客户端的 `IMessageSenderTools.getEasyBuilder(data)` 或 `getForwardBuilder(data)`。

参见[收件与指令测试](../../../../../../../test/java/org/zexnocs/teaneko/app/inbound/ReceivedMessageTest.java)及[发送模块](../sender/README.md)。
