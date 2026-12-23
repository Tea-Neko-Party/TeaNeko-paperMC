# 一. Message 模块结构介绍

`message` 保存可独立处理的消息数据。平台适配器把通用字段和发送者转换成这里的模型，需要接收事件或回复时组合成[收件上下文](../inbound/README.md)。

| 类或接口 | 作用 |
|:---:|---|
| `ITeaNekoMessageData` / `TeaNekoMessageData` | 一条消息的完整数据，包含时间、消息 ID、scope ID、内容列表、消息类型和发送者。 |
| `ITeaNekoUserData` / `TeaNekoUserData` | 发送者元数据，包含 TeaNeko UUID、平台用户 ID、昵称、群角色和群 ID。 |
| `ITeaNekoContent` / `TeaNekoContent` | 单个消息段，包含 `type` 和 `contentPart`。 |
| `ITeaNekoContentPart` | 消息段的实际内容，提供命令参数转换和原始文本转换。 |
| `ITeaNekoContentListBuilder` / `DefaultTeaNekoContentListBuilder` | 构造 `List<ITeaNekoContent>` 的一次性 builder。 |
| `@TeaNekoContentPart` | 标记内容片段实现类，供 `ContentPartScanner` 注册。 |
| `ContentPartScanner` | 扫描内容片段类型，维护 `contentType -> contentPartClass` 映射。 |
| `TeaNekoMessageType` | 消息类型枚举：`PRIVATE`、`GROUP`、`PRIVATE_TEMP`、`OTHER`。 |

# 二. 消息模型

| 字段 | 来源 | 说明 |
|---|---|---|
| `time` | `ITeaNekoMessageData` | 消息发送时间。 |
| `scopeId` | `ITeaNekoMessageData` | 命令、配置、权限使用的作用域 ID。 |
| `messageId` | `ITeaNekoMessageData` | 平台消息唯一 ID。 |
| `messages` | `ITeaNekoMessageData` | 消息段列表。 |
| `messageType` | `ITeaNekoMessageData` | 私聊、群聊、群临时会话或其他。 |
| `userData` | `ITeaNekoMessageData` | 发送者信息。 |

# 三. 内容片段

默认内容片段使用 [TeaNekoContentPart.PREFIX](api/TeaNekoContentPart.java) 定义的 `TeaNeko-` 注册前缀。`TeaNekoContent.PREFIX` 保留同一值。

| 类型 | 实现类 | 注册 key | 主要字段 | 命令参数行为 |
|:---:|---|---|---|---|
| text | `TextTeaNekoContentPart` | `TeaNeko-text` | `text` | 按连续空格拆分，空文本返回空数组。 |
| image | `ImageTeaNekoContentPart` | `TeaNeko-image` | `url` / `file` | 返回图片 URL 或 file。 |
| at | `AtTeaNekoContentPart` | `TeaNeko-at` | `id`、`name` | 返回被 at 用户 ID。 |
| reply | `ReplyTeaNekoContentPart` | `TeaNeko-reply` | `id` | 默认不参与命令解析。 |
| node | `NodeTeaNekoContentPart` | `TeaNeko-node` | `userId`、`nickname`、`content` | 默认不参与命令解析，raw string 会拼接子内容。 |
| fallback | `DefaultTeaNekoContentPart` | 无注解 | `dataMap` | 找不到合适类型时承载原始 map，不参与命令解析。 |

# 四. Builder API

| API | 说明 |
|---|---|
| `DefaultTeaNekoContentListBuilder.builder()` | 创建一个默认消息列表 builder。 |
| `build()` | 返回内部消息列表。该 builder 是一次性的。 |
| `addContent(ITeaNekoContent)` | 添加已构造好的消息段；如果是文本，会走文本合并逻辑。 |
| `addContents(List<ITeaNekoContent>)` | 批量添加消息段。 |
| `addText(String)` | 添加文本。相邻文本会合并成一个 `TextTeaNekoContentPart`。 |
| `addImage(String)` | 添加图片，支持 `file://`、`http(s)://`、`base64://` 等由平台实现支持的格式。 |
| `addAt(String)` | 添加 at 消息。 |
| `addReply(String)` | 添加 reply 消息。 |

自定义片段需在 `toCommandArgs()` 中明确是否参与指令解析。片段通过 `@TeaNekoContentPart` 注册，空标识或重复标识会阻止发布新索引。
