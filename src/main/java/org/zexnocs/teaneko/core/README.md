# TeaNeko Core 模块总览

`org.zexnocs.teaneko.core` 为应用层和平台层提供通用能力，包含异步任务、定时器、缓存、事件、命令、数据库辅助、文件配置、热重载、日志和基础工具等模块。

Core 仅定义通用能力。应用入口负责扫描范围和装配，平台与业务模块通过这些契约接入。

# 一. 模块导航

| 模块 | README | 主要职责 |
|:---:|---|---|
| `actuator` | [actuator/README.md](actuator/README.md) | 异步任务、任务阶段链、重试、定时器。 |
| `api_response` | [api_response/README.md](api_response/README.md) | 声明式 HTTP API 请求、WebClient 异步响应、响应缓存。 |
| `cache` | [cache/README.md](cache/README.md) | 通用缓存容器、TTL、自动清理和手动清理。 |
| `command` | [command/README.md](command/README.md) | 命令注解扫描、参数解析、权限/作用域校验、命令事件。 |
| `database` | [database/README.md](database/README.md) | 数据库事务任务、EasyData、ConfigData、ItemData。 |
| `esc` | [esc/README.md](esc/README.md) | 实体、不可变组件快照、组件筛选和有序系统计算。 |
| `event` | [event/README.md](event/README.md) | 事件模型、监听器扫描、同步/异步监听器、事件链。 |
| `file_config` | [file_config/README.md](file_config/README.md) | 本地 JSON/YAML 配置加载、模板复制、写回和热重载。 |
| `framework` | [framework/README.md](framework/README.md) | 基础数据结构、状态机、生命周期、函数式接口和描述注解。 |
| `logger` | [logger/README.md](logger/README.md) | 统一日志接口和默认 SLF4J 实现。 |
| `scanner` | [scanner/README.md](scanner/README.md) | Spring Bean、目标类型与普通类发现。 |
| `reload` | [reload/README.md](reload/README.md) | 热重载接口、扫描器抽象类和统一重载服务。 |
| `utils` | [utils/README.md](utils/README.md) | 日期、异常、反射字段、方法引用、JSON 描述。 |

# 二. 依赖关系

```mermaid
flowchart TD
    subgraph BASE["基础层"]
        direction LR
        framework["framework 基础抽象"]
        esc["esc 实体与组件系统"]
        logger["logger 日志"]
        utils["utils 通用工具"]
        scanner["scanner 类型与 Bean 发现"]
    end

    subgraph RUNTIME["运行层"]
        direction LR
        reload["reload 热重载"]
        cache["cache 缓存"]
        actuator["actuator 任务/定时器"]
        event["event 事件"]
    end

    subgraph DATA["数据与配置"]
        direction LR
        database["database 数据库辅助"]
        file_config["file_config 文件配置"]
    end

    subgraph ENTRY["接入能力"]
        direction LR
        command["command 命令"]
        api_response["api_response API 请求"]
    end

    framework --> utils
    logger --> utils
    framework --> scanner
    scanner --> reload
    reload --> event
    reload --> database
    reload --> file_config
    cache --> actuator
    reload --> actuator
    actuator --> event
    actuator --> database
    actuator --> api_response
    event --> command
    database --> command
    database --> file_config
```

图中箭头从被复用的能力指向使用方。任务服务使用缓存保存任务，定时清理由调度模块注册，缓存模块独立管理容器与过期策略。

# 三. 推荐阅读顺序

| 顺序 | 导航 | 说明 |
|---|---|---|
| $1$ | [framework/README.md](framework/README.md) | 基础数据结构、状态机、生命周期和函数式接口。 |
| $2$ | [logger/README.md](logger/README.md) | 统一日志接口、默认日志实现和错误报告入口。 |
| $3$ | [utils/README.md](utils/README.md) | 日期、异常、反射字段及 JSON 描述。 |
| $4$ | [cache/README.md](cache/README.md) | 通用缓存容器、TTL、自动清理和手动清理。 |
| $5$ | [actuator/README.md](actuator/README.md) | 异步任务、任务阶段链、重试策略和定时器。 |
| $6$ | [event/README.md](event/README.md) | 事件模型、监听器扫描、同步/异步监听器和事件链。 |
| $7$ | [reload/README.md](reload/README.md) | 热重载接口、扫描器抽象类和统一重载流程。 |
| $8$ | [database/README.md](database/README.md) | 数据库事务任务、EasyData、ConfigData 和 ItemData。 |
| $9$ | [file_config/README.md](file_config/README.md) | 本地 JSON/YAML 配置加载、模板复制、写回和热重载。 |
| $10$ | [command/README.md](command/README.md) | 命令注解扫描、参数解析、权限/作用域校验和命令事件。 |
| $11$ | [api_response/README.md](api_response/README.md) | 声明式 HTTP API 请求、WebClient 异步响应和响应缓存。 |
| $12$ | [scanner/README.md](scanner/README.md) | 新建业务扫描器时使用的发现入口。 |

# 四. 关键约定

| 约定 | 说明 |
|---|---|
| `TaskFuture.finish()` | `actuator`、`event`、`database`、`api_response` 返回的 `TaskFuture` 链尾应调用 `finish()`，否则异常可能不会被统一日志记录。 |
| 扫描器热重载 | 继承 `AbstractScanner<S>` 并从 `scan()` 返回完整不可变索引，运行期只读 `snapshot()`。 |
| namespace | 多数模块用 namespace 分隔阶段链、配置域或数据域，含义依模块不同，不要混用。 |
| DTO 修改 | 数据库 DTO 通常只读或缓存读；写操作应通过对应 task config 提交。 |
| 配置目录 | 本地文件配置默认位于运行目录下的 `config/`，模板位于 classpath `templates/config/`。 |

# 五. 入口类与配置目录

| 路径 | 说明 |
|---|---|
| [TeaNekoAppApplication](../app/TeaNekoAppApplication.java) | 应用层的 Spring Boot 配置入口。 |
| `_app_config` | 线程池、Jackson、工具类和核心 Bean 配置。本文档不展开。 |

后续新增模块时，建议在对应目录新增 README，并在本文件的模块导航和依赖关系中补充入口说明。
