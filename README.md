# TeaNeko MC

**给玩家看** · [从三格小田到自家工坊](docs/player-gameplay.md) 介绍杂交和留种。[工坊首玩指南](docs/workshop-quickstart.md) 带你用第一支猫尾穗做盆、接桶，再到中枢取货。

TeaNeko MC 面向普通生存养老服，运行于 Folia 26.3。TeaNeko Core 提供异步任务、持久化与指令能力，MC 层负责按 Folia 的区域线程模型访问游戏状态。

进服后输入 `/menu` 打开[主菜单](docs/menu.md#主菜单与教程)。左键选择功能，右键阅读对应教程。输入 `/guide` 可直接进入只读教程目录。输入 `/guide breeding` 或点「杂交选育」可选[基础教程手册、属性图鉴、植物图鉴](docs/crop-breeding.md#杂交选育三册手册)。

屏幕顶部的 [BossBar](docs/extension-foundations.md#全局性能与-bossbar) 默认显示 Folia 全局区域的 MSPT 和 TPS，每 20 个全局刻采样一次，显示内容有变化时才刷新。输入 `/tpsbar` 可关闭，再次输入即可开启。选择随个人存档保存，重连或正常重启后继续生效。玩家所在区域的实际负载可能不同。

用火药和骨粉各两份，分两次无序合成六份硝磷基肥。用三份开三格同高的育种田，另取一份与任意原版栅栏门合成作物架。两边种小麦和蒲公英，中间搭架。右键看田，左键收获。详见[接粉、双尾麦与留种](docs/crop-breeding.md)。升级前请[备份旧田与玩家物品](docs/crop-breeding.md#旧田迁移)。

开发农业、机器和自动化扩展时，可用一个内容模块批量声明物品、单格方块及多原料加工规则，使用菜单和按实例唤醒组合交互。状态可按坐标或放置实例持久化，工作量可按经过时间和剩余库存空间结算。[空间索引](docs/extension-foundations.md#按世界查询空间索引)支持在同一世界的已加载区块中查询最近位置和范围内的记录。职责划分见 [项目结构](docs/architecture.md)，接入方式与限制见 [扩展基础 API](docs/extension-foundations.md)。

菜单支持一至六行箱子、漏斗等容器布局、铁砧输入和书本确认。管理员可用 `/menutemplate create <ID>` 创建默认六行模板，在游戏内复制图标并编辑名称与描述，保存到 `plugins/TeaNekoMC/menus/<ID>.json`。模板支持热更新，代码通过注解绑定动作；命令、交互与开发示例见 [菜单与前端模板](docs/menu.md)。资源包界面与动态刷新见 [菜单外观](docs/gui.md)。

玩家用 `/recipes` 打开[配方图鉴](docs/menu.md#物品浏览器)，选择分类后左键查看合成方式，右键查看用途。图鉴展示插件声明的工作站和机器配方。带插件身份的物品只能用于明确接受该身份的原料槽，不能充当原版载体参与合成。

管理员可用 `/adminmenu` 打开[管理员菜单](docs/menu.md#管理员菜单)，查看插件状态、管理模板或预览物品。也可用 `/itembrowser` 按分类预览模型，普通左键领取一件物品。浏览与领取分别检查 `teaneko.item.browse` 和 `teaneko.item.give`，默认都授予 OP。启用资源包后，可在「模型测试」分类领取 [16×16 的猫猫抹茶](resourcepack/README.md#猫猫抹茶)。

玩家可用 `/rtp` 在当前世界随机传送，也可用 `/tpa` 向在线玩家发出传送请求。用法与配置见[玩家传送](#玩家传送)。

当前版本为 [`MC-1.8.0`](docs/changelog/MC-1.8.0.md)。工坊首版不耗电，栽培盆、收集器、单品仓和工坊中枢均可通过工作台制作。母种留在盆里，收获进入产品格。原版客户端配合对应资源包即可使用，密集田地可选装 [TeaNeko Render](client-mod/README.md)。升级前请正常停服、备份并核验，配套更新插件、资源包与 SHA-1。启用虚拟展示的服务器还要更新同一构建的 [Folia 引导](docs/block-rendering.md#独立引导)。

## 项目标识

| 项目 | 值 |
|---|---|
| 显示名称 | `TeaNeko MC` |
| `plugin.yml` 名称 | `TeaNekoMC` |
| Gradle 项目名 | `TeaNeko-MC` |
| 插件入口 | `org.zexnocs.teaneko.mc.TeaNekoMCPlugin` |
| 数据目录 | `plugins/TeaNekoMC` |
| 插件产物 | `TeaNeko-MC-1.8.0.jar` |
| 客户端资源包 | `TeaNeko-MC-1.8.0.zip` 和对应的 `.zip.sha1` |
| 可选客户端 Mod | [Fabric 26.3 稳定版](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.0.0) 或 [Fabric 26.2 测试版](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.1.0-beta.1)，见[安装说明](client-mod/README.md#给玩家) |
| 支持服务端 | Folia 26.3 稳定版 #31，Java 25 |

本项目不提供 Paper 兼容层。代码中出现的 PaperMC Maven 仓库和 `xyz.jpenilla.run-paper` 是第三方官方名称，不属于插件平台兼容承诺。

## 模块导航

代码沿用 Core、App 的组织方式，先按功能模块归类，再按实际需要划分声明接口、状态、指令与补全。服务和扫描器通常位于模块根包，包内协作关系保留原有封装。

| 模块 | 职责 | 阅读入口 |
|---|---|---|
| `core` | 任务、持久化、配置、扫描、事件、通用指令与 [ESC](src/main/java/org/zexnocs/teaneko/core/esc/README.md)。 | [Core 模块总览](src/main/java/org/zexnocs/teaneko/core/README.md) |
| `app` | Spring 应用装配与已有应用服务。 | [App 模块总览](src/main/java/org/zexnocs/teaneko/app/README.md) |
| `mc.core` | Folia 执行域、玩家引用、内容声明与平台运行服务。 | [MC 平台核心模块](src/main/java/org/zexnocs/teaneko/mc/core/README.md) |
| `mc.feature` | 田间杂交、Home、随机传送、玩家传送请求、状态指令、菜单模板编辑器与物品浏览器。 | [MC 业务扩展模块](src/main/java/org/zexnocs/teaneko/mc/feature/README.md)、[作物 ESC 接入](docs/crop-esc.md) |
| `resourcepack` | 从 PNG 生成平面图标，校验可选的立体模型与 `@FoliaItemModel` 引用并打包。 | [物品模型与资源包](resourcepack/README.md) |
| `client-mod` | 独立构建的本地绘制扩展，与原版路径共用资源包及外观声明。 | [玩家安装与服主配置](client-mod/README.md)、[扩展示例](docs/examples/render/README.md) |

开发入口见 [MC 模块总览](src/main/java/org/zexnocs/teaneko/mc/README.md)、[项目结构](docs/architecture.md)、[扩展基础 API](docs/extension-foundations.md) 和 [工坊开发指南](docs/workshop-development.md)。已实现的玩法与后续设计见[策划目录](docs/schema/README.md#策划目录)。使用旧包名、任务或响应接口、平台指令适配器、数据库任务或原料匹配工厂的扩展请按[迁移表](docs/review/MC-1.0.0/completed.md#扩展迁移)调整调用并重新编译。部署验收见 [MC-1.0.0 模块审查](docs/review/MC-1.0.0/README.md)。

[方块展示](docs/block-rendering.md)支持按高度分组、独立部件、邻接收边和局部动画。原版客户端使用同版资源包即可。可选的服务端引导用于虚拟展示，详见[实机对照](docs/block-rendering-validation.md)。默认固定 4×4，可按共边动态合并至 8×8，详见[选型与回退](docs/block-rendering-merge-validation.md#第五批-选型与回退)和[已完成的合并计划](docs/plan/old/block-rendering-merge.md)。

[可选客户端渲染 Mod](client-mod/README.md)允许原版与 Fabric 玩家同服。启用虚拟展示并下发配套资源包后，安装 Mod 的玩家可以用 `/teanekorender` 查看状态，用 `/teanekorender off` 切回原版。未安装的玩家照常用资源包。详见[联机验收](docs/client-rendering-validation.md)、[性能对照](docs/client-rendering-performance.md)和[分批记录](docs/plan/old/client-rendering-mod.md)。

## 启动架构

插件入口管理默认配置、生命周期和 TeaNeko Core 启停。Spring Boot 启动后，初始化器扫描器校验 `@TeaNekoInitializer.dependsOn` 并按依赖排序；已满足依赖的候选按照 `priority` 从大到小、同优先级按类名执行。可选组件失败后跳过其消费者，`required = true` 的组件无法就绪时终止插件启用，并逆序关闭已经成功初始化的组件。

主要启动顺序如下：

1. 在 `plugins/TeaNekoMC` 准备默认配置。
2. 启动 Spring Boot，在 `org.zexnocs` 下发现 Bean 与扩展声明，建立各模块的索引。
3. 初始化玩家快照目录与 Folia 执行域服务。
4. 收集内容模块与独立声明（800），再初始化物品身份（700）、配方索引（650）、工作站配方与原料保护（640）和方块生命周期（600）。
5. 启动模板文件服务、菜单会话、模板绑定、编辑器、物品浏览目录、传送服务及 Home 补全缓存。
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
| `supplyAtChunk` | Global + Region Scheduler | 按条件异步加载或生成区块，回到所属区域查询 |
| `runAtBlock` | Global + Region Scheduler | 用坐标快照访问已加载方块 |
| `runAtBlockLater` | Region Scheduler | 从当前区域安排一次延迟方块访问 |
| `forEachLoadedChunk` | Global + Region Scheduler | 在各区块所属区域恢复已加载状态 |
| `teleportPlayer` | Global + Entity Scheduler | 解析已加载世界并调用 `teleportAsync` |

Core 异步链中只传递以下不可变数据：

- `FoliaCommandActor`：发送者身份、类型和安全消息函数。
- `FoliaOnlinePlayerRef` 保存在线玩家 UUID 和名称。目录发布的引用还绑定本次连接，重连后旧任务失效。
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

## 玩家传送

以下指令仅供游戏内玩家使用，权限默认向普通玩家开放。

| 指令 | 作用 | 权限 |
|---|---|---|
| `/rtp` | 在当前世界、以执行指令时的位置为圆心随机传送 | `teaneko.rtp.use` |
| `/tpa <ID>` | 请求前往对方身边 | `teaneko.tpa.use` |
| `/tpa here <ID>` | 邀请对方传送到自己身边 | `teaneko.tpa.use` |
| 点击绿色「接受」 | 同意这条请求，按接受时的目的玩家位置传送 | `teaneko.tpa.use` |
| 点击红色「拒绝」 | 拒绝这条请求，双方都留在原地 | `teaneko.tpa.use` |

`<ID>` 使用当前可见的在线玩家名或 UUID，Tab 可补全玩家名。双方都要有请求权限。每位接收者同时只保留一条请求，60 秒内有效，其他请求不会覆盖它。聊天按钮只处理对应的请求，过期、已处理或重新登录后的旧按钮不会影响新请求。

修改 `plugins/TeaNekoMC/config.yml` 后重启服务端。已有配置文件不会被覆盖，缺少 `rtp` 时使用以下默认值，可手动补入该节。

```yaml
rtp:
  radius: 1000
  cooldown-seconds: 60
```

- `radius` 是水平半径，单位为格，填正整数。搜索受世界边界限制，每次最多依次尝试 8 个候选点，可能异步生成新区块。主世界与末地检查地表，下界在逻辑高度以下查找。落点需要可支撑的地面和两格净空。
- `cooldown-seconds` 是每名玩家成功随机传送后的冷却秒数，填非负整数，设为 `0` 可关闭冷却。传送失败不扣冷却，重新登录不会清除冷却。插件重启后冷却和未处理请求清空。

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
build/libs/TeaNeko-MC-1.8.0.jar
build/resourcepack/TeaNeko-MC-1.8.0.zip
build/resourcepack/TeaNeko-MC-1.8.0.zip.sha1
```

单独构建客户端资源包可执行 `.\gradlew.bat resourcePack`。添加贴图和绑定注解的步骤见[资源包指南](resourcepack/README.md)。ZIP 和校验文件独立发布，只有插件 JAR 放入服务器的 `plugins/`。

需要消除服务端世界中的常驻展示实体时，另按[虚拟展示启动说明](docs/block-rendering.md#独立引导)准备锁定构建的引导包。普通启动仍支持同版资源包，无需在客户端安装 Mod。可选的 [Fabric 客户端独立构建](client-mod/README.md#独立构建)，仅由需要本地绘制的玩家安装到客户端 `mods/`。

已配置[启动保护](deploy/folia/guarded/README.md)的服务器，先登记本轮计划，再在原控制台执行 `stop`。升级前正常停服，按[升级与回退](docs/changelog/MC-1.8.0.md#升级与回退)备份全部世界、玩家、容器、插件数据和数据库，校验成功后再将旧版 TeaNeko JAR 移出 `plugins/`。可执行以下命令复制新版插件。

```powershell
.\gradlew.bat deployPlugin -PserverDirectory="<本地目录>"
```

也可以手动将 JAR 复制到目标服务器的 `plugins/`，首次启动后在 `plugins/TeaNekoMC/application-prod.properties` 配置数据库并重启。启动后执行 `/teaneko` 核对版本。不要使用热重载插件替代完整重启。

[版本配置](version.properties)统一指定 Folia 的游戏版本和稳定构建号，供编译、测试、`plugin.yml` 生成和本地 `runFolia` 使用。Linux 服务器的启动、稳定版更新、离线启动和回退步骤见 [Folia 部署说明](deploy/folia/README.md)。需要让 26.2 或 26.4 客户端加入 26.3 服务器时，可配套安装 ViaVersion 和 ViaBackwards 5.13.2。世界生成与服务端玩法仍以实际运行的 Folia 版本为准。

## JavaDoc 版本规则

- `@since` 表示类型或 API 首次出现的版本，已有值不得因本次修改而覆盖。
- `@version MC-1.8.0` 表示当前实现版本。
- 在本版本首次引入的类型使用 `@since MC-1.8.0`。
- 所有新增或修改的注释、JavaDoc、配置注释和日志使用中文。
