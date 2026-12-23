# Home 模块

`org.zexnocs.teaneko.mc.feature.home` 汇集已有 Home 业务的持久化服务、指令入口和补全逻辑。

## 文件导航

| 位置 | 职责 |
|---|---|
| [HomeService](HomeService.java) | 管理 Home 数据、同一玩家的写入队列、数量上限和名称缓存。 |
| [command/HomeCommand](command/HomeCommand.java) | 处理 Home 指令，组合位置快照、异步数据服务和 Folia 执行域。 |
| [command/completion/HomeNameCompletionProvider](command/completion/HomeNameCompletionProvider.java) | 从内存快照提供名称补全，管理登录预加载及监听器资源。 |
| [utils/HomeCommandUtils](utils/HomeCommandUtils.java) | 规范化并校验 Home 名称。 |

预登录监听器仅接收本轮事件。注册失败、监听注销或清空缓存时，先前提交的预加载结果随之失效。名称补全只读内存，缓存未就绪时仍提供默认名称。

Home 专有规则由本模块维护。通用指令机制见 [指令扩展](../../core/command/README.md)，平台依赖边界见 [项目结构与扩展边界](../../../../../../../../../docs/architecture.md)。返回 [业务扩展模块](../README.md)。
