# TeaNeko MC 指令扩展

本目录是 Core 指令系统到 Folia 26.3 的平台适配层。指令 Bean 仍复用 `org.zexnocs.teaneko.core.command` 的扫描、权限、作用域、事件和参数绑定能力。

通用参数使用 [CommandData](../../../core/command/api/CommandData.java)。[平台 API](api/) 提供 `FoliaCommandClient`、`FoliaCommandActor`、`FoliaCommandContext` 及平台注解，指令和补全都读取这些快照。

## 注册条件

Minecraft 根指令必须同时声明：

- Core `@Command`。
- `@TeaNekoMCCommand`。
- `supportedClients = FoliaCommandClient.class`。
- 至少一个返回 `CompletionStage<?>` 的 `@DefaultCommand` 或 `@SubCommand` 方法。

`processResources`、`shadowJar`、`build` 和 `runFolia` 会自动运行 `generatePluginYml`。生成文件位于 `build/generated/resources/pluginYml/plugin.yml`，无需手工维护。

[FoliaCommandService](FoliaCommandService.java) 管理绑定与回滚。适配器只依赖 [IFoliaCommandDispatcher](interfaces/IFoliaCommandDispatcher.java) 的活动状态和分发能力。每轮注册创建独立的分发实例。关闭后旧适配器停止执行、补全和反馈，正在登记或迟到的分发结果也不能转入下一轮。

## 指令文案

在 [commands.json](../../../../../../../resources/i18n/zh_cn/commands.json) 维护插件简介、指令说明、用法、权限说明和指令反馈。注解用 `i18n:commands:文案键` 引用说明或用法。主名称、别名、权限节点、默认授权、参数类型与点击动作仍由代码指定。

构建时生成器只读取内置语言表。服主可以在 `plugins/TeaNekoMC/i18n/zh_cn/` 下放置同名 JSON，按键局部覆盖，重启插件后生效。覆盖须保留原有具名参数，可调整参数顺序。以 `commands.json` 中的版本提示为例，`{"command.teaneko.ready":"核心已就绪，版本 {version}。"}` 只改变显示文字。

注册时 [FoliaCommandText](api/FoliaCommandText.java) 在绑定前解析指令和权限说明，指令执行与 Tab 补全只使用该轮内存快照。用 `context.reply(key)` 或 `context.reply(key, Map.of("version", context.pluginVersion()))` 发送完整提示。参数错误需要显示顶级用法时调用 `context.sendUsage()`，用法缺省时保留实际调用的别名。注册失败和关闭时会恢复本次接管的帮助、权限说明及拒绝提示。

业务提示按功能独立维护。家名称、数量与坐标见 [home.json](../../../../../../../resources/i18n/zh_cn/home.json)，落点和冷却见 [rtp.json](../../../../../../../resources/i18n/zh_cn/rtp.json)，传送方向、有效期、双方反馈和按钮文字见 [tpa.json](../../../../../../../resources/i18n/zh_cn/tpa.json)。聊天卡片中的颜色、请求编号及接受和拒绝动作由 [TpaService](../../feature/tpa/TpaService.java) 生成，标签和悬停说明按纯文本显示。

## 最小示例

为新指令在 `commands.json` 添加以下条目。

```json
{
  "command.example.description": "显示指令示例。",
  "command.example.usage": "/example",
  "command.example.permission": "允许查看指令示例。",
  "command.example.success": "执行成功。"
}
```

```java
@Command(
        value = "/example",
        scope = CommandScope.ALL,
        permission = CommandPermission.ALL,
        supportedClients = FoliaCommandClient.class
)
@TeaNekoMCCommand(
        description = "i18n:commands:command.example.description",
        usage = "i18n:commands:command.example.usage",
        permission = "teaneko.example.use",
        permissionDescription = "i18n:commands:command.example.permission"
)
public final class ExampleCommand {
    @DefaultCommand
    public CompletionStage<Void> execute(
            CommandData<FoliaCommandContext> commandData) {
        return commandData.getRawData().reply("command.example.success");
    }
}
```

扫描阶段会拒绝返回 `void` 或其他同步类型的方法。权限拒绝、参数错误、事件取消、正常执行和异常执行都通过独立完成阶段结束。

若指令打开的菜单有独立动作权限，可通过 `@TeaNekoMCCommand.actions` 声明 `@TeaNekoMCCommand.ActionPermission`。构建时自动写入 `plugin.yml`，默认授予 OP。动作回调执行前仍须检查玩家当前权限。示例见[模型预览指令](../../feature/itembrowser/command/FoliaItemBrowserCommand.java)。

指令分发、执行通知、方法返回值和取消反馈共用本次调用的终止条件。注销或超时时，尚在登记的反馈也会撤回。指令方法交付本次独占操作，借用共享结果时请返回 [ScopedStage.readOnly](../../../core/actuator/task/result/ScopedStage.java) 视图。

## 参数补全

静态候选：

```java
@SubCommand("limit")
public CompletionStage<Void> setLimit(
        CommandData<FoliaCommandContext> data,
        @CommandComplete({"0", "1", "3", "5", "10"}) int limit) {
    return CompletableFuture.completedFuture(null);
}
```

业务候选实现 [IFoliaCommandCompletionProvider](completion/api/IFoliaCommandCompletionProvider.java)，参数使用同包的 `FoliaCommandCompletionContext`。

```java
@Component
public final class RegionCompletionProvider
        implements IFoliaCommandCompletionProvider {
    @Override
    public Collection<String> complete(FoliaCommandCompletionContext context) {
        return List.of("spawn", "market");
    }
}
```

特殊参数类型实现 `IFoliaCommandArgumentTypeHandler<T>`，同时提供解析和默认补全。实现类放在 `command/completion/handler`，并注册为 Spring Bean。扩展接口与 `@CommandComplete` 位于 [completion/api](completion/api/)。[completion/interfaces](completion/interfaces/) 负责服务协作，注册时生成的只读定义位于 [completion/model](completion/model/)。

`FoliaCommandService` 遍历 Core 发布的指令清单，按目标类读取平台声明。补全编译器复用执行时的 `CommandArgumentPlan`，提前解析参数位置、类型候选与提供器。Tab 回调只读取已发布的定义和当前权限，动态候选由提供器从内存取得。

[补全编译器](completion/FoliaCommandCompletionDefinitionCompiler.java)在注册指令时显式初始化提供器。单独使用[提供器注册表](completion/interfaces/IFoliaCommandCompletionProviderRegistry.java)时，先调用 `initialize()`，再用 `resolve` 查询已发布的快照。清理后需重新初始化。扫描或编译期间调用 `clear()` 会撤销未完成的发布，查询不会触发 Spring 扫描。

指令用 `context.reply` 发送文案，业务已完成格式化的反馈用 `FoliaCommandActor.sendMessage` 接入指令返回的完成阶段。玩家通过安全引用回复。非玩家的回复句柄由适配器借用，执行域服务按控制台、实体或命令方块选择调度方式。指令与反馈结束或插件关闭后，旧句柄不能继续发送消息。示例见 [状态指令](../../feature/status/command/TeaNekoStatusCommand.java)。

业务操作返回反馈文字时，可使用 `actor.replyAfter(operation)`。指令被取消时会撤回它独占的操作及未发送的反馈。涉及其他玩家的指令请使用目录发布的连接引用，示例见[传送请求指令](../../feature/tpa/command/TpaCommand.java)。

[FoliaCommandUtils.commandButton](utils/FoliaCommandUtils.java) 用文字、颜色、带斜杠的指令和悬停说明生成 Adventure 组件。由业务在接收玩家的实体域发送。指令由玩家点击执行，仍经过指令权限与参数校验。一次性确认应携带待处理请求的标识，避免旧消息处理新请求，见[传送请求服务](../../feature/tpa/TpaService.java)。

## Folia 约束

- 指令入口立即构造 `FoliaCommandContext`，异步链中不携带 Bukkit 活对象。
- 玩家参数使用 `FoliaOnlinePlayerRef` 或 `FoliaKnownPlayerRef`。
- Bukkit 操作统一通过 `FoliaExecutionService` 进入 Global、Entity 或 Region 执行域。
- Tab 补全只访问不可变内存快照，不访问数据库或文件。
- 不调用 `Bukkit.getScheduler()`、同步 `teleport`、`join()` 或阻塞 `get()`。
- 新补全提供器和类型处理器必须位于 `TeaNekoAppApplication.ROOT_SCAN_PACKAGE` 覆盖的 Spring 扫描包中。

旧的 `IPaperCommandTabCompleter`、`IPaperCommandCompletionProvider` 和 `IPaperCommandArgumentTypeHandler` 已移除，不提供兼容回退链。
