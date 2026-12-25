# 开发与调试

[项目结构](architecture.md)介绍模块职责。扩展入口见[基础 API](extension-foundations.md)、[工坊开发指南](workshop-development.md)和[菜单开发](menu.md)。

## 本地数据库

使用 Java 25 和[锁定的 Folia 构建](../version.properties)。为本地调试准备独立的世界和数据库。在 `src/main/resources/application-dev.properties` 创建本地配置，例如使用文件型 H2。

```properties
spring.datasource.driver-class-name=org.h2.Driver
spring.datasource.url=jdbc:h2:file:./plugins/TeaNekoMC/data/local
spring.datasource.username=sa
spring.datasource.password=
```

仅在明确指定 `-PspringProfile=dev` 时使用开发配置。已有外部配置优先，启动前检查 `run/plugins/TeaNekoMC/` 中的目标文件。配置、运行数据与凭据留在本地。

## 本地运行与调试

`runFolia` 会先校验锁定的 #31 启动包，使用 Paperclip 解包，再通过配套独立引导启动服务端。只有第二个 JVM 会接收 `--debug-jvm`。首次运行需要下载对应构建、原版依赖和引导库。离线运行须备齐 Gradle 和 run-task 缓存、原版服务端缓存。已核验的引导库也可以用 `-PrenderLibraries=<目录>` 指定。请用独立的本地存档和数据库，启动前会用本次选择的 Profile 核对存档与数据库。首次空库登记后复读。核账失败时不要改指其他库，检查 `build/tmp/runFolia/` 中的脱敏报告。旧工坊服切换前先按[升级说明](../deploy/folia/guarded/README.md#停写核对与恢复)核账。

首次运行前，请阅读并接受 Minecraft EULA。

```powershell
.\gradlew.bat runFolia -PacceptMinecraftEula=true -PspringProfile=dev
```

后续运行可以省略 EULA 参数。

```powershell
.\gradlew.bat runFolia -PspringProfile=dev
```

调试服务的工作目录为 `run/`，默认端口为 `25565`。

在 IntelliJ IDEA 中可以使用以下 Gradle 任务。

```text
runFolia -PacceptMinecraftEula=true -PspringProfile=dev
```

需要调试时添加 `--debug-jvm`。

```powershell
.\gradlew.bat runFolia --debug-jvm -PspringProfile=dev
```

然后创建 Remote JVM Debug，连接 `localhost:5005`。

## 提交前检查

请用 Git 隐私邮箱提交。检查 `git diff --cached` 和新文件清单，确保个人信息、凭据、真实部署路径、运行日志和备份都留在本地。文档和测试使用虚构示例。已跟踪的文件不受 `.gitignore` 保护。

## 发布配置

默认 Profile 为 `prod`。按[部署说明](../deploy/folia/README.md#安装)提供数据库环境变量，或在运行目录的 `plugins/TeaNekoMC/application-prod.properties` 中配置 MySQL 驱动、JDBC 地址及凭据。驱动和 URL 类型必须一致。先准备外部配置并核对备份，再启动服务端。

Spring 启动参数提供 `teaneko.mc.data-directory`，同时保留 `teaneko.paper.data-directory` 配置别名。两者均指向插件数据目录。当前入口不自动复制旧数据目录或迁移旧 Home 命名空间。

## 启动架构

插件入口管理默认配置、生命周期和 TeaNeko Core 启停。Spring Boot 启动后，初始化器扫描器校验 `@TeaNekoInitializer.dependsOn` 并按依赖排序。已满足依赖的候选按照 `priority` 从大到小、同优先级按类名执行。可选组件失败后跳过其消费者，`required = true` 的组件无法就绪时终止插件启用，并逆序关闭已经成功初始化的组件。

插件按以下顺序启动。

1. 在 `plugins/TeaNekoMC` 准备默认配置。
2. 启动 Spring Boot，在 `org.zexnocs` 下发现 Bean 与扩展声明，建立各模块的索引。
3. 初始化玩家快照目录与 Folia 执行域服务。
4. 收集内容模块与独立声明（800），再初始化物品身份（700）、配方索引（650）、工作站配方与原料保护（640）和方块生命周期（600）。
5. 启动模板文件服务、菜单会话、模板绑定、编辑器、物品浏览目录、传送服务及 Home 补全缓存。
6. 使用 Core 指令清单验证并绑定 Minecraft 指令和补全。

关闭插件时先停止接收指令并解除绑定，再取消补全与 Folia 调度任务，最后关闭 Spring 上下文、数据库连接池、线程池和 Reactor Scheduler。所有 `close()` 均按可重复调用设计。

## Folia 线程模型

业务代码不得直接调用 Bukkit 的传统调度器，应注入 `FoliaExecutionService`，按操作目标选择对应执行域。

| 方法 | 执行域 | 用途 |
|---|---|---|
| `runGlobal` / `supplyGlobal` | Global Region | 生命周期、世界查询、全局服务器状态 |
| `runAsync` / `supplyAsync` | Folia AsyncScheduler | 数据库、文件、序列化、纯业务计算 |
| `runForPlayer` / `supplyForPlayer` | Entity Scheduler | 玩家状态、消息、玩家操作 |
| `supplyAtRegion` | Region Scheduler | 指定世界位置的方块、区块与区域数据 |
| `supplyAtChunk` | Global + Region Scheduler | 按条件异步加载或生成区块，回到所属区域查询 |
| `runAtBlock` | Global + Region Scheduler | 用坐标快照访问已加载方块 |
| `runAtBlockLater` | Region Scheduler | 从当前区域安排一次延迟方块访问 |
| `forEachLoadedChunk` | Global + Region Scheduler | 在各区块所属区域恢复已加载状态 |
| `teleportPlayer` | Global + Entity Scheduler | 解析已加载世界并调用 `teleportAsync` |

Core 异步链只接收下列不可变数据。

- `FoliaCommandActor` 保存发送者身份、类型和安全消息函数。
- `FoliaOnlinePlayerRef` 保存在线玩家 UUID 和名称。目录发布的引用还绑定本次连接，重连后旧任务失效。
- `FoliaKnownPlayerRef` 保存历史玩家 UUID 与名称。
- `FoliaLocationSnapshot` 保存世界名、坐标和朝向。
- `FoliaBlockPosition` 保存世界 UUID 和整数方块坐标。
- `FoliaCommandContext` 保存权限、作用域、参数和入口快照。

不要把 Bukkit 的 `Player`、`OfflinePlayer`、`CommandSender`、`World` 或 `Location` 保存到异步任务、数据库回调或业务缓存中。不要在 Folia 回调中调用阻塞式 `join()` 或 `get()`。

扩展需要接入第三方回调或跨队列组合时，参见[异步调用与上下文传递](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#跨线程交接)和[取消与期限](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#取消与期限)。外部消息适配器请核对[发送与回执的迁移要求](review/MC-1.0.0/completed.md#扩展迁移)。

## 指令开发

只有同时带有 Core `@Command` 和 `@TeaNekoMCCommand` 的 Spring Bean 会注册为 Minecraft 指令。构建时扫描器自动生成 `plugin.yml`，运行时 `FoliaCommandService` 使用同一份声明完成验证和绑定。

[指令扩展](../src/main/java/org/zexnocs/teaneko/mc/core/command/README.md)使用 `core.command.api.CommandData` 和 `mc.core.command.api.FoliaCommandContext`。所有 `@DefaultCommand` 与 `@SubCommand` 方法必须返回 `CompletionStage<?>`。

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

使用 `@TeaNekoMCSubCommand` 为单个子指令声明 Bukkit 权限。

```java
@SubCommand(value = "set-num", permission = CommandPermission.ADMIN)
@TeaNekoMCSubCommand(permission = "teaneko.home.admin")
public CompletionStage<Void> setNumber(...) {
    return CompletableFuture.completedFuture(null);
}
```

无权限发送者不会看到该子指令及其参数候选。

### 参数解析与补全

通过 `@CommandComplete` 声明静态候选。

```java
public CompletionStage<Void> setNumber(
        @CommandComplete({"0", "1", "3", "5", "10"}) int number) {
    return CompletableFuture.completedFuture(null);
}
```

业务候选实现 `IFoliaCommandCompletionProvider` 并注册为 Spring Bean。新特殊类型实现 `IFoliaCommandArgumentTypeHandler<T>`。补全服务会合并静态候选、显式提供器和类型提供器，并统一完成权限过滤、前缀过滤、大小写不敏感去重与排序。

在线玩家参数使用 `FoliaOnlinePlayerRef`，历史玩家参数使用 `FoliaKnownPlayerRef`。Home 名称由独立的 `HomeNameCompletionProvider` 从内存缓存提供，Tab 回调禁止访问数据库。

## 构建和安装

在项目根目录验证并构建插件与资源包。

```powershell
.\gradlew.bat test processResources shadowJar
```

主要产物位于以下路径。

```text
build/libs/TeaNeko-MC-1.8.0.jar
build/resourcepack/TeaNeko-MC-1.8.0.zip
build/resourcepack/TeaNeko-MC-1.8.0.zip.sha1
```

单独构建客户端资源包可执行 `.\gradlew.bat resourcePack`。添加贴图和绑定注解的步骤见[资源包指南](../resourcepack/README.md)。ZIP 和校验文件独立发布，只有插件 JAR 放入服务器的 `plugins/`。

启用工坊时还需按[独立引导说明](block-rendering.md#独立引导)构建并验证 `build/distributions/TeaNeko-FoliaBootstrap-26.3-31.zip`，解压到服务器根目录。普通客户端无需安装 Mod。可选的 [Fabric 客户端独立构建](../client-mod/README.md#独立构建)，仅由需要本地绘制的玩家安装到客户端 `mods/`。

已配置[启动保护](../deploy/folia/guarded/README.md)的服务器，先登记本轮计划，再在原控制台执行 `stop`。升级前正常停服，按[升级与回退](changelog/MC-1.8.0.md#升级与回退)备份全部世界、玩家、容器、插件数据和数据库，校验成功后再将旧版 TeaNeko JAR 移出 `plugins/`。以下命令只复制插件。请把占位符换成本地目标目录。

```powershell
.\gradlew.bat deployPlugin -PserverDirectory="<本地目录>"
```

手动安装时将 Shadow JAR 复制到目标服务器的 `plugins/`，并核对同一构建的整套独立引导。版本号相同也要核对摘要。受保护的服务器在首次启动前就要准备好数据库环境或 `plugins/TeaNekoMC/application-prod.properties`，核对工坊离线报告与存档世代。启动后执行 `/teaneko` 核对版本，确认工坊恢复就绪。不要使用热重载插件替代完整重启。

[版本配置](../version.properties)统一指定 Folia 的游戏版本和稳定构建号，供编译、测试、`plugin.yml` 生成和本地 `runFolia` 使用。Linux 服务器的启动、稳定版更新、离线启动和回退步骤见 [Folia 部署说明](../deploy/folia/README.md)。需要让 26.2 或 26.4 客户端加入 26.3 服务器时，可配套安装 ViaVersion 和 ViaBackwards 5.13.2。世界生成与服务端玩法仍以实际运行的 Folia 版本为准。

同版维护按[现行值守流程](../deploy/folia/guarded/README.md#同版例行维护)执行。正常停服仍须核账。升级、故障或证据缺失时执行全量恢复验证。

## 延伸阅读

开发入口见 [MC 模块总览](../src/main/java/org/zexnocs/teaneko/mc/README.md)、[项目结构](architecture.md)、[扩展基础 API](extension-foundations.md) 和 [工坊开发指南](workshop-development.md)。新机器按[接入示例](workshop-development.md#新机最少要做什么)声明库存和生产规则。停服、异常中断及重启后的核对方法见[工坊交付验收](workshop-delivery.md)。已实现的玩法与后续设计见[策划目录](schema/README.md#策划目录)。使用旧包名、任务或响应接口、平台指令适配器、数据库任务或原料匹配工厂的扩展请按[迁移表](review/MC-1.0.0/completed.md#扩展迁移)调整调用并重新编译。部署验收见 [MC-1.0.0 模块审查](review/MC-1.0.0/README.md)。

工坊机器的玻璃外观、栽培盆放置、图鉴分类和异常停机核账见 [工坊交付与恢复验证](workshop-delivery.md)。

[方块展示](block-rendering.md)支持按高度分组、独立部件、邻接收边和局部动画。原版客户端使用同版资源包即可。服务端引导可启用虚拟展示，详见[实机对照](block-rendering-validation.md)。默认固定 4×4，可按共边动态合并至 8×8，详见[选型与回退](block-rendering-merge-validation.md#第五批-选型与回退)和[已完成的合并计划](plan/old/block-rendering-merge.md)。

[可选客户端渲染 Mod](../client-mod/README.md)允许原版与 Fabric 玩家同服。启用虚拟展示并下发配套资源包后，安装 Mod 的玩家可以用 `/teanekorender` 查看状态，用 `/teanekorender off` 切回原版。未安装的玩家照常用资源包。详见[联机验收](client-rendering-validation.md)、[性能对照](client-rendering-performance.md)和[分批记录](plan/old/client-rendering-mod.md)。
