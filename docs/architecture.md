# 项目结构与扩展边界

TeaNeko MC 当前交付一个 Folia 插件。代码按通用能力、应用装配、平台基础与具体扩展划分职责；内容模块通过声明接口接入同一套服务，不各自创建注册表、容器或调度器。

## 代码职责

| 位置 | 负责什么 | 依赖边界 |
|---|---|---|
| `org.zexnocs.teaneko.core` | 异步任务、按键串行队列、数据库、配置、通用事件与指令契约 | 不依赖 Bukkit、Folia、App 或 MC |
| `org.zexnocs.teaneko.app` | Spring 应用装配与已有应用服务 | 通过 Core 接口使用通用能力 |
| `mc.core.handler` | 将插件启停接到 Spring 与初始化器生命周期 | 只负责装配与资源所有权，不承载玩法 |
| `mc.core.execution` | 执行域切换、玩家目录与安全玩家引用 | 在受控入口访问 Bukkit 活对象，内部玩家句柄保持包内封装 |
| `mc.core.world` | 世界位置快照与方块坐标 | 用位置值连接执行域与业务状态，不持有世界活对象 |
| `mc.core.command` | 指令发送者、平台适配、参数及补全 | 组合 Core 指令契约和 Folia 执行域 |
| `mc.core.content` | 收集独立声明和内容模块，发布完整目录 | 收集发生在初始化阶段，运行期不查询容器 |
| `mc.core.item/block/recipe/menu/machine` | 身份、实例状态、加工与菜单会话 | 各服务维护自己的校验和运行规则 |
| `mc.feature` | 具体扩展的定义、业务状态及行为 | 组合平台契约，平台不反向引用扩展 |

```mermaid
flowchart TD
    Entry[插件入口] --> Bridge[Spring 与生命周期装配]
    Bridge --> Core[Core 通用能力]
    Bridge --> Platform[Folia 平台服务]
    Extension[具体扩展] --> Contracts[内容声明与回调契约]
    Contracts --> Catalog[初始化时收集完整目录]
    Catalog --> Platform
    Platform --> Core
    Platform --> Domain[Global / Entity / Region / Async]
```

图中的箭头表示调用或使用关系。平台通过接口回调扩展，源码不导入具体扩展类。当前没有独立发布某个基础库的要求，因此这些职责仍放在一个 Gradle 工程中；目录划分、依赖声明与生命周期测试共同约束边界。

## 按功能模块组织目录

目录沿用 Core、App 的功能模块规划。服务、扫描器和核心实现通常位于模块根包，独立职责再按需要建立子包。`api` 放对外声明、注解和扩展契约，`interfaces` 放服务协作接口；不为每个模块统一套用 `service`、`impl` 或 `model` 层。

| 模块内部位置 | 归属内容 |
|---|---|
| `content.api`、`item.api` | 内容模块与物品定义接口。 |
| `block.api` | 方块定义、实例身份及交互和移除回调数据。 |
| `block.state` | 按坐标和按放置实例保存字段的状态能力。 |
| `recipe.api` | 配方提供器、原料匹配器、加工声明与库存槽位视图。 |
| `command.completion` | 补全服务及注册表，类型处理器在其 `handler` 子包。 |

分包保留必要的封装关系：执行服务与玩家目录共同访问包内句柄，方块服务与监听器共享事件处理，菜单服务使用按钮内部操作，配方服务创建并提交计划。这些协作类型留在同包，不为了拆目录扩大生产可见性。

业务扩展按 `mc.feature.<模块>` 组织。已有 Home 的服务放在 `feature.home` 根包，指令放在 `command`，名称补全放在 `command/completion`，名称规则放在本模块的 `utils`。业务规则归属所属扩展，平台包不维护具体业务字段或标识分支。

源码阅读入口见 [MC 模块总览](../src/main/java/org/zexnocs/teaneko/mc/README.md)、[平台核心模块](../src/main/java/org/zexnocs/teaneko/mc/core/README.md) 和 [业务扩展模块](../src/main/java/org/zexnocs/teaneko/mc/feature/README.md)。接口签名与接入方式见 [扩展基础 API](extension-foundations.md)。

本轮整理范围与验证结果见 [目录整理记录](plan/old/module-layout.md)。

## 构造与初始化是两个阶段

Spring 构造 Bean 时只连接依赖，内容定义可以持有运行服务引用，但不能在构造器中调用尚未就绪的运行入口。`FoliaContentCatalog` 保存 `ObjectProvider`，等初始化阶段才展开声明。这样一个方块定义可以注入 `FoliaBlockService` 请求唤醒，而该服务的构造器不再同时展开全部方块定义。

`@TeaNekoInitializer.dependsOn` 声明启动依赖。扫描器先验证依赖存在且无环，再按依赖排序；只有依赖已满足时，才用 `priority` 与稳定类名顺序决定先后。可选组件失败时，其消费者不会继续运行；必须组件无法启动时，已成功组件逆序释放。

定义收集、物品注册、配方编译与方块事件接入分别完成自己的校验。任一注册表只有构造完成后才发布，不通过高频查询补做扫描或重试。

## 内容模块组织

一个 `IFoliaContentModule` Bean 可以贡献相关物品、方块及配方。参数化定义可以共享实现，由模块提供不同参数。独立的 `IFoliaItemDefinition`、`IFoliaBlockDefinition` 和 `IFoliaRecipeProvider` Bean 仍使用同一收集入口；同一对象不要同时以模块成员和独立 Bean 重复登记。

模块只负责声明。实例状态放入自身命名空间的字段，运行资源由其拥有者释放，配置和数据版本由具体扩展维护。模块方法不能在内容目录收集时调用物品、方块或配方的运行服务；配方生成方法在物品注册完成后调用，可以创建带身份的产物。

## 实例数据与世界表示

物品类型、方块放置实例和业务状态各有独立身份。普通原版方块是世界中的载体，区块 PDC 保存身份与字段，平台不要求附加显示实体。

```mermaid
flowchart LR
    Item[实际放置物的单个副本] --> Placed[放置回调]
    Placed --> Instance[独立实例 ID]
    Instance --> State[扩展拥有的实例字段]
    State --> Loaded[加载与按需唤醒]
    State --> Drops[破坏前准备掉落]
    Drops --> Removed[确认事件后解除身份与清理]
```

`FoliaBlockField` 适合确实属于坐标的字段。`FoliaBlockState` 用于一次具体放置的数据，写入前核对当前实例，旧实例的读与清理也不会命中新实例字段。字段归属不等于跨系统事务；扩展仍需处理自己的格式版本、失败回滚及世界存档边界。

## 当前扩展范围

当前提供响应式库存菜单、铁砧输入、书本确认和前端模板管理，以及借用库存上的加工计划与提交、实例生命周期和按需唤醒。模板编辑器只编辑图标副本；让玩家真实存取材料仍需要独立解决库存权威副本、跨区域交接、离线回收和恢复协议，不能仅解除点击取消。区块级批调度同样需要单独的工作量限制与实机测量。

菜单按 `api`、`anvil`、`book`、`template`、`editor` 和 `command` 分工：库存布局共用会话服务，原生输入及书本确认分别管理其实际生命周期；文件模板只包含外观，代码声明负责行为。接口与管理流程见 [菜单文档](menu.md)。

具体接口、初始化顺序和接入示例见 [扩展基础 API](extension-foundations.md)。
