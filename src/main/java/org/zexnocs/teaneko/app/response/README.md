# 响应登记与解码

平台将响应解析为 [ResponseData](ResponseData.java)，通过 [ResponseEvent](ResponseEvent.java) 投递。`success` 表示平台处理结果，`echo` 为收到的本轮协议标识，`rawData` 是原始数据行列表。单条记录也使用列表承载。

## 登记生命周期

| 标识 | 作用 | 有效期 |
|---|---|---|
| [ResponseRegistration](api/ResponseRegistration.java) 的 `echo()` | 在本机拒绝同一标识的并发请求。冲突抛出 `ResponseEchoDuplicateException` | 一次请求，含多次重试 |
| 订阅凭据 | 按实例撤回整次任务，避免误伤复用同一 UUID 的新订阅 | 成功订阅到结束 |
| 单次 [TaskRegistration](../../core/actuator/task/api/TaskRegistration.java) | 把本轮回执的最终提交与超时处理关联起来，只允许一方认领 | 每轮尝试 |
| 发给平台的 `echo` | 每次实际投递生成新的 UUID 字符串。仅接收此值，平台需要原样返回 | 本轮首份回执、重发或撤回之前 |

- 标准发送使用 [IResponseService.dispatch](interfaces/IResponseService.java)。投递函数的参数是协议 `echo`，返回值是实际投递任务。见[发送适配器](../sender/README.md#平台适配器)。请求接管本次投递的取消权，并在收到投递句柄时检查是否反过来等待响应所在的队列。事件、实际写入和回执属于同一尝试。标准写入沿用五分钟等待上限，适配器可声明更短的协议期限。共享传输仅交付独立观察阶段，见[取消与期限](../../core/actuator/README.md#取消与期限)。
- 自管投递使用 `register(registration, task)`。在任务体每轮实际发送前用同一个登记实例调用一次 `beginAttempt(registration)`，将返回值传给协议编码器。不要在登记前或重试计时期间复用旧值。任务体返回 `null` 等待回执。
- 收到首帧后立即移除本轮外部索引，按请求的原上下文解码。提交前复核登记、尝试和凭据。即使旧帧在超时前已开始解码，迟到结果和异常也不能结束新尝试。
- 用本次原登记实例调用 `abort`。调用方取消、设置的超时到达或服务关闭时，释放本地标识和本轮协议标识，并撤回未完成或迟到的投递句柄。关闭后拒绝新登记。独立请求创建新登记，即使字段相同。
- 未投递、未知、重复、缺失和过期标识均不解码。无需永久保留已结束请求的历史标识。

## 解码与重试

| 情形 | 结果 |
|---|---|
| 未指定类型、类型为 `Void` 或没有数据行 | 保留成功状态，返回空列表 |
| 正常数据行 | 使用登记的映射器转换为 `List<R>`，缺省使用启用 `ACCEPT_SINGLE_VALUE_AS_ARRAY` 的 `JsonMapper` |
| 标准投递期间收到回执 | 每轮仅采纳第一份，事件通知与实际写入都成功后才提交。写入失败、写入超时或事件取消直接结束等待 |
| 平台返回失败状态 | 任务服务按重试预算执行，上一轮投递退出前不开始下一轮 |
| 过期后投递仍未结束 | 后续尝试发现旧投递未退出时停止重试，撤回原句柄，避免并行重发 |
| 读取或类型转换异常 | 终止所属尝试并传播异常，旧尝试的迟到解码不影响新的投递 |

## 平台响应接口

| API | 说明 |
|---|---|
| `IMessageSendResponseData.getMessageId()` | 获取发送成功后的平台消息 ID。 |
| `IPlatformUserResponseData.getPlatformUserId()` | 获取平台用户唯一 ID。 |
| `IPlatformUserResponseData.getLevel()` | 获取平台用户等级。 |
| `IPlatformUserResponseData.getNickname()` | 获取平台用户昵称。 |
| `IGroupMemberResponseData` getter | 获取群成员昵称、用户 ID、群名片、入群时间、最后发言时间、等级、头衔和角色。 |
