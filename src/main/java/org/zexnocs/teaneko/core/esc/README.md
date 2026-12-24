# ESC 实体、组件和系统

本模块按事件运行一组只读计算。业务层拥有实体和持久数据，在需要结算时传入一份快照。Core 不维护全局实体表，不注册定时器，也不切换线程。

| 类型 | 使用约定 |
| --- | --- |
| [IEscEntity](IEscEntity.java) | 用 `id()` 标识业务对象，用 `components()` 返回本次事件的组件快照。 |
| [EscComponent](EscComponent.java) | 声明持久标识和强类型的值。同一标识复用同一个声明实例。 |
| [EscComponents](EscComponents.java) | `find` 读取可选值，`require` 读取必需值。`with` 和 `without` 返回更新后的快照，`entries` 依标识排序。 |
| [EscSystem](EscSystem.java) | 声明系统标识、优先级、所需组件和计算函数。组件全部存在时才执行，空依赖匹配全部实体。 |
| [EscPipeline](EscPipeline.java) | 初始化时冻结声明、检查同名冲突并排序。业务侧可通过 `dependencies()` 核对已登记组件。 |

## 一次事件

以下片段假定 `entity` 实现 `IEscEntity<String>`，其组件快照已写入同一个 `level` 声明。

```java
var level = new EscComponent<>("example:level", Integer.class);
var bonus = new EscSystem<IEscEntity<String>, Integer, Integer>(
        "example:bonus", 10, Set.of(level),
        (entity, factor, current) -> current + entity.components().require(level) * factor);
var pipeline = new EscPipeline<>(List.of(bonus));
```

在初始化时创建声明和系统。业务事件到达时调用 `pipeline.run(entity, 2, 10)`。若等级为 3，返回 16。没有等级时返回 10。

- 同一事件内优先级从大到小，同优先级按系统标识升序。所有系统读取同一份实体，第三个参数接收上一项的返回值。需要累加效果时从该参数继续计算。
- 组件值应不可变并具备稳定的相等和哈希语义。容器只冻结条目，业务方负责复制嵌套集合。同一标识换用另一份声明会报错。
- 计算失败会向调用方抛出异常，返回空值也会中止这次执行。只在整个事件成功后提交结果。系统可被不同执行域同时调用，勿持有可变会话、世界或随机源。

[作物接入示例](../../../../../../../../docs/crop-esc.md)演示了如何把属性写入种子、让系统参与预测和杂交，以及在背包满时重试。[核心测试](../../../../../../../test/java/org/zexnocs/teaneko/core/esc/EscPipelineTest.java)覆盖快照、排序、冲突和失败传播。
