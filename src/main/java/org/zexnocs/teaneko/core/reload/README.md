# 扫描结果与重载

[ReloadService](ReloadService.java) 负责发现和调度可重载组件。[AbstractScanner](AbstractScanner.java) 负责单个业务索引的发布。[通用扫描器](../scanner/README.md) 只提供发现能力。

## 新增业务扫描器

1. 在所属功能包中继承 `AbstractScanner<S>`，用 `S` 表达一次发布所需的全部索引。
2. 在 `scan()` 中用局部变量收集声明、验证唯一性并冻结集合。映射内的列表或集合也要冻结。
3. 查询一次只读取一份 `snapshot()`，同一次查找需要的主索引和辅助索引都从这份快照获取。

可参考 [物品元数据双向索引](../database/itemdata/metadata/ItemMetadataScanner.java)、[事件继承与优先级](../event/core/EventHandlerScanner.java) 和 [指令清单与别名](../command/CommandScanner.java)。

| 时机 | 行为 |
|---|---|
| 首次 `init()` | 同步构造，成功后通过一次引用写入发布结果。已有快照时再次初始化不重扫。 |
| 首次失败 | 没有可读结果，查询报告未就绪。修复后可显式初始化或重扫，查询不会触发重试。 |
| 显式 `reload()` | 同一实例串行构造，新结果发布前，读取方仍可使用原快照。 |
| 重扫失败 | 错误向调用者传播，继续使用上一次完整结果。 |
| 扫描重入 | 同一索引已有构建进行时，重复构建抛出 `IllegalStateException`。构建不占用读取锁，已有快照仍可查询。 |
| 修改旧子类 | 将 `_clear()` 与 `_scan()` 中的工作合入 `scan()`，移除原地清理已发布集合的步骤。 |

## 重载顺序和范围

`ReloadService` 在 Spring 首次发布 `ContextRefreshedEvent` 时发现组件。此时构造器可安全注入 `IReloadService`，依赖扫描结果的操作应放到初始化或其后。需要更早注册映射的 WebSocket 配置显式初始化客户端索引。

- 按 `IReloadable.getPriority()` 降序初始化。优先级相同的已发布条目保持顺序。发现阶段读取优先级失败会撤销本轮占位，保留期间独立注册成功的组件。
- Spring 组件的 `init()` 失败会记录错误，保留登记供显式重载恢复。`addReloadable` 先按对象身份占位，初始化成功后合并发布。重复登记同一实例会失败，动态初始化失败后可重新登记。
- `reloadAll()` 同步处理批次开始时的快照。回调新增的组件从下轮参与。单个组件的运行时异常不阻止其余组件，重复进入同一初始化或重载批次会抛出 `IllegalStateException`。
- 初始化、重载与扫描回调均在锁外运行。关闭后停止派发，组件本身由容器或创建方关闭。

每个扫描器独立发布。依赖方可通过优先级排在提供方之后，例如指令说明在指令索引之后加载。调用方应在允许扫描的低频阶段执行重载。Folia 启停依赖按 [初始化器契约](../../../../../../../../docs/extension-foundations.md) 单独管理。
