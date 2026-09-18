# TeaNeko MC

TeaNeko MC 是一个仅面向 Folia 26.2 的 Minecraft 服务端插件框架。项目保留 TeaNeko Core 与 TeaNeko App，通过 Spring Boot 自动扫描数据库、指令、初始化器和外部交互组件，并使用 Folia 的区域线程模型访问 Minecraft 状态。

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
| 支持服务端 | Folia 26.2 |

本项目不提供 Paper 兼容层。代码中出现的 PaperMC Maven 仓库和 `xyz.jpenilla.run-paper` 是第三方官方名称，不属于插件平台兼容承诺。

## 启动架构

插件入口只管理生命周期、旧目录迁移和 TeaNeko Core 启停。Spring Boot 启动后，初始化器扫描器按照 `@TeaNekoInitializer.priority` 从大到小执行；同优先级按类名稳定排序。初始化器默认可选，`required = true` 的初始化器失败会终止插件启用，并逆序关闭已经成功初始化的组件。

主要启动顺序如下：

1. 将旧数据目录以非覆盖方式复制到 `plugins/TeaNekoMC`。
2. 启动 Spring Boot，自动扫描 `org.zexnocs` 下的 Bean。
3. 初始化玩家快照目录与 Folia 执行域服务。
4. 事务迁移旧 Home 命名空间、权限和作用域记录。
5. 初始化 Home 补全缓存。
6. 扫描、验证并绑定所有 Minecraft 指令。

插件关闭时顺序相反：先停止接收指令并解除绑定，再取消补全与 Folia 调度任务，最后关闭 Spring 上下文、数据库连接池、线程池和 Reactor Scheduler。所有 `close()` 均按可重复调用设计。

## Folia 线程模型

业务代码不得直接调用 Bukkit 的传统调度器，应注入 `FoliaExecutionService`：

| 方法 | 执行域 | 用途 |
|---|---|---|
| `runGlobal` / `supplyGlobal` | Global Region | 生命周期、世界查询、全局服务器状态 |
| `runAsync` / `supplyAsync` | Folia AsyncScheduler | 数据库、文件、序列化、纯业务计算 |
| `runForPlayer` / `supplyForPlayer` | Entity Scheduler | 玩家状态、消息、玩家操作 |
| `supplyAtRegion` | Region Scheduler | 指定世界位置的方块、区块与区域数据 |
| `teleportPlayer` | Global + Entity Scheduler | 解析已加载世界并调用 `teleportAsync` |

Core 异步链中只传递以下不可变数据：

- `FoliaCommandActor`：发送者身份、类型和安全消息函数。
- `FoliaOnlinePlayerRef`：在线玩家 UUID 与名称。
- `FoliaKnownPlayerRef`：历史玩家 UUID 与名称。
- `FoliaLocationSnapshot`：世界名、坐标和朝向。
- `FoliaCommandContext`：权限、作用域、参数和入口快照。

不要把 Bukkit 的 `Player`、`OfflinePlayer`、`CommandSender`、`World` 或 `Location` 保存到异步任务、数据库回调或业务缓存中。不要在 Folia 回调中调用阻塞式 `join()` 或 `get()`。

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

Spring 启动参数提供 `teaneko.mc.data-directory`。为一个迁移版本兼容旧外部配置，同时提供已废弃的 `teaneko.paper.data-directory` 别名；两者均指向新目录。

## 数据迁移

从旧版启动时会检查 `plugins/TeaNekoPaper`：

- 只复制新目录中不存在的文件，不覆盖新配置。
- 保留旧目录，不自动删除。
- 全部成功后写入迁移标记。
- 中途失败不写标记，下次启动继续复制缺失文件。
- 失败会阻止 Spring 和指令系统启动。

数据库连接建立后，必须初始化器会在一个事务中执行：

- `teaneko-paper-home` → `teaneko-mc-home`。
- `papermc@<服务器名>` → `mc@<服务器名>`。
- 新记录已存在时保留新记录。
- 旧记录不删除。
- 所有复制与迁移标记同时提交，失败时整体回滚。

## 指令开发

只有同时带有 Core `@Command` 和 `@TeaNekoMCCommand` 的 Spring Bean 会注册为 Minecraft 指令。构建时扫描器自动生成 `plugin.yml`，运行时 `FoliaCommandService` 使用同一份声明完成验证和绑定。

所有 `@DefaultCommand` 与 `@SubCommand` 方法必须返回 `CompletionStage<?>`：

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
.\gradlew.bat deployPlugin -PserverDirectory=D:\Minecraft\FoliaServer
```

也可以手动将 JAR 复制到目标服务器的 `plugins/`，首次启动后在 `plugins/TeaNekoMC/application-prod.properties` 配置数据库并重启。不要使用热重载插件替代完整重启。

## JavaDoc 版本规则

- `@since` 表示类型或 API 首次出现的版本，已有值不得因本次修改而覆盖。
- `@version MC-1.0.0` 表示当前实现版本。
- 新增的 TeaNeko MC / Folia 类型首次出现于本版本，使用 `@since MC-1.0.0`。
- 所有新增或修改的注释、JavaDoc、配置注释和日志使用中文。
