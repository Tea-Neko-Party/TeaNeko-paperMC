# TeaNeko MC 指令扩展

本目录是 Core 指令系统到 Folia 26.2 的平台适配层。指令 Bean 仍复用 `org.zexnocs.teaneko.core.command` 的扫描、权限、作用域、事件和参数绑定能力。

## 注册条件

Minecraft 根指令必须同时声明：

- Core `@Command`。
- `@TeaNekoMCCommand`。
- `supportedClients = FoliaCommandClient.class`。
- 至少一个返回 `CompletionStage<?>` 的 `@DefaultCommand` 或 `@SubCommand` 方法。

`processResources`、`shadowJar`、`build` 和 `runFolia` 会自动运行 `generatePluginYml`。生成文件位于 `build/generated/resources/pluginYml/plugin.yml`，无需手工维护。

## 最小示例

```java
@Command(
        value = "/example",
        scope = CommandScope.ALL,
        permission = CommandPermission.ALL,
        supportedClients = FoliaCommandClient.class
)
@TeaNekoMCCommand(
        description = "示例指令。",
        permission = "teaneko.example.use"
)
public final class ExampleCommand {
    @DefaultCommand
    public CompletionStage<Void> execute(
            CommandData<FoliaCommandContext> commandData) {
        return commandData.getRawData().actor().sendMessage("执行成功。");
    }
}
```

扫描阶段会拒绝返回 `void` 或其他同步类型的方法。权限拒绝、参数错误、事件取消、正常执行和异常执行都通过独立完成阶段结束。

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

业务候选实现 `command/completion/interfaces` 中的 `IFoliaCommandCompletionProvider`：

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

特殊参数类型实现 `IFoliaCommandArgumentTypeHandler<T>`，同时提供解析和默认补全。实现类放在 `command/completion/handler`，并注册为 Spring Bean。补全服务与扩展点的抽象接口统一放在 `command/completion/interfaces`，Core 通用接口仍放在 Core 包中。

补全运行时按职责分为编排服务、定义编译器、提供器注册表和候选解析器。指令注册阶段构造完整定义并原子发布，Tab 回调只读取不可变快照。

## Folia 约束

- 指令入口立即构造 `FoliaCommandContext`，异步链中不携带 Bukkit 活对象。
- 玩家参数使用 `FoliaOnlinePlayerRef` 或 `FoliaKnownPlayerRef`。
- Bukkit 操作统一通过 `FoliaExecutionService` 进入 Global、Entity 或 Region 执行域。
- Tab 补全只访问不可变内存快照，不访问数据库或文件。
- 不调用 `Bukkit.getScheduler()`、同步 `teleport`、`join()` 或阻塞 `get()`。
- 新补全提供器和类型处理器必须位于 `TeaNekoCoreInjection` 配置的 Spring 扫描包中。

旧的 `IPaperCommandTabCompleter`、`IPaperCommandCompletionProvider` 和 `IPaperCommandArgumentTypeHandler` 已移除，不提供兼容回退链。
