# 声明发现

通用扫描器在单例创建、初始化或显式重扫期间使用。指令、补全和事件回调直接查询所属模块的索引，发布约定见 [扫描结果与重载](../reload/README.md)。

| 入口 | 用途 |
|---|---|
| [IBeanScanner](interfaces/IBeanScanner.java) | 在 Spring 容器中按类型或注解取 Bean。通过 `getBeanClass` 读取目标类上的声明，调用仍使用原 Bean。 |
| [IClassScanner](interfaces/IClassScanner.java) | 在 Spring Boot 自动配置包中发现普通具体类，适用于事件类型与物品元数据。 |

[BeanScanner](BeanScanner.java) 在联合查询中校验目标类型与实际 Bean 是否满足接口约束。注解与接口不一致时报告注册错误。[ClassScanner](ClassScanner.java) 使用当前应用上下文的资源加载器及类加载器，候选类加载失败时终止本轮扫描。

新增声明时将其放入应用的扫描根，在所属功能包内实现识别、去重、排序与索引发布。需要依赖注入的对象应来自容器。可参考 [任务阶段](../actuator/task/TaskStageScanner.java) 和 [配置检查器](../database/configdata/scanner/ConfigFieldCheckerScanner.java)。
