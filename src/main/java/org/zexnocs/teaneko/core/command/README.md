# 一. Command 结构介绍

`command` 是通用命令分发模块，用于把不同客户端输入转换成 `CommandData`，再通过注解扫描、权限校验、作用域校验和异步执行完成命令调用。

| 区域 | 作用 |
|:---:|---|
| [api](api/) | 指令注解、权限和作用域，以及 [CommandData](api/CommandData.java) 和 [ICommandClient](api/ICommandClient.java)。 |
| [metadata](metadata/) | 在注册时构造的指令索引条目和参数声明，供执行与补全共用。 |
| `interfaces` | 分发器、转换器、执行器、参数处理器、权限管理器、作用域管理器、错误处理器等接口。 |
| `event` | 命令分发事件和命令执行事件。 |
| `easydata` | 命令模块使用的 EasyData 存储表。 |
| `exception` | 参数类型不匹配等异常。 |

# 二. 注册与执行

1. 初始化或显式重扫时，[CommandScanner](CommandScanner.java) 校验名称、别名、默认方法和异步返回类型，将指令清单、前缀索引与预编译正则一起发布。
2. 每个 [CommandMapData](metadata/CommandMapData.java) 按方法保存 [CommandArgumentPlan](metadata/CommandArgumentPlan.java)。同一方法的多个别名共用参数位置、默认文本、列表元素类型、枚举值和上下文约束。
3. 客户端把输入转换成 `CommandData<T>`，提交到 `ICommandDispatcher.dispatch`。同步监听器可取消[分发事件](event/CommandDispatchEvent.java)或替换反馈和帮助处理器。未取消时分发器读取一次索引，先匹配前缀，未命中时再匹配正则。
4. 前缀模式可路由帮助和子指令。两种模式共用默认方法的参数绑定、客户端类型、作用域和权限检查。执行事件在当前受控异步线程调用方法，返回的完成阶段衔接到分发结果。

同步监听器取消分发后可用 `setCompletionStage` 交回自己的异步反馈。未取消时由事件回调继续匹配一次。普通指令调用方使用容器中的 `ICommandDispatcher.dispatch`，返回的阶段包含取消、错误反馈或真实执行结果。

初始化失败时查询会明确报告未就绪。别名冲突、错误的正则表达式、正则默认方法带有位置参数或无效返回类型会阻止本轮索引替换，上一次完整结果继续可用。

## 权限包与作用域

[权限管理器](CommandPermissionManager.java) 和 [作用域管理器](CommandScopeManager.java) 在构造时绑定当前 Spring 上下文的数据库服务。业务指令通过管理器提交变更，等待返回阶段完成。显式禁止优先于许可，撤销额外许可后仍按原声明判断。

| 数据 | 命名空间 | 目标 | 键 |
|---|---|---|---|
| 权限包 | `command.permission.enable` / `command.permission.disable` | 权限包标识 | `作用域@用户` |
| 作用域 | `command.scope.enable` / `command.scope.disable` | 指令标识 | 作用域标识 |

默认方法或子指令沿用根声明的作用域时共用根标识。显式覆盖时分别使用 `根标识_default` 和 `根标识_子指令首个名称`。Minecraft 的 Bukkit 权限节点仍由平台适配器单独检查。

# 三. 命令声明 API

| API | 说明 |
|---|---|
| `@Command(value, permission, scope, supportedClients, enable, mode, permissionPackage, taskNamespace)` | 标记一个命令类。`value` 可配置多个命令名，第一个通常作为主名。 |
| `@DefaultCommand(permission, scope, permissionPackage)` | 标记默认命令方法，适用于 `主命令 参数`。 |
| `@SubCommand(value, permission, scope, permissionPackage)` | 标记子命令方法，适用于 `主命令 子命令 参数`。 |
| `@DefaultValue("...")` | 标记方法参数默认值。参数不足或转换失败时尝试使用。 |
| `Command.CommandMode.PREFIX` | 前缀命令，按命令名直接匹配。 |
| `Command.CommandMode.REGEX` | 正则命令，只支持默认命令方法，方法参数只能为空或 `CommandData<?>`。 |
| `CommandPermission` | `DEFAULT`、`DEBUG`、`OWNER`、`ADMIN`、`MEMBER`、`ALL`。数值越大限制越低。 |
| `CommandScope` | `DEFAULT`、`GROUP`、`PRIVATE`、`ALL`、`OTHER`。 |

## 示例

```java
@Command(
        value = {"/hello", "/hi"},
        permission = CommandPermission.ALL,
        scope = CommandScope.ALL
)
public class HelloCommand {
    @DefaultCommand
    public CompletionStage<Void> hello(CommandData<?> data, @DefaultValue("world") String name) {
        return CompletableFuture.completedFuture(null);
    }

    @SubCommand("times")
    public CompletionStage<Void> times(String name, int count) {
        return CompletableFuture.completedFuture(null);
    }
}
```

# 四. 数据和扩展接口

| API | 说明 |
|---|---|
| `CommandData<T>` | 命令输入模型，包含 `body`、`args`、`scope`、`clientClass`、`scopeId`、`permission`、`senderId` 和原始数据 `rawData`。 |
| `ICommandConverter<T>` | 把客户端原始数据解析为 `CommandData<T>`。 |
| `ICommandDispatcher` | 命令分发入口。 |
| `ICommandErrorHandler` | 处理命令关闭、未找到方法、参数错误、无权限、不在作用域等结果。 |
| `IHelpSubCommandHandler` | 处理帮助子命令，默认帮助 key 是 `help`。 |
| `ICommandArgumentProcessor` | 用预解析声明绑定输入，或按光标前的参数定位可补全位置。 |
| `ICommandArgumentTypeHandler<T>` | 为一个精确 Java 类型扩展字符串参数转换，Spring Bean 会被自动注册。 |
| `ICommandExecutor` | 实际执行命令方法。 |
| `ICommandPermissionManager` | 判断和管理权限。 |
| `ICommandScopeManager` | 判断作用域，通过 `setScopeAllowed`、`setScopeBanned` 管理额外许可和禁止标记。 |
| `ICommandClient` | 客户端标记接口，用于 `supportedClients` 限制。 |

# 五. 参数转换规则

已注册的执行与补全入口使用 `command.getArgumentPlans().get(method)` 取得同一份参数声明。直接传入 `Method` 的重载用于一次性解析，每次都会读取声明。类型处理器根据当前客户端数据解析实际文本，默认值也经过同一转换流程。

| 类型 | 说明 |
|---|---|
| `String` | 原样传入。 |
| `int/Integer`、`long/Long`、`float/Float`、`double/Double` | 使用对应 parse 方法转换。 |
| `boolean/Boolean` | 只接受大小写不敏感的 `true` 或 `false`。 |
| `enum` | 按注册时保存的常量名精确匹配，大小写敏感。 |
| `List<T>` | 尝试消费多个参数，`T` 支持基础转换和扩展类型处理器；无泛型时按 `String` 处理。 |
| `CommandData<T>` | 直接注入当前命令数据，并校验泛型原始数据类型。 |

扩展新的参数类型时，实现 `ICommandArgumentTypeHandler<T>` 并注册为 Spring Bean。

```java
@Component
public final class IdentifierArgumentTypeHandler
        implements ICommandArgumentTypeHandler<Identifier> {
    @Override
    public Class<Identifier> targetType() {
        return Identifier.class;
    }

    @Override
    public Optional<Identifier> parse(String input, CommandData<?> commandData) {
        return Identifier.tryParse(input);
    }
}
```

每个精确目标类型只能存在一个处理器。扩展处理器同样用于 `@DefaultValue` 和
`List<T>` 元素转换；返回 `Optional.empty()` 表示参数格式不合法。

# 六. 注意事项

| 场景 | 建议 |
|---|---|
| `DEFAULT` 权限或作用域 | `DEFAULT` 用于子命令继承父命令。不要把顶层 `@Command` 直接设置为 `DEFAULT`，否则通常不可用。 |
| 正则命令 | 正则命令不会解析子命令，只执行默认方法。 |
| 帮助子命令 | 帮助子命令在普通子命令前匹配。 |
| 事件拦截 | 命令分发和执行都会进入事件系统，可通过事件监听器做审计、取消或增强。 |
