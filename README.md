# TeaNeko MC

TeaNeko MC 面向普通生存养老服，运行于 Folia 26.3。TeaNeko Core 提供异步任务、持久化与指令能力，MC 层负责按 Folia 的区域线程模型访问游戏状态。

开发农业、机器和自动化扩展时，可用一个内容模块批量声明物品、单格方块及多原料加工规则，使用菜单和按实例唤醒组合交互。状态可按坐标或放置实例持久化，工作量可按经过时间和剩余库存空间结算。当前交付这些底层入口，不内置具体机器、种子或玩法配方；职责划分见 [项目结构](docs/architecture.md)，接入方式与限制见 [扩展基础 API](docs/extension-foundations.md)。

菜单支持一至六行箱子、漏斗等容器布局、铁砧输入和书本确认。管理员可用 `/menutemplate create <ID>` 创建默认六行模板，在游戏内复制图标并编辑名称与描述，保存到 `plugins/TeaNekoMC/menus/<ID>.json`。模板支持热更新，代码通过注解绑定动作；命令、交互与开发示例见 [菜单与前端模板](docs/menu.md)。

当前版本：`MC-1.0.0`

## 项目标识

| 项目 | 值 |
|---|---|
| 显示名称 | `TeaNeko MC` |
| `plugin.yml` 名称 | `TeaNekoMC` |
| Gradle 项目名 | `TeaNeko-MC` |
| 插件入口 | `org.zexnocs.teaneko.mc.TeaNekoMCPlugin` |
| 数据目录 | `plugins/TeaNekoMC` |
| 构建产物 | `TeaNeko-MC-1.0.0.jar` |
| 支持服务端 | Folia 26.3 稳定版 #31，Java 25 |

本项目不提供 Paper 兼容层。代码中出现的 PaperMC Maven 仓库和 `xyz.jpenilla.run-paper` 是第三方官方名称，不属于插件平台兼容承诺。

## 模块导航

代码沿用 Core、App 的组织方式，先按功能模块归类，再按实际需要划分声明接口、状态、指令与补全。服务和扫描器通常位于模块根包，包内协作关系保留原有封装。

| 模块 | 职责 | 阅读入口 |
|---|---|---|
| `core` | 任务、持久化、配置、扫描、事件与通用指令。 | [Core 模块总览](src/main/java/org/zexnocs/teaneko/core/README.md) |
| `app` | Spring 应用装配与已有应用服务。 | [App 模块总览](src/main/java/org/zexnocs/teaneko/app/README.md) |
| `mc.core` | Folia 执行域、玩家引用、内容声明与平台运行服务。 | [MC 平台核心模块](src/main/java/org/zexnocs/teaneko/mc/core/README.md) |
| `mc.feature` | Home、状态指令和菜单模板编辑器。 | [MC 业务扩展模块](src/main/java/org/zexnocs/teaneko/mc/feature/README.md) |

开发入口见 [MC 模块总览](src/main/java/org/zexnocs/teaneko/mc/README.md)、[项目结构](docs/architecture.md) 和 [扩展基础 API](docs/extension-foundations.md)。使用旧包名、任务或响应接口、平台指令适配器、数据库任务或原料匹配工厂的扩展请按[迁移表](docs/review/MC-1.0.0/completed.md#扩展迁移)调整调用并重新编译。部署验收见 [MC-1.0.0 模块审查](docs/review/MC-1.0.0/README.md)。

## 启动架构

插件入口管理默认配置、生命周期和 TeaNeko Core 启停。Spring Boot 启动后，初始化器扫描器校验 `@TeaNekoInitializer.dependsOn` 并按依赖排序；已满足依赖的候选按照 `priority` 从大到小、同优先级按类名执行。可选组件失败后跳过其消费者，`required = true` 的组件无法就绪时终止插件启用，并逆序关闭已经成功初始化的组件。

主要启动顺序如下：

1. 在 `plugins/TeaNekoMC` 准备默认配置。
2. 启动 Spring Boot，在 `org.zexnocs` 下发现 Bean 与扩展声明，建立各模块的索引。
3. 初始化玩家快照目录与 Folia 执行域服务。
4. 收集内容模块与独立声明（800），再初始化物品身份（700）、加工配方（650）和方块生命周期（600）。
5. 启动模板文件服务、菜单会话、模板绑定、编辑器及 Home 补全缓存。
6. 使用 Core 指令清单验证并绑定 Minecraft 指令和补全。

插件关闭时顺序相反：先停止接收指令并解除绑定，再取消补全与 Folia 调度任务，最后关闭 Spring 上下文、数据库连接池、线程池和 Reactor Scheduler。所有 `close()` 均按可重复调用设计。

## Folia 线程模型

业务代码不得直接调用 Bukkit 的传统调度器，应注入 `FoliaExecutionService`：

| 方法 | 执行域 | 用途 |
|---|---|---|
| `runGlobal` / `supplyGlobal` | Global Region | 生命周期、世界查询、全局服务器状态 |
| `runAsync` / `supplyAsync` | Folia AsyncScheduler | 数据库、文件、序列化、纯业务计算 |
| `runForPlayer` / `supplyForPlayer` | Entity Scheduler | 玩家状态、消息、玩家操作 |
| `supplyAtRegion` | Region Scheduler | 指定世界位置的方块、区块与区域数据 |
| `runAtBlock` | Global + Region Scheduler | 用坐标快照访问已加载方块 |
| `runAtBlockLater` | Region Scheduler | 从当前区域安排一次延迟方块访问 |
| `forEachLoadedChunk` | Global + Region Scheduler | 在各区块所属区域恢复已加载状态 |
| `teleportPlayer` | Global + Entity Scheduler | 解析已加载世界并调用 `teleportAsync` |

Core 异步链中只传递以下不可变数据：

- `FoliaCommandActor`：发送者身份、类型和安全消息函数。
- `FoliaOnlinePlayerRef`：在线玩家 UUID 与名称。
- `FoliaKnownPlayerRef`：历史玩家 UUID 与名称。
- `FoliaLocationSnapshot`：世界名、坐标和朝向。
- `FoliaBlockPosition`：世界 UUID 和整数方块坐标。
- `FoliaCommandContext`：权限、作用域、参数和入口快照。

不要把 Bukkit 的 `Player`、`OfflinePlayer`、`CommandSender`、`World` 或 `Location` 保存到异步任务、数据库回调或业务缓存中。不要在 Folia 回调中调用阻塞式 `join()` 或 `get()`。

扩展需要接入第三方回调或跨队列组合时，参见[异步调用与上下文传递](src/main/java/org/zexnocs/teaneko/core/actuator/README.md#跨线程交接)和[取消与期限](src/main/java/org/zexnocs/teaneko/core/actuator/README.md#取消与期限)。外部消息适配器请核对[发送与回执的迁移要求](docs/review/MC-1.0.0/completed.md#扩展迁移)。

## Spring 配置与数据库

插件默认使用 `prod` Profile。首次启动会释放：

- `plugins/TeaNekoMC/application.properties`
- `plugins/TeaNekoMC/application-prod.properties`

生产数据库配置写入 `application-prod.properties`，也可使用环境变量：

```properties
spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver
spring.datasource.url=${TEANEKO_MC_DATABASE_URL:}
spring.datasource.username=${TEANEKO_MC_DATABASE_USERNAME:}
spring.datasource.password=${TEANEKO_MC_DATABASE_PASSWORD:}
```

如需使用 H2，只在当前 Profile 文件中明确设置 H2 驱动和 URL；项目不会再加载独立的 `application-h2.properties`：

```properties
spring.datasource.driver-class-name=org.h2.Driver
spring.datasource.url=jdbc:h2:file:./plugins/TeaNekoMC/data/teaneko
spring.datasource.username=sa
spring.datasource.password=
```

Spring 启动参数提供 `teaneko.mc.data-directory`，同时保留 `teaneko.paper.data-directory` 配置别名；两者均指向插件数据目录。当前入口不自动复制旧数据目录或迁移旧 Home 命名空间。

## 指令开发

只有同时带有 Core `@Command` 和 `@TeaNekoMCCommand` 的 Spring Bean 会注册为 Minecraft 指令。构建时扫描器自动生成 `plugin.yml`，运行时 `FoliaCommandService` 使用同一份声明完成验证和绑定。

[指令扩展](src/main/java/org/zexnocs/teaneko/mc/core/command/README.md)使用 `core.command.api.CommandData` 和 `mc.core.command.api.FoliaCommandContext`。所有 `@DefaultCommand` 与 `@SubCommand` 方法必须返回 `CompletionStage<?>`。

```java
@Command(
        value = "/example",
        permission = CommandPermission.ALL,
        scope = CommandScope.ALL,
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

同步完成的方法返回 `CompletableFuture.completedFuture(null)`。扫描器会拒绝 `void` 或其他返回类型，并报告具体类名和方法名。

### 子指令权限

使用 `@TeaNekoMCSubCommand` 为单个子指令声明 Bukkit 权限：

```java
@SubCommand(value = "set-num", permission = CommandPermission.ADMIN)
@TeaNekoMCSubCommand(permission = "teaneko.home.admin")
public CompletionStage<Void> setNumber(...) {
    return CompletableFuture.completedFuture(null);
}
```

无权限发送者不会看到该子指令及其参数候选。

### 参数解析与补全

静态候选使用 `@CommandComplete`：

```java
public CompletionStage<Void> setNumber(
        @CommandComplete({"0", "1", "3", "5", "10"}) int number) {
    return CompletableFuture.completedFuture(null);
}
```

业务候选实现 `IFoliaCommandCompletionProvider` 并注册为 Spring Bean；新特殊类型实现 `IFoliaCommandArgumentTypeHandler<T>`。补全服务会合并静态候选、显式提供器和类型提供器，并统一完成权限过滤、前缀过滤、大小写不敏感去重与排序。

在线玩家参数使用 `FoliaOnlinePlayerRef`，历史玩家参数使用 `FoliaKnownPlayerRef`。Home 名称由独立的 `HomeNameCompletionProvider` 从内存缓存提供，Tab 回调禁止访问数据库。

## Home

玩家默认最多设置 3 个家：

```text
/home
/home tp <名字>
/home set [名字]
/home remove [名字]
/home list
/home set-num <玩家> <数量>
```

`/home` 只尝试传送到名称为 `home` 的家；不存在时才显示说明。`set` 和 `remove` 未指定名称时也使用 `home`。Home 保存世界名、坐标和朝向，支持跨世界异步传送。

同一 UUID 的 Home 保存、删除和上限修改使用串行异步队列，不同玩家可并行，避免并发突破数量上限。

相关服务、指令和补全统一位于 `mc.feature.home`，源码入口见 [Home 模块](src/main/java/org/zexnocs/teaneko/mc/feature/home/README.md)。

## 本地运行与调试

首次运行并接受 Minecraft EULA：

```powershell
.\gradlew.bat runFolia -PacceptMinecraftEula=true -PspringProfile=dev
```

后续运行：

```powershell
.\gradlew.bat runFolia -PspringProfile=dev
```

本地服务器目录为 `run/`，端口为 `25565`。只有显式传入 `-PspringProfile=dev` 才会读取未提交的 `src/main/resources/application-dev.properties`；若目标文件已存在则不会覆盖，包括从旧目录迁移来的配置。

IntelliJ IDEA 的 Gradle 运行配置使用：

```text
runFolia -PacceptMinecraftEula=true -PspringProfile=dev
```

断点调试使用：

```powershell
.\gradlew.bat runFolia --debug-jvm -PspringProfile=dev
```

然后创建 Remote JVM Debug，连接 `localhost:5005`。

## 构建与部署

执行完整验证：

```powershell
.\gradlew.bat test processResources shadowJar
```

产物位于：

```text
build/libs/TeaNeko-MC-1.0.0.jar
```

部署到 Folia 服务器：

```powershell
.\gradlew.bat deployPlugin -PserverDirectory="<本地目录>"
```

也可以手动将 JAR 复制到目标服务器的 `plugins/`，首次启动后在 `plugins/TeaNekoMC/application-prod.properties` 配置数据库并重启。不要使用热重载插件替代完整重启。

[版本配置](version.properties)统一指定 Folia 的游戏版本和稳定构建号，供编译、测试、`plugin.yml` 生成和本地 `runFolia` 使用。Linux 服务器的启动、稳定版更新、离线启动和回退步骤见 [Folia 部署说明](deploy/folia/README.md)。需要让 26.4 客户端加入 26.3 服务器时，可配套安装 ViaVersion 和 ViaBackwards 5.13.2。世界生成与服务端玩法仍以实际运行的 Folia 版本为准。

## JavaDoc 版本规则

- `@since` 表示类型或 API 首次出现的版本，已有值不得因本次修改而覆盖。
- `@version MC-1.0.0` 表示当前实现版本。
- 新增的 TeaNeko MC / Folia 类型首次出现于本版本，使用 `@since MC-1.0.0`。
- 所有新增或修改的注释、JavaDoc、配置注释和日志使用中文。
