# 一. Framework 结构介绍

`framework` 放置跨模块使用的基础抽象和小型数据结构，不依赖具体业务模块。

| 子模块 | 作用 |
|:---:|---|
| `bimap` | 双向映射接口和线程安全实现。 |
| `description` | 描述、忽略、掩码注解，用于反射描述或安全展示。 |
| `function` | 可序列化 callable 和无返回值 callable。 |
| `lifecycle` | 生命周期、暂停控制、回调登记与实例发布。 |
| `pair` | pair 数据结构。 |
| [`spatial`](#7-spatial) | 动态 KD 树、最近邻、范围查询和不可变查询快照。 |
| `state` | 状态机接口和带锁实现。 |

# 二. 主要 API

## 1. bimap

| API | 说明 |
|---|---|
| `IBimap<K, V>` | 双向映射接口，支持 key->value 和 value->key 查询。 |
| `LockBiMap<K, V>` | 使用 `ReentrantReadWriteLock` 的线程安全双向映射。 |
| `put(K, V)` | 写入映射；如果 key 或 value 已存在，会移除旧映射并返回被替换的 pair。 |
| `removeByKey(K)` / `removeByValue(V)` | 双向删除。 |
| `entrySet()` | 返回只读快照，避免外部破坏双向关系。 |

## 2. description

| 注解 | 说明 |
|---|---|
| `@Description("...")` | 为类、方法或字段提供描述。`JsonDescriptionUtil` 会读取它。 |
| `@Ignore` | 标记不参与描述生成。 |
| `@Mask("****")` | 标记敏感字段，展示时使用掩码。 |

## 3. function

| API | 说明 |
|---|---|
| `MethodCallable<T>` | 继承 `Callable<T>` 和 `Serializable`，用于从 lambda 或方法引用中提取方法注解。 |
| `VoidCallable` | `void call() throws Exception`，用于数据库事务任务和缓存任务。 |

## 4. lifecycle

| API | 说明 |
|---|---|
| `ILivable.isAlive()` | 生命周期判断。返回 `false` 后对象可被外部移除。 |
| [CallbackRegistry](lifecycle/CallbackRegistry.java) | 按实例注册并返回只注销本次登记的句柄。锁外顺序派发，新增登记从下一批生效，已注销且尚未读取的条目跳过，批次不可重入或重叠。 |
| [RegistrationSlot](lifecycle/RegistrationSlot.java) | 管理单个已发布实例。先占用登记位置，再在锁外创建与绑定。关闭会撤销未完成的登记，绑定失败由原登记者释放本次实例。无独占资源的快照可用 `refresh` 替换，构建失败时沿用旧值。容器借用的兼容服务用 `bindBorrowed` 发布，返回的撤销操作只解除本次绑定，不关闭服务。 |
| `IPausable.pause()` / `resume()` / `isPaused()` | 暂停控制接口。 |
| `ILambdaPausable` | 只要求实现 `isPaused()` 的函数式接口，默认不支持主动 `pause/resume`。 |

## 5. pair

| API | 说明 |
|---|---|
| `Pair<F, S>` | 基础 pair 接口。 |
| `HashPair<F, S>` | record 实现，按 first/second 参与 equals 和 hashCode。 |
| `IndependentPair<F, S>` | 普通不可变 pair，不额外定义 equals/hashCode。 |
| `UnorderedPair<T>` | 无序 pair，`(a, b)` 与 `(b, a)` 相等且 hashCode 相同。 |

## 6. state

| API | 说明 |
|---|---|
| `IState` | 状态接口，提供 `onEnter()`、`onExit()`、`update(long)` 默认方法。 |
| `IStateMachine<T extends IState>` | 状态机接口，支持读取、判断和切换状态。 |
| `LockStateMachine<T>` | 使用 `ReentrantLock` 的线程安全状态机。 |
| `switchState(newState)` | 先替换状态，再调用旧状态 `onExit()` 和新状态 `onEnter()`。 |
| `switchStateUnderExpected(expected, newState)` | 当前状态满足 expected 时才切换。 |

## 7. spatial

[`IMetricPoint<T>`](spatial/IMetricPoint.java) 约定 `double distance(T other)`。使用 [`DynamicKdTree<T>`](spatial/DynamicKdTree.java) 时，实例还要实现 [`ISpatialPoint`](spatial/ISpatialPoint.java)，提供固定维数与从零开始的各轴坐标。索引直接按坐标计算欧氏距离和剪枝下界，覆写 `distance` 不会改变树的度量。不同空间分别建树。

| 操作 | 行为 |
|---|---|
| `add(point)`、`remove(point)` | 按坐标和实例相等性匹配，返回是否发生变更。同一坐标可保存多个不同实例。 |
| `update(removals, additions)` | 在同一批次内先移除再添加，只发布一次。任一侧可传 `List.of()`。 |
| `nearest(target)` | 最近的一个实例，等距任选一个，空树返回 `Optional.empty()`。目标本身也参与匹配。 |
| `anyWithin(target, radius)`、`within(target, radius)` | 前者命中即停，后者返回半径内的所有实例。半径必须有限且非负。 |
| `range(min, max)` | 按各轴上下界筛选实例。范围查询都包含边界，结果不可修改，顺序不固定。 |
| `snapshot()`、`points()` | 前者用常数时间取得固定版本的[查询视图](spatial/KdTreeView.java)，后者遍历并复制全部有效实例的引用。 |

实例须不可变。用实例编号参与相等性判断，旧实例的移除就不会误删同一坐标的替代品。位置改变时用一次 `update` 替换旧值。查询点只需提供相同维数的坐标，可以和存入的点使用不同类型。

```java
record Site(long id, double x, double z) implements ISpatialPoint {
    @Override
    public int dimensions() {
        return 2;
    }

    @Override
    public double coordinate(int axis) {
        return switch (axis) {
            case 0 -> x;
            case 1 -> z;
            default -> throw new IndexOutOfBoundsException(axis);
        };
    }
}

var site = new Site(1, -16, 20);
var index = new DynamicKdTree<>(2, List.of(site));
var view = index.snapshot();
var query = new Site(0, -13, 24);
boolean covered = view.anyWithin(query, 5);
Optional<Site> nearest = view.nearest(query);
index.update(List.of(site), List.of(new Site(2, -16, 20)));
```

**恢复和卸载**按业务持久化有效实例及其标识。启动时用 `new DynamicKdTree<>(dimensions, points)` 一次建树，无需保存树形、包围盒或删除标记。分批加载和卸载时只提交对应实例的差量。需要整树替换时，在读取恢复数据前取得 `snapshot()`，随后调用 `replaceIfUnchanged(snapshot, points)`。返回 `false` 表示原版本已经失效，需要按最新状态重新核对数据。异步加载与卸载还应由调用方校验所属的加载批次。

**并发与维护**采用不可变节点和路径复制。查询不等待写入。每棵子树中，较大一侧超过总坐标数的 75% 或空划分点超过 30% 时，按跨度最大的轴取中位数重构。默认由写入线程完成。第三个构造参数 `rebuildLimit` 可限制常规同步重构的节点数，超过时由调用方在 `needsRebuild()` 为真时安排后台 `rebuild()`。重构遇到并发修改会放弃旧结果。过深的路径仍会同步重构。索引不创建线程，也不持有执行器。

查询通过子树包围盒剪枝，最坏情况仍会访问全部节点。若各实例的作用半径不同，先按最大半径查出候选，再按各自半径精确判断。只检查最近的一个实例可能漏掉更远但覆盖范围更大的实例。

# 三. 使用示例

```java
LockBiMap<String, Integer> map = new LockBiMap<>();
map.put("one", 1);
Integer value = map.getValue("one");
String key = map.getKey(1);
```

```java
public class OpenState implements IState {
    @Override
    public void onEnter() {
        // init
    }
}

LockStateMachine<IState> machine = new LockStateMachine<>(new OpenState());
machine.switchState(new ClosedState());
```

# 四. 注意事项

| 场景 | 说明 |
|---|---|
| `LockBiMap.put` | 新 key 或 value 与已有映射冲突时，会维护双向唯一关系。 |
| `LockStateMachine` | 状态替换在锁内完成，`onExit/onEnter` 在锁外调用，避免钩子阻塞状态锁。 |
