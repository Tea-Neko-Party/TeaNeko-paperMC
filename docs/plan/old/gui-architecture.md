# GUI 重构的架构审查与实施建议

2026/12/25 · 架构咨询，配合 [GUI 总计划](gui-refresh.md) 和[工坊实施契约](neko-pilot-implementation.md)。运行基线为正式版 MC-1.7.0、Folia 26.3 #31、原版 Java 客户端 26.3。MC-1.8.0 工作区正在并行实现，开发中的接口与正式运行结果分列。

> 本文保留设计阶段的原型数据、待验证项和建议。已交付的实现及后续实测以[集成验收](gui-refresh.md#发版候选复测)和[菜单扩展文档](../../menu.md)为准。

**刷新先行。** 用户在同一页停留时，提交后的数据变化只通知正在看相应内容的人。重新读取最新快照，在玩家实体域更新变化的槽，保留当前窗口、页码和点击保护。第一组验证用两人看同一块田、其中一人离线后传送页自动更新，以及无人点击时栽培盆成熟。这条路径只用服务端现有 API。

**外观先验证原版资源包。** 在原生箱子标题里用独立字体画本页上半部，保留下半部背包、真实槽位、鼠标、提示和原版点击协议。三行育种田、五行盆、六行收集器、单品仓、中枢和出货详情各用独立图。未加载合适资源时用可操作的普通箱子。已有 Mod 先走同一方案。独立原型服的五行盆已有实机画面。正式插件、完整资源包及发布版 Mod 的组合仍须验收。

[证据](#证据和适用范围) · [更新路径](#从数据变更到同窗更新) · [菜单接入](#首批接入点) · [原版原型](#原版箱子的独立外观) · [资源与回退](#资源声明和回退) · [Mod 与 Mixin](#可选客户端和-mixin) · [交接](#并行范围和验收) · [玩家菜单、配方与选物](#增补-玩家菜单配方图鉴和选物页)

## 证据和适用范围

| 证据 | 已经确认 | 尚不能据此确认 |
| --- | --- | --- |
| [正式发布与隔离服记录](../../changelog/MC-1.7.0.md)、[有包](../../images/field-stats-numbered.png)与[无包](../../images/field-stats-vanilla.png) | 本次复核正式 JAR 与 ZIP 的 SHA-256，均与发布记录一致。ZIP 摘要 `ab403dd5e8e2c46138449038f9ea6242c32cac37` 和 JAR 内置值一致。旧包没有独立字体。此前用正式产物两名 26.3 玩家同时看同批作物，接受和拒包读数相同，均未取走展示物 | 旧验收验证了打开时读数和物品保护，没有证明停留后自动更新或新背景已显示。线上启用和玩家进入记录也不等于界面验收 |
| 负责人[正式版双人复现](gui-refresh.md#双人对照) | 复核 `temp/leader-gui-180` 的 `old2-1798137985984155100.json`。一人收包、一人拒包。上线后窗 1 名单没变，同田播种后窗 2 仍空，重开窗 3 才有小麦但悬停进度停在 2%，下线后窗 4 仍列旧人。四次观察分别为 3281、3281、3282、3313 毫秒 | 观察时长仅供复现。四项结果不覆盖所有业务 |
| 负责人响应式中间包的阶段记录 | `reactive2-1798138402844147400.json` 的 JAR 与 ZIP 摘要分别与 `temp/gui-reactive-smoke` 的本次产物相符。窗口 1 上线更新，窗口 2 播种后原位显示小麦、约 118 秒变 117 秒、邻田变化保留确认、成熟撤下 8，点击原位未改变作物。窗口 3 下线更新，窗口 4 加家、删家更新 | 记录标为 `interim`，该次停服前最后记录是同窗删家，缺少 `complete`。未凭这份记录认定返回主菜单、其他页面隔离、工坊或完整集成通过 |
| 负责人独立原型服与本次截图复核 | 本地 #31 的 `GuiProbe` 单独开原生五行箱子。对照同一张[栽培盆原图](../../schema/sketches/menu-skins/planter.png)，四组收包截图中每组的 15,564 个背景样点全部匹配。拒包为普通窗口。见[原型复核](#五行栽培盆的游戏画面) | 该原型使用独立测试插件及临时 ZIP。没有验证正式插件的权限、库存、包识别及其他五个主题 |
| [版本声明](../../../version.properties)与本机隔离服缓存 | 本次核对稳定 #31 启动包 SHA-256 `c6c4db65d72cad13f3c6b3ebb994298c787db4b71e849ce44153876b349a086e`。客户端 SHA-1 `e877b6a07acd633fb3bb475002175cec036e7b87`，与本机版本清单相同。客户端协议 777，资源格式 97.1，Java 25 | 仅对这一组版本给出下文的坐标和入口名。跨版本协议转换、客户端替代字体和其他界面 Mod 都须单独验证 |
| 本次原版字体加载实测 | 校验客户端及其 69 个依赖的清单摘要。用客户端自带 `GlyphProviderDefinition.Conditional.CODEC` 解码，调用实际 bitmap、space 加载器和字形度量，测量不同高度与右侧透明列。见[原型数据](#字形测量) | 使用内存测试输入和度量回调，没有启动图形渲染、连接正式服或测试新 GUI 的鼠标输入 |
| [菜单契约](../../menu.md)、[平台测试](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuServiceTest.java)、[模板测试](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaTemplatedMenuServiceTest.java) | 正式版有同窗更新、关闭、按钮保护、异步动作及模板重载。下文按 `98601bc` 与本轮在编工作区分别核对 | 既有测试不能替代新订阅、真实并发、真实资源包和客户端图层测试。本稿没有把开发中代码计作已发布功能 |

## 从数据变更到同窗更新

### 问题定位

- 正式版 [FoliaMenuService](../../../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuService.java) 有 `openForViewer`、`updateForViewer`，也有 [FoliaMenuSession](../../../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuSession.java) 的 `update/replace/closed`。`update` 需要调用方提交完整按钮映射，省略的槽会清空。它不会知道某块田成熟、某位玩家退出或某个仓被取货。布局修订会使尚未启动的旧点击失效。
- 正式版 [BreedingField.inspect](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/BreedingField.java) 在打开前取一次 `plot/neighbors/now/rack`。[CropInspection.prompt](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropInspection.java) 在确认页按原按钮映射构造页面，取消又用 `original` 回填。即使重画这份对象，时间也不会前进。`modify` 的操作前复核仍须保留。
- [玩家传送](../../../src/main/java/org/zexnocs/teaneko/mc/feature/tpa/TpaMenuEntry.java) 和 [家的选择](../../../src/main/java/org/zexnocs/teaneko/mc/feature/home/HomeMenuEntry.java) 分别在进入时取一次可见玩家和家列表。[FoliaPagedMenu](../../../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaPagedMenu.java) 对该批条目分页。仅在旧列表上翻页不会拿到变化。
- [模板服务](../../../src/main/java/org/zexnocs/teaneko/mc/core/menu/template/FoliaTemplatedMenuService.java) 已通过 `onReload`、`refresh(handle)`、`refreshing/nextRefresh` 合并重载。它只知道已接入的模板或显式请求，不能推断其他业务依赖。相同行数和标题更新按钮，结构改变走受会话约束的替换。保留现有重载和编辑草稿隔离。
- 正式版的四次复现与缺少持续的数据来源一致。家列表在中间包另有同窗增删记录。对具体未复现的菜单，依次记录业务提交修订、订阅者命中、读取修订、实体域应用结果和客户端槽变化，确定断在哪一步。没有证据时不把问题归因到 Folia 丢包，也不全局补发 `updateInventory()`。

### 复用并行开发中的入口

本轮工作区已出现 `openSession(player, permission, factory)`、`watchForViewer` 的同步与异步查询重载、`Page`、`FoliaMenuButton.sameIcon`。建议继续完成这一套。原有一次性 `updateForViewer` 留给静态切页。每个页面只保留一个刷新来源管理者，模板和分页适配同一窗口生命周期，不另建全服事件总线。

| 归属 | 只做这些事 |
| --- | --- |
| 业务数据源 | 以本模块已有的稳定身份索引观察者。`subscribe(signal)` 返回本次专属、可重复关闭的 `AutoCloseable`。权威状态和只读快照发布成功后发信号。失败回滚不广播成功。待核、失权、移除、可见性变化本身也属于须重读的状态 |
| 平台窗口 | 每次登录、每个窗口、每次主动换页使用独立身份。页持有读取函数、注销句柄、待刷新位、在途观察阶段和一项可撤销的时间提醒。可用对象身份表示代次。标题、行数、皮肤属于窗口，页号、子视图、筛选、目标和待确认意图属于当前页 |
| Global Region | 注册与撤销监听、初始化依赖、发布就绪状态及关闭。业务初始化器通过 `dependsOn` 声明实际依赖，退出先停接收再关闭页面与通知源，不能把单个玩家的读写调度到这里 |
| Region / Async | 真实方块和区块只通过 [FoliaExecutionService](../../../src/main/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionService.java) 进入对应位置。机器实存读取已发布的不可变业务快照，数据库和纯计算走 Async。通知可来自任意域，只标记依赖变化，不直接访问背包或改窗 |
| 玩家 Entity | 复核本次连接、窗口 Holder、会话、页面、权限、入口和资源状态。按该玩家可见内容建立按钮及提示。动作与显示同时换成当前映射，图标相同也要换掉指向旧目标的动作。只向真正有差异的槽调用 `setItem`，删去的槽明确清空 |

### 生命周期和次序

1. **打开。** 先在实体域建立已验权且不含过期敏感信息的首屏。取得实际打开成功的句柄后先订阅再读取最新值，覆盖开窗到登记间的变化。若首屏来自预读，可只展示不可提交的占位或核验同一修订后使用。登记期间可能同步发信号、关窗或切页。先接管返回句柄，再判断是否应立即注销。业务登记多个依赖时，失败要撤销已登记部分。
2. **合并。** 相同依赖保留一份最新状态。一次通知最多唤起一次读取，同一页至多一笔在途读取和一个待重读标记。读期间再有变化，记录最新修订，完成后合并补读。只在有真实变化时重新调度，不在锁内调业务、等待阶段或递归无限重入。多人订阅同一数据源可共用同修订的只读查询，权限和按钮始终逐连接生成。
3. **防止迟到覆盖。** 查询从登记的页内发起，避免旧请求晚到才调用 `updateForViewer` 占走新页。提交前再次检查当前页身份、请求次序、权限和业务修订。在读完至绘制之间收到新通知，必须保留后续刷新。过期结果不能倒退已提交修订，尤其不能把旧键、旧权限和已拆设备写回。换页取消对共享阶段的观察，不能撤销另一名玩家仍需的查询。
4. **慢读取与点击。** 已受理点击先执行，把外部刷新合并到动作结束。由这次点击发起的换页首屏允许在 `busy` 期间完成，避免点击等待首屏、首屏等待点击。业务动作只依赖真实操作的完成阶段，禁止反过来等待被本次点击压住的被动刷新。高频倒计时更新只重算本地时间，不反复废弃慢查询。若连续通知比查询更快，优先读已发布的最新完整快照。操作资格不明时禁用相应按钮。不要让 `dirty` 永远使首屏无法完成。
5. **显示和动作。** 先校验整页范围并完整构造所有变化图标，再在一次 Entity 回调内写槽并发布动作。绘制期间发生换页或失效须重验。部分写槽抛错时撤销本页动作并受保护地关闭或用完整快照恢复。不能留下新图标配旧回调。首次失败向打开方结束阶段并清理订阅。普通后续读取失败保留最后可信画面并提示，等下一次真实事件。失权、入口失效或无法验证敏感内容时应立即清空或关闭，不能只保留旧画面。
6. **结束。** 主动换页、返回、替换、关闭、被其他插件覆盖、重登、踢出、停用或世界条件失效，按原页身份撤销订阅、提醒、排队绘制和独占工作。`closed()` 可作最终清理，不能只靠它处理同窗翻页。关闭失败保持库存保护、禁用动作。窗口关闭只撤回观察，已经受理的扣物、入仓或异步保存独立完成。最后一个订阅者离开就移除对应条目，旧注销句柄不得删除新订阅。

**合入前重点复核三处竞态。** 这是工作区源码审查结果，尚未判定为线上故障。

- `Page.ready(true)` 会跳过读取中已变脏的异步结果，`first` 只在实际写入后成功。如果每次读取均被新通知赶上，首次进入可能一直等待。正常过期读仍应合并丢弃。持续变动时优先在所属业务提交处发布有修订的只读快照，让页面直接取最新值。若只能慢查，首屏可完成于无危险按钮的明确加载页，并在既有查询终结后补读，失权或关闭即停止。
- `showPage` 先换掉旧页并撤销旧订阅，再等新首屏。新首屏失败前旧图标和动作可能仍在。保留既有静态布局校验失败后旧页可用的语义。动态页若旧内容仍可信则恢复其订阅，否则禁用操作并安全关闭。用主动换页时的原页身份挡住同一窗口内晚到的导航。
- `FoliaChangeListeners.changed/changedAll` 直接遍历回调，`close` 清空登记。验证某个观察者异常不会中断其余通知、影响提交回执，停用时先封住新登记再清空。页面的通知入口只排队，在真实完成阶段记录异常。

**失权与重绘分开。** 可见性、机器移除、身份和授权来源在已知失效时应立即撤销操作资格，不能被慢动作的 `busy` 压住。实体域关闭原会话前要再对连接和窗口，避免关掉玩家新开的普通箱。外部权限插件若没有变化通知，平台无法保证静止页面刚好在撤权瞬间消失。接入其实际可用事件，或在现有导航、提交、时间边界和相关变更时复核。不能把“未收到通知”当作仍有权限的证明。

### 点击始终由服务端裁定

保留 `FoliaMenuService.onClick/onDrag` 的 Holder、服务标识、所属玩家、原事件拒绝、原始槽号、左右键白名单、单动作及修订校验。顶部空白、背景、底部背包、拖动、Shift、数字键、双击、丢弃、鼠标外侧及其他移动路径都不允许拿出展示物。真实存取仍走工坊的背包选择与交付入口。外观、标题文字和客户端上传的物品均不能提供业务身份。

原版点击包携带窗口编号、原版状态号、槽和输入，不携带工坊实例、页面代次或玩家看到的业务修订。服务器可拒绝已排队的旧点击，不能只凭包断定玩家见过哪一帧。自动排序的列表避免把同槽悄悄换成另一可立即执行的危险目标。用稳定身份保留位置或显式二次确认。确认页保存原意图、目标实例、预期版本和数量。邻田变化等不影响原意图的更新可保留确认，相关目标或代价已变则撤销并重显当前预览，不能把“清苗”改成“收获”，也不能把甲仓改成乙仓。执行时仍按真实槽、权限和最新库存复核。

## 首批接入点

本轮可直接复用 [FoliaChangeListeners](../../../src/main/java/org/zexnocs/teaneko/mc/core/execution/FoliaChangeListeners.java) 的按键登记、`changed(key)` 和目录整体变化时的 `changedAll()`。拥有者在停止接收后清空登记。已有通知的接收者快照可能晚到，注销并不能消除这一竞态。每个通知只发失效信号，单页抛错不能使已经提交的生产或存货被判失败，也不能使后续观察者漏收。

| 页面 | 监听什么 | 如何重读及解除 |
| --- | --- | --- |
| 育种田观察，3 行 | [CropField](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropField.java) 的中心及同高八邻位置，包含空位。播种、收取、支架变化、变草、成熟、接粉结果与倒计时起点、邻草减速、拆除和加载变化 | 用世界和坐标找观察者，查询时复核中心实例、架与植株。`change` 在业务变更与关联库存提交成功后通知，`settle` 的空架提前返回、`notifyNeighbors` 的邻田改写和仅时间推进的阶段也要覆盖。只读已加载数据，不能因打开或刷新而多做一次接粉、抽随机或安排生产。中心失效关闭，邻田不可用就去掉该信息。确认取消回到最新观察页 |
| 栽培盆，5 行 | 当前机器实例、出货摘要相关目标、已提交状态、生产阶段和操作待核。选物页再监听本人的相关储物槽 | 复用 [IWorkshopObserver.changed](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/api/IWorkshopObserver.java) 的加载、卸载、更新和移除。在异步通知中按 `instanceId` 派发。`removing` 在事务内，不能提前发布成功。`IWorkshop.revision/online/pending/offer` 按同一修订读，出货受阻与生长分开 |
| 收集器、单品仓、中枢，各 6 行 | 依赖当前来源盆、负责机器、目标仓、成员关系和开关。候选选择页另收范围内新增、移除与权限变化。单机箱桶只收所选目标现场变化 | 在业务侧维护由实例到受影响页面或网络的反向关系。中枢合计须包含所有获准在线成员，不限当前展示页。换网时先登记新依赖、核对拓扑修订，再撤旧登记。重放同坐标设备必须按新实例重新授权。流水结果和库存不能在回调里再次加减 |
| 玩家传送、家列表 | 工作区 [FoliaPlayerDirectory.watchVisiblePlayers](../../../src/main/java/org/zexnocs/teaneko/mc/core/execution/FoliaPlayerDirectory.java) 监听上下线和本人的显示隐藏变化。[HomeService](../../../src/main/java/org/zexnocs/teaneko/mc/feature/home/HomeService.java) 在保存或删除提交后按本人 UUID 通知 | 玩家可见性在本人 Entity 重新过滤。家列表由异步重载取得。保持当前页，删除至不足一页时退到最后有效页，空页保留返回。按钮按玩家连接、家名称及实际版本复核。所有翻页都重新绑定动态页，不能落回旧列表的 `show` |
| 模板、主菜单、物品与配方目录 | 模板只收相应模板变更。目录仅在内容注册表、配置或相关可见条件真正变化时重读 | 主菜单与目录可共用各自主题。内容固定的说明页只处理打开、点击和返回。管理员编辑器、书本、铁砧、漏斗和发射器沿用自己的布局及生命周期，本次箱子坐标不套用到这些窗口 |

**观察和确认分别重读。** 正式版的确认沿用旧快照。并行开发中的 `BreedingField.InspectionPage` 已在进入确认及取消时重建订阅，`Confirmation.valid` 核对架子、空田起点或植株 UUID、成熟和草害。与[版面要求](../../schema/gui-layouts.md#田间观察)对照，中心田未变时邻田仍更新，剪苗遇成熟应主动撤下 8，取消时重取当前合法按钮。过期提交由 `modify` 再查距离、权限、实例和实际状态。界面撤销与提交拒绝分别验收。

**工坊通知要看实际依赖。** 已在开发的 [PlanterPanel.Observation](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterPanel.java) 同时订阅机器变动和 [IShipment.watch](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/api/IShipment.java)。[LogisticsService.Run.signal](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/LogisticsService.java) 对出货额外状态已有实例过滤。审查时普通盆订阅按主人派发，普通物流页按主人加世界派发。一人一般只开一个窗口，这已避免对全服广播，但同一主人另一台无关设备仍可能使本页重读。先用两台互不相干的机器统计读取次数和实际改槽。可在现有业务观察者内保留本页所需的实例集合，对盆保留本机和关联出货来源，对中枢保留成员和拓扑变化。新增候选走范围通知，不能只看上次已列出的候选。无需再造一层全局索引。

**区分背包选物和实际箱桶。** 盆的选物页审查时使用一次性 `updateForViewer`，按键前仍核对格号、数量与组件。若要在原窗跟随拾取、消耗或移空，改用同一个 `watchForViewer`，只在该页监听本人储物槽及入口变动。参照 [PlanterGuide](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterGuide.java) 所用 `PlayerInventorySlotChangeEvent`。本机 #31 的 `ServerPlayer$2.slotChanged` 先核对玩家自有库存，事件的 `getSlot()` 已做槽位转换。不能照搬引导逻辑对移空的忽略。界面写入顶部展示物不应触发背包订阅。原版箱桶另用 [ContainerEvents](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/ContainerEvents.java) 已有的点击、开关、拖动、漏斗、方块和区块事件，在目标 Region 后验。不保证其他插件直接静默改槽有事件，未核实时显示最近一次确认的状态，交付前再读现场。只有实测存在漏报且影响玩法，才考虑在引导层针对已登记端点补发变更信号。

**多人验证不扩大权限。** 选择两人均能看的同一块田验证广播，另用第二位玩家的独立工坊验证隔离。工坊首版只允许放置人操作，第二人不能为了测试成为共同所有者。可用同一份仓储在仓前存取、自动物流交付和中枢查看等多种入口交叉验证。

### 进度只预约下一个可见变化

- 生产计时仍由机器或田自身负责。菜单只借用已提交的开始时刻、运行进度、实际时长、暂停时间和截止点。显示变化时用当前时间推导，不写入生产状态。若到达必须由业务判定的半程或成熟点，先按权威状态刷新，不能在页面上提前揭示草害、增加货物或安排第二次生产唤醒。
- 例如总时长 `D` 毫秒，已运行 `e` 毫秒，十二段进度当前为 `k = floor(12e/D)`，下一段在 `ceil((k+1)D/12)`。显示剩余整秒 `s = ceil((D−e)/1000)` 时，下一次改变在 `D−(s−1)×1000`。只选页面确实显示的、尚在未来的最早边界。百分比、植株阶段或接粉倒计时同理。任一值已达终点就不再为它预约。
- 使用工作区 `FoliaExecutionService.runForPlayerLater`，按剩余毫秒向上折算为刻，最少一刻。实际回调重新验时，落后直接跳到最新显示。每个可见页仅保留一个可取消提醒，数据变化重排，暂停、停机、已满且无计时、换页、离线、关闭时撤回。只显示倒计时的变化复用上次可信快照，不为一秒的文本去跑数据库、全田查询或全网汇总。

## 原版箱子的独立外观

### 为什么选择标题字体

本机 `javap -p -c` 核对了以下生产路径。`ClientboundOpenScreenPacket` 只有 `containerId`、`type` 和 `title` 三项。`ContainerScreen.extractBackground` 根据行数取同一张 `minecraft:textures/gui/container/generic_54.png` 的两段。全局替换会改变普通箱子和其他插件界面。每个菜单单独选择标题组件，能让同一玩家依次打开三张六行机器页时看到不同底图，也能让两个玩家同时看到不同界面。

[现有箱子实现](../../../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenu.java) 能直接传 Adventure `Component`。#31 的 `CraftInventoryCustom` 保存原组件，`CraftContainer` 的窗口视图可返回该组件，`CraftHumanEntity.openCustomInventory` 经 `PaperAdventure.asVanilla` 写进开窗包。若其他插件在开窗事件中替换标题，实际发出的组件可能改变。原型先走正常 API，保持组件样式，不转成旧版颜色字符串，不改原版界面贴图。

`AbstractContainerScreen.extractContents` 在局部坐标中先提交 `extractLabels`，再提交槽位高亮、物品和前景，提示另绘。这支持把背景放在物品下方。实际绘制仍要检查渲染器分层、字形裁切、透明区、鼠标高亮和标题颜色。`CraftInventoryView.setTitle` 走重发开窗包，普通刷新不用该入口。

### 坐标、分区和缩放

取 `r` 为上方箱子行数，`W、H` 为客户端缩放后的 GUI 逻辑尺寸。以左上角为局部原点，居中运算沿用客户端整数除法。槽位编号从 0 开始。

```text
全窗布局尺寸    176 × (114 + 18r)
局部原点        L = (W − 176) / 2，T = (H − 114 − 18r) / 2
独立背景范围    x ∈ [0,176)，y ∈ [0,17 + 18r)
标题文字起点    (8,6)
物品栏文字起点  (8,20 + 18r)
槽号 s          c = s % 9，b = s / 9（取整）
图标左上角      (8 + 18c,18 + 18b)，16 × 16
外框左上角      (7 + 18c,17 + 18b)，18 × 18
```

`ChestMenu.addChestGrid` 规定按钮的槽位。背景不能移动槽位，槽间绘制的刻度也不产生点击区。上半部止于原版下半部开始处，不能多画一行。按[界面规格](../../schema/gui-layouts.md#交给绘画师的坐标)核对主面板和可变列表，标题净空 `x=8…167、y=4…15`。二级列表不能继承会误导操作的固定连线。装饰和底色不携带品种、数量、故障、授权或开关等可变语义。

| 主题建议 | 行数及上部 PNG | 核对点 |
| --- | --- | --- |
| 田间观察 | 3 行，176×71 | 中心 10 在 (26,36)，确认 8 在 (152,18)，原九宫格北向不变 |
| 栽培盆 | 5 行，176×107 | 母种 10 在 (26,36)，产品 16 在 (134,36)，保留十二段进度 |
| 收集器、单品仓、中枢、出货详情 | 各用一张 6 行，176×125 | 同行数不同主题，4 在 (80,18)，45 在 (8,108)，53 在 (152,108) |
| 主菜单与子目录 | 6 行，176×125，可选 | 共用窗口的子页选择适合列表的中性主题。若明确进入另一独立主题或行数变化才换窗 |

以正式版两张 1280×720、GUI 缩放 3 的田间截图核对，逻辑宽 427、高 240，三行箱子上部从物理 (375,108) 开始，首槽图标在 (399,162)，格距 54。实际游戏用客户端的逻辑尺寸和槽坐标，不在服务端读取或假设屏幕分辨率。窗口缩放、奇数宽度和高分屏要重新从客户端原点量。原版侧不改鼠标坐标。

### 字形测量

用一个独立字体文件表示一个背景。文件为 `assets/teaneko/font/menu/planter.json`，字体键 `teaneko:menu/planter`。PNG 为 `assets/teaneko/textures/gui/menu/planter.png`。不同主题用不同字体键，同一组私用区字符可重复使用，无须全局分配新字符。沿用独立原型的路径和字形约定，以下是五行盆、最右列有非透明像素时的原型，供构建器生成。

```json
{
  "providers": [
    {
      "type": "space",
      "advances": { "\uE001": -8, "\uE003": -169 }
    },
    {
      "type": "bitmap",
      "file": "teaneko:gui/menu/planter.png",
      "height": 107,
      "ascent": 13,
      "chars": ["\uE002"]
    }
  ]
}
```

1. 标题根组件留空且不设定私有字体。第一个子组件只含 `U+E001、U+E002、U+E003`，使用对应字体、白色、非粗体非斜体、无阴影。后一个平级组件使用默认字体、明确的标题色和本地化短标题。不要让私有字体继承到中文、物品说明、聊天或原版标签。玩家输入和模板自由文本不解释为控制字形。
2. `space` 的 `advances` 控制书写位置，可参考 [Minecraft 的字体提供器说明](https://feedback.minecraft.net/hc/en-us/articles/4849829699597-Minecraft-Java-Edition-Snapshot-22w11a)。本版实测首字符从 `8` 前移到 `0`。`GlyphBitmap.getTop` 取 `7−ascent`，得到局部 `6+7−13=0`。原图高度等于声明高度时正好一比一。
3. `BitmapProvider.Definition.getActualGlyphWidth` 从右向左找有效列。设最右有效列坐标加一为 `w`，一比一时字形前进 `A=w+1`。第三个字符取 `8−A`，保证随后文字回到 `x=8`。最右列有效时 `A=177`，所以取 `−169`。按实际图验证或生成，不能假定所有 PNG 都等于文件宽度。空白图拒绝出包。
4. 标题字体只在打开时发一次。状态、倒计时、合计和长名称放在槽内及说明中，稳定标题避免正文刷新而标题仍是旧值。标题宽度不足先用短语言键，必要信息进按钮。对中文、其他字体包、强制 Unicode、双向文字和旁白分别验收，私用字符造成可访问性问题时允许用普通标题。

| 本次加载器实验 | 结果 |
| --- | --- |
| 1、3、5、6 行，最右列有效，固定 −169 | 画布高度 35、71、107、125，顶部 0，前进 177，文字回到 8 |
| 同四种高度，右侧空两列，仍用 −169 | 前进变为 175，文字落在 6，稳定复现向左偏两逻辑像素 |
| 1～6 行，右侧分别空 0、2、17 列 | 取前进 177、175、160，对应回移 −169、−167、−152。18 组全部回到 8，顶部 0，底部等于各自画布高度 |

复核方法为 Java 25 加入已校验的 26.3 客户端和依赖，在内存提供精确大小的 RGBA 测试输入，只在指定最右有效列置一个非透明点。用原版 `ResourceManager.open` 的测试实现提供字节，按对应参数加载两种提供器，取 `GlyphInfo.getAdvance(false)`，在 `UnbakedGlyph.Stitcher` 读取高度、顶部和底部。此实验刻意没有上传 GPU 纹理。实际界面须另查标题能否完整通过服务器和客户端、是否盖住图标或被裁切。

随后直接用上述原型的三个字码和客户端解码器读取[田间观察](../../schema/sketches/menu-skins/field_inspection.png)、[栽培盆](../../schema/sketches/menu-skins/planter.png)、[收集器](../../schema/sketches/menu-skins/collector.png)、[单品仓](../../schema/sketches/menu-skins/silo.png)、[中枢](../../schema/sketches/menu-skins/workshop_hub.png)与[出货详情](../../schema/sketches/menu-skins/delivery.png)的六张交付图。三、五、六行分别读出 176×71、176×107 与 176×125。六张最右列均有效，`A=177`，背景起点 (0,0)，文字回到 8。该检查覆盖实际 PNG 的字体加载和度量，下面的实机截图对照只覆盖五行盆。

### 五行栽培盆的游戏画面

复核 `temp/gui-skin-180` 的 `GuiProbe.java`、`probe.py`、`MenuObserver.java`、`lab.py` 和实机截图。原型 ZIP 内的盆图与绘画师交付的 176×107 RGBA 源图字节一致，SHA-256 为 `a036e0fd27c1b9edefc58b38e47d547d58409c5dd7d760b02b1e3a1f58c04927`。独立插件用 `Bukkit.createInventory` 加带字体组件的标题，在 0、13、44 放入测试物品。该插件按自身测试条件拦截点击，不能把这个全局监听或仅看 `hasResourcePack()` 的判断带到生产。

| 1280×720 画面 | 观察与复算 |
| --- | --- |
| 原版缩放 1、原版缩放 2、强制 Unicode 缩放 2、本机 26.3 Mod 缩放 3 | 分别从逻辑原点 (552,258)、(232,78)、(232,78)、(125,18) 取样。排除透明区、标题净空和三件测试物品的邻域，逐逻辑像素取屏幕中心点，各 15,564 个不透明背景样点与原图 RGB 全部一致 |
| 上述各组对照空槽悬停 | 同组无悬停与悬停槽 3 的截图相减，各有 256 个背景样点变化，恰在局部 `x=62…77、y=18…33`。原版缩放 2 的槽 13 悬停图可见物品、数量和提示叠在背景上方，下方背包保留 |
| 拒包缩放 1 | 同行数普通箱子，首、中、末测试物品可见。新主题的 15,564 个样点均未匹配，符合普通背景 |

这些数据验证了本机五行原型的图层和缩放。Mod 组目录实际加载的是 `TeaNeko-Render-26.3-1.1.0-beta.1.jar`，发布的 26.3 稳定版是 `1.0.0`。两者须分开记录。该原型也未启用正式插件的世界渲染协商。

若整张位图在特定渲染设置下不可用，先保留同样的响应式槽位与文本，改用窄标题装饰、分区图标和独立进度物品。不要用大量新增实体、频繁换窗、覆盖公共字体或全局替换箱子来补背景。需要自由布局的需求进入可选客户端评估。

## 资源声明和回退

### 一次声明带出两端

**一个键对应一个页面主题。** 以工作区 [PlanterPanel](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterPanel.java) 先行调用的 `FoliaMenuSkin` 值对象为例，`PlanterContent.PLANTER` 已是 `teaneko:planter`。承载主题的类型只需声明一次，原版、可选客户端和普通标题共用该页。下例说明接入面，不表示跨模块集成已完成。

```java
private static final FoliaMenuSkin SKIN = new FoliaMenuSkin(PlanterContent.PLANTER, 5);
```

- 稳定键决定同名 PNG、字体键和构建产物，行数校验原生布局。在玩家实体域用 `SKIN.title(普通标题, 实际行数, 本连接资源可用)` 选取组件，行数不合不能套图。若多页复用同主题，页面引用同一已注册键。不同主题由新增声明类和背景文件接入。动态物品、动作、语言键、角色可见性及槽位仍属于原页面实现。没有第二份 Mod 注册表。原有普通箱子构造和 `IFoliaInventoryMenu` 扩展继续可用。
- 并行工作区的[构建入口](../../../src/main/java/org/zexnocs/teaneko/mc/build/TeaNekoResourcePackGenerator.java) 已在 [ItemModelResources.read](../../../src/main/java/org/zexnocs/teaneko/mc/build/ItemModelResources.java) 分流 `<命名空间>/textures/gui/menu/<主题>.png`。[MenuSkinResources](../../../src/main/java/org/zexnocs/teaneko/mc/build/MenuSkinResources.java) 校验标识、图像尺寸与有效列，拒绝校样、越界行数和空白图，按原图生成同名背景与字体。物品、方块和菜单图标保留 16×16 限制。按[交接原图](../../schema/gui-art.md)取材。
- **缺图检查需要声明来源。** 值对象能校验传入行数，无法单凭包摘要证明每张图与代码同名。用生成器已收集的键与行数生成一份只读索引，开窗时仅在键和行数均匹配时启用，缺失则报告并退回普通标题。若已有静态声明可参加构建校验就直接复用。确需声明式扩展时可参照 [FoliaMenuIcons](../../../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaMenuIcons.java) 用类级注解提供键和行数，现有 `TeaNekoClassScanner` 读取，运行期初始化生成同一值对象。避免同时维护注解、字段和手写清单。不要为扫描私有字段加载并初始化全部业务类。
- 工作区的 [resourcePackZip](../../../build.gradle.kts) 已增加 `assets/*/textures/gui/menu/**/*.png` 与 `assets/*/font/menu/**/*.json`。集成时验生成目录、ZIP 以及移除原图后无旧输出。用现有 `resourcePack` 计算最终 ZIP 摘要并由 `processResources` 带入 JAR。只读索引若用于服务端绑定就一起内置到 JAR，客户端增强也需要时再同源写入 ZIP。
- 初始化时仅发布完整不可变的主题目录。上层向开窗入口传主题标识、行数、普通标题和按钮工厂。平台在 Entity 选用带字体的标题或普通标题。保持现有 `FoliaMenu` 的单一创建路径。不要按中文标题匹配业务、每次打开扫描注解，或让业务导入 NMS、Mixin、Fabric 类型。

### 连接上能否安全显示字体

**正式版。** MC-1.7.0 的 `FoliaMenuService.prepareSessions` 允许服务端未公布摘要，`hasMenuResources` 还检查 `viewer.hasResourcePack()`。在 #31 中后者只比较连接的最近加载状态是否为 `SUCCESSFULLY_LOADED`。`PlayerResourcePackStatusEvent.getID()` 可识别包，`getHash()` 在这个版本直接返回 `null`。仅靠“某个包已加载”无法判断标题字体是否存在。

**本机 #31 的两个入口。** `ServerConfigurationPacketListenerImpl.handleResourcePackResponse` 更新连接状态，没有派发游戏期带包 ID 的 Bukkit 事件。`ServerGamePacketListenerImpl` 的同名处理会带 ID 派发事件。只监听后者会漏掉进服前加载成功的玩家。工作区已开始在 `prepareSessions` 核对服务端资源包 ID 和发布摘要，`onJoin` 按当前连接读成功状态，游戏期 `onPackStatus` 再精确比对 ID。已使用专用资源的窗口在资源失效时受控关闭。普通标题、文字和原版材料是缺省路径。

**适用前提。** 配置阶段只有一个已知的服务器资源包时，才可以把加入时的成功识别为该包。多包、第三方推送和局部重载后只有在线名单时，不能用一次 `hasResourcePack()` 推断所加载的版本。热重载复用在线连接需要原连接的成功记录或唯一包前提。现有菜单按实际绘制记录资源依赖，开窗和更新都要覆盖，预先构造含专用字形的菜单不能绕过判定。

| 现场状态 | 处理 |
| --- | --- |
| 同一连接，服务端发送的 ID、发布摘要一致，该次包已成功加载 | 可按声明选择字体。实际展示能力与业务权限分别判定。先通过基础包验证，再考虑可选 Mod |
| 仅已发送、已接受、下载中、未回执、旧包、错误摘要、未知 ID、拒绝、失败或未装包 | 普通可读标题、原版材质、完整名称与说明。数量和关键区分在文字中可读，布局与动作保持一致。不开私用区字符，不因无包阻止操作 |
| 新包覆盖、撤包、重载、重新登录或原连接过期 | 先使旧能力失效。按连接和发送代次跟踪，不能把上一版的成功套给重发的同一 ID。证据不全只回退，不能依靠旧静态缓存 |
| 玩家开着普通菜单时资源才加载成功 | 当前窗口可继续普通主题，下一次正常打开启用。不要因资源刚到而打断点击。若特殊标题已显示却失去资源，先停用旧动作，在同一有效会话下受控替换一次普通窗口，或安全关闭后允许重开。保持权限与可恢复的页码，作废旧确认，不能重放点击 |
| 没有独立引导、世界渲染关闭或观察不可用 | 菜单服务可单独运行。已知唯一同版服务端包时可采用入服成功状态，游戏期须匹配包 ID。未观察到首个成功、无法识别多包变更或摘要缺失则用普通标题。客户端本地手动勾选 ZIP 不提供充分服务端证据 |

若须覆盖多包或主动撤包，优先利用引导已经观察到的事实。[FoliaRenderChannel](../../../src/foliaBootstrap/java/org/zexnocs/folia/FoliaRenderChannel.java) 处理服务端 push/pop 与终态，按包 ID 和下发摘要通知 `ready`。`bind` 只允许一个展示订阅。不要为菜单再次调用 `IFoliaDisplayTransport.observe`，这会和世界渲染争用连接。可在现有 [FoliaViewSession](../../../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaViewSession.java) 就绪与断开位置把同包结果发布给共用的连接状态，或者在引导单独提供只读包状态观察。每次仅选择一条权威来源。网络回调只传不可变值，不能读 Bukkit 库存或在通道锁内调用菜单动作。

重发同一 ID 若有多个未终结请求，原版回执无法直接说明属于哪一代。避免同 ID 交叠下发，存在歧义就退到普通标题。服务端也无法证明客户端没用其他本地包覆盖同名字体。保留可独立停用新主题的回退路径，排障时无需停物流或更换存档。

## 可选客户端和 Mixin

### 第一阶段沿用现有客户端

[现有客户端](../../../client-mod/README.md) 的 26.3 稳定版和 26.2 测试版处理世界网格。[IViewPacket](../../../src/renderProtocol/java/org/zexnocs/teaneko/view/IViewPacket.java) 当前 `teaneko:view` 协议 2 的 `Hello` 校验世界外观目录摘要。[FoliaClientChannel](../../../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaClientChannel.java) 与 [TeaNekoRenderClient](../../../client-mod/src/main/java/org/zexnocs/teaneko/client/TeaNekoRenderClient.java) 使用的目录摘要与完整资源包摘要用途不同。旧 Mod 能画世界不代表支持新 GUI。首版不用改这条通道，不要求更新 Mod，也不用在服务器替换客户端的画面类。安装旧 Mod 的玩家照常使用原版箱子和已确认的资源包。

### 只有确需增强时增加能力

| 项目 | 最小实现边界 |
| --- | --- |
| 有价值的增强 | 例如在保持格位的情况下绘制更细的进度、局部装饰、动态分区或缩放适配。若原版主题已经满足目标则到此为止。自由移动槽位、自定义输入和新的业务操作另行评估 |
| 会话协商 | 沿用当前仅在虚拟展示模式下按连接协商的边界。建议独立可选 `teaneko:gui`，只有对端可收发且主动声明支持才进一步交换 GUI 版本、能力集合和主题目录摘要。协议、主题、包或能力不匹配、超时、不支持时继续原版页面。不给 `teaneko:view` 的旧 `Hello` 硬加字段 |
| 绑定窗口 | 先成功打开受保护的原生窗口，再发送与该次连接和真实容器编号绑定的主题、窗口随机标识、页面代次和修订。编号可复用，单独编号或标题都不足以绑定。原生 `InventoryView` 接口未直接提供该编号。确需时在集中适配中于玩家域确认当下受管 Holder 对应的原生容器。未能可靠关联就不增强。客户端确认当前屏幕类型、行数和对应打开次序，过期包丢弃 |
| 绘制与降级 | 先保留普通可用的箱子。客户端只有在收到匹配的当前窗口状态时才绘制附加层。保留原版物品、悬停和鼠标路径，避免背景重复绘制。确认之前不隐藏原有入口。侧通道只携带该玩家已有权看见的展示信息。资源重载、客户端停用、窗口更换、世界变更或断线立即丢弃缓存。恢复只发当前视图，不回放动作 |
| 服务器权威 | 原版点击继续进入同一事件、权限和事务入口。新增消息只用于能力、状态同步和清理，限定消息方向、长度和生命周期，不让客户端提交库存值、目标权限或发放结果。缺增强协议不改变任何实物与存档 |

**Mixin 适用位置。** 服务端 [FoliaConnectionMixin](../../../src/foliaBootstrap/java/org/zexnocs/folia/mixin/FoliaConnectionMixin.java) 已在连接层接入观察。优先复用。若必须关联实际发出的开窗包、撤包或原生容器号，才在 `src/foliaBootstrap` 和对应桥接契约集中适配 #31，限定受管窗口，验证失败退回标准窗口。服务端 Mixin 不能让无 Mod 的游戏新增自定义 Screen、任意碰撞区或每菜单独立的原生底图选择逻辑。

客户端先查对应版本的 Fabric 界面扩展能力，参考 [Fabric 26.3 界面说明](https://docs.fabricmc.net/26.3/develop/rendering/gui/custom-screens)。只有需要精确插入原版背景与槽位之间且现成事件位置不够时，再在 `client-mod/src/26.3` 对已协商的目标 `ContainerScreen` 局部注入，候选点为本版 `extractBackground` 或 `extractContents` 的对应阶段。不要全局拦截其他箱子或覆盖原版点击。26.2 使用自己的版本源集复核，未验版本保持原版。响应式修复和首个资源包原型都可独立交付。

## 并行范围和验收

### 建议的交接边界

以下按[现有工坊分工](neko-pilot-implementation.md#分工与进展)划分可独立交付的改动范围，具体实施人由负责人协调。工坊开发继续，响应式修复可先独立验证。候选名称用于说明边界，已有等价入口直接复用。

| 可独立验证的改动 | 文件范围及交接物 |
| --- | --- |
| 平台刷新及既有页面 | 一处维护 `mc/core/menu/{FoliaMenuService,FoliaMenuButton,FoliaPagedMenu}`、`mc/core/execution/{FoliaChangeListeners,FoliaPlayerDirectory,FoliaExecutionService}`。在 `feature/{home,tpa}` 和 `feature/breeding/{BreedingField,CropField,CropInspection}` 验证真实接入。与主开发约定田间文件的唯一修改人，只共享通知时点和不可变快照 |
| 主开发的工坊接入 | `feature/workshop/api` 保持 `IWorkshopObserver` 和提交语义一致。实存及栽培盆页面提供本机修订、待核状态、下一可见时刻，接出货摘要。用真实产出、暂停及恢复验收，平台不引用工坊枚举 |
| 副开发的物流接入 | `feature/workshop/logistics` 内管理来源、目标、网络和去向的依赖，负责收集器、单品仓、中枢、出货详情和箱桶失效。在联动变更后通知受影响的摘要，验证撤权、卸载和守恒。双方共用页面订阅入口，避免同时改平台 |
| 版面、美术和资源 | 策划维护动作、文案键和[格位表](../../schema/gui-layouts.md)，绘画师维护源图，开发接入 `resourcepack/assets/<命名空间>/textures/gui/menu/`。同一集成方维护 `mc/core/menu` 的主题声明、`mc/build/{ItemModelResources,TeaNekoResourcePackGenerator,MenuSkinResources}` 和 `build.gradle.kts`。单张盆图通过完整包测试后再批量接其他主题 |
| 引导和客户端 | 先验既有引导、普通启动和现有 Mod。只有补充包状态观察或增强绘制确有必要，才单独改 `src/foliaBootstrap`、平台桥接、共享协议及 `client-mod` 的对应版本源集。按已有交接流程由负责人复核，部署器接收已验收的产物和回退条件 |

### 自动验证

1. **页面生命周期。** 复用 [FoliaMenuServiceTest](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuServiceTest.java) 的受控调度、真实入口和可手动完成的阶段。[模板测试](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaTemplatedMenuServiceTest.java) 保持重载、编辑、关闭语义。现有工作区已有双人定向通知、相同图标重绑、旧查询晚到、点击排队与过期窗口测试。补验在订阅内同步通知或关闭、连续几轮查询完成前都写入、新页首读失败、动作中撤权和一个监听者抛错。打开与操作的完成阶段都要在有界时间内结束。
2. **页面来源。** 用 [BreedingFieldTest](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/BreedingFieldTest.java) 的现场变化和可控时间核对同田双人、邻田不撤销原意图、同位重种与成熟撤销、纯时间刷新不再读地块。结合 [Home 生命周期](../../../src/test/java/org/zexnocs/teaneko/mc/feature/home/HomeServiceLifecycleTest.java) 和 [传送服务](../../../src/test/java/org/zexnocs/teaneko/mc/feature/tpa/TpaServiceTest.java) 的既有夹具，从页面入口补验提交成功、回滚、重连、隐藏和末页回退。无需为测试开放生产内部状态。
3. **资源与连接。** 扩展 [生成器测试](../../../src/test/java/org/zexnocs/teaneko/mc/build/TeaNekoResourcePackGeneratorTest.java)，验证新增一个页面声明类与 PNG 即可出包，生成图、字形、覆盖范围和普通图标互不干扰。旧包、另一个包先成功、相同 ID 重发、撤包、旧连接晚到逐项验证。涉及独立引导时，复用 [通道测试](../../../src/foliaBootstrapTest/java/org/zexnocs/folia/FoliaRenderChannelTest.java) 和 [虚拟展示测试](../../../src/test/java/org/zexnocs/teaneko/mc/core/render/FoliaVirtualDisplaysTest.java)。涉及客户端才扩展 [ViewStateTest](../../../client-mod/src/test/java/org/zexnocs/teaneko/client/ViewStateTest.java) 和 客户端资源测试，另验容器号复用、旧代次和无能力回退。
4. **产物。** 实现集成后在 Java 25 运行 `gradlew test processResources resourcePack shadowJar`。按 `version.properties` 核对 Shadow JAR 的入口、生成的 `plugin.yml`、`teaneko-render.sha1` 和最终 ZIP 主题文件。当前为 `build/libs/TeaNeko-MC-1.8.0.jar` 与 `build/resourcepack/TeaNeko-MC-1.8.0.zip`。动引导再跑 `testFoliaBootstrap foliaBootstrapJar`，动 Mod 按[分版本构建](../../../client-mod/README.md)执行各自的 `test jar`。本次架构咨询没有运行这些构建。

### 隔离服可直接复用的工具

- `temp/gui-skin-180/lab.py` 的 `production` 已将独立测试插件与 TeaNeko 正式插件分开，提供回环地址、内存 H2、临时客户端和 ZIP 摘要核对。`probe.py` 检查上部像素、物品悬停和点击后同窗变化。`MenuObserver.java` 可取真实客户端容器号、标题、屏幕尺寸、所悬物品与实际槽位。仅用于隔离服，不能把观测入口打进发行包。
- `temp/leader-gui-180/observe.py` 已有 `1.7.0` 与 `1.8.0` 入口、双人收拒包、同窗断言和田间确认路径。先固定测试产物和隔离目录，和负责人错开共用端口及工作目录。旧 `temp/traits-run-170/numbered_menu.py` 可对照正式数字菜单，保留旧版本校验。测试程序的有界观察与生产调度分开。
- 测稳定版时先验实际 JAR。`temp/merge-check/game-ViewLeft-mod/mods/TeaNeko-Render-26.3-1.0.0.jar` 与 [1.0.0 验证记录](../../client-rendering-validation.md) 的 SHA-256 `b5ee7db8480834bdb36ed3539177b2a92b67bed1bdaa6e9862d91651f84f8789` 相符。另一个 `phase5-proto1` 目录内同名文件摘要不同。按已有 26.2 隔离路径复测跨版本时单列结果。

### 游戏内验收顺序

| 场景 | 应记录的结果 |
| --- | --- |
| 先复做[四项正式版对照](gui-refresh.md#双人对照) | 先保持甲打开名单，乙进退。再由甲看空田、乙播种，甲停在槽 7 看进度。各次数据变化前后分别记录连接、原生容器号、相关槽位、悬停与背包。普通刷新不再开窗。两个有权者同时看田，一人退出另一人仍更新。非相关田保持静止 |
| 乱序与点击 | 切至下一页、返回、重开、撤权、退出重登后才放行旧查询。让旧点击与成熟、换苗、旧确认撤下同时发生。原动作最多完成一次，不能落到新目标。再测左右键、拖动、快捷搬运、热键与快速连点，光标及背包不得收到展示品 |
| 工坊无人点击与守恒 | 按[实机路线](../../schema/gui-layouts.md#不关窗的核对路线)核对盆半程缺料、补齐、满组、箱桶失效、网络离线和待核。两片田示例从仓 4,082、待收 19 开始，先收 14，再实取 5 并自动补回 5。末态仓 4,096、待收 0、背包净增 5，合计 4,101。即使中间帧被合并，实际成交回执须保留。四位数用完整文本 |
| 界面与能力 | 在同一客户端交替打开普通箱、三行田、五行盆及四个六行主题，再由第二人同时打开不同主题。测缩放 1、2、3、自动与奇数分辨率，首尾格、标题、中文、数字、鼠标、下半部与分页不偏。按收包、无包、拒包、失败、旧包、撤包、重载、重连、普通启动和引导启动复测。已装稳定 Mod 也只能看到一套背景，世界显示及点击行为保持一致 |
| 空闲和退出 | 从测试夹具或隔离跟踪统计通知、读数、实际改槽、开窗和未结束任务。无数据或时间变化时无重复查询或绘制。成批变更只影响相关页，纯时间边界不重查库存。最后一人关窗、断线或停用后订阅与界面任务回到基线，已提交交付正常收尾 |

**交付判断。** 同窗更新可先单独合入。独立外观须用实际插件和整包通过收包、回退、对齐和库存验证。单个主题失败只停用该主题，包身份不可信就使用普通菜单。可选增强失败只撤回增强层。以上回退均不修改工坊实存、原版箱子和世界渲染协议。

## 增补 玩家菜单、配方图鉴和选物页

对应[追加要求](gui-refresh.md#用户原始要求)。**按窗口选择底图，按页面选择按钮。** 玩家入口用一张能承载名单的六行图，配方图鉴另用一张能承载目录、配方与用途的六行图。五行盆要同时容纳 36 个背包投影。用标题边饰、两侧轮廓和底色识别所在功能，用现有书本、图标、说明和显隐区分当前在做什么。不要把操作位置、物品轮廓或翻页箭头印死。普通翻页、候选切换、数据刷新均不增加开窗。

### 先分清哪些页面共用窗口

[FoliaMenuSkin.title](../../../src/main/java/org/zexnocs/teaneko/mc/core/menu/api/FoliaMenuSkin.java) 只构造标题。`FoliaMenu.createInventory` 在建库存时带上它，实际打开窗口才会发送给客户端。`update`、`updateForViewer`、`watchForViewer` 和 `FoliaPagedMenu.show` 都只更新按钮。即使子页创建了带新标题的 `FoliaMenu`，只取 `buttons()` 交回也不会换背景。若六行列表覆盖了画给三枚按钮的底板，就会让玩家误以为列表项有预设用途。服务端不能靠改标题字符串解决这一问题。

| 路径与入口 | 同窗实际用槽及切换 | 背景应让开的地方 |
| --- | --- | --- |
| [玩家主菜单](../../../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/FoliaMainMenuService.java) → [家](../../../src/main/java/org/zexnocs/teaneko/mc/feature/home/HomeMenuEntry.java)、[玩家传送](../../../src/main/java/org/zexnocs/teaneko/mc/feature/tpa/TpaMenuEntry.java)、[随机传送](../../../src/main/java/org/zexnocs/teaneko/mc/feature/rtp/RtpMenuEntry.java) | `layout(PLAYER)` 六行。入口按 `@FoliaMainMenuEntry` 可分布到 0–44，49 关闭。名单通过 `watchForViewer` 和 `page(number, this::show)` 重读，满页 0–44，空态 22，导航 45、47、49、53。随机传送同窗确认 21、取消 23 | 0–44 全部可放内容。49 可能是关闭或页码。用轻边饰识别玩家窗口，底行只留分割线。名单按当前权限和可见性重算，不在图上暗示不可见入口 |
| [玩家入口 23](../../../src/main/java/org/zexnocs/teaneko/mc/feature/itembrowser/FoliaRecipeTutorial.java) → [配方图鉴](../../../src/main/java/org/zexnocs/teaneko/mc/feature/itembrowser/FoliaItemBrowser.java) | 左键经 `command = "recipes"` 走既有指令，打开独立六行窗口。直接 `/recipes` 使用同一入口。类别、物品、备选原料每页最多 45 格，导航仍为 45、47、49、53 | 两个独立入口可以有各自风格。图鉴内的 0–44 可能全部占用，分类页不固定画工作台、加工方向、合成框或返回位置 |
| [配方详情与用途](../../../src/main/java/org/zexnocs/teaneko/mc/feature/itembrowser/FoliaRecipePages.java) | 工作台在 4，查看用途时 0 为目标。原料为 19–21、28–30、37–39，产物 34。`CRAFTING_FRAME` 占底行 45–49 等位置，50 返回，51、52、53 翻页和页码。加工页按两组 3×3 放原料与产物，22 工作站，36、44 切组，45、47、49、53 切配方及返回。空结果为 4、22、47 | 底行也不能预印导航。沿用按页出现的无提示边框物品，保留有序空位、无序标志、催化剂、数量及可选原料提示。候选返回保留配方 `index` 和分组 `part`，再返回原分类与物品页 |
| [栽培盆](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterPanel.java) → 选种、装件、补料、确认 | `Page.select` 在同一五行窗口投影储物槽 0–35，38 条件操作、40 提示、43 返回。`confirm` 使用 13、21、23 和 43。`back` 重新订阅主页面 | 前四行整片留给物品，底行 38 也要干净。保留原储物索引和所选样品，不能按筛选后的序号取物。盆到六行出货详情或配方图鉴才跨窗口 |
| [物流窗口](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/LogisticsPanel.java) → [列表](../../../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/LogisticsPage.java) | `Window.show` 沿用同一窗口，`list` 从 9 起最多到 44，顶部 4，底部 45、48、49、50、53 | 主板和可选名单共用窗口时按两者并集留白。物流、工作台、通用分页三种导航不共享固定图案，不能直接把 9–44 留白的出货图挪给从 0 开始的背包 |

### 最小实施改动

1. **沿用两个已有的独立入口。** 在 `FoliaMainMenuService.layout` 只给 `Panel.PLAYER` 绑定玩家主题。在 `FoliaItemBrowser.openRecipes` 用已有 `openForViewer` 借用当下玩家选配方主题。两处先通过菜单服务判定本连接资源，沿用 `FoliaMenuSkin` 和原来各自的权限。不要让管理员 `open` 误用只读图鉴的分支。右键教程、选书和实际执行指令维持原有授权及窗口语义。新主题只增加所属页面的声明与对应 PNG。平台不按入口名或标题分派。
2. **可单独减少返回时的一次重开。** [FoliaMenuLinks.back](../../../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/api/FoliaMenuLinks.java) 实际会关窗再执行 `teanekomc:menu`，当前不保证返回时容器号不变。若本批优化，同一玩家主菜单进入的 Home、TPA 和 RTP 可复用由 `FoliaMainMenuService` 创建的返回按钮，调用 `menus.updateForViewer(click.player(), click.sessionId(), "", viewer -> layout(viewer, Panel.PLAYER).buttons())`。空串回到窗口权限，`null` 会沿用子页权限。原入口及旧页权限仍先验，已撤权则按现有保护关闭。只将这个返回动作给同一主窗的三个入口，不全局改 `FoliaMenuLinks.run` 或跨窗的 `back`。保留现有入口约定和静态扩展。若当期只改美术，保留原有显式返回也不新增换窗。
3. **开图鉴和翻图鉴分开。** `/menu` 到 `/recipes` 已有一次明确打开，保留即可获得两套独立主题和权限。图鉴内部在 `FoliaPagedMenu.page/show` 与 `FoliaRecipePages.show` 更新完整按钮映射。没有必要给每个配方重发开窗包。若以后要求连入口都同窗，就须共用同一底图，并由 [IFoliaMainMenuAction](../../../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/api/IFoliaMainMenuAction.java) 显式进入只读子页，不能同时保留 `command` 声明。[FoliaMenuDestination.bind](../../../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/FoliaMenuDestination.java) 已拒绝这种重复绑定。避免为这一可选优化先改所有入口。
4. **选择和确认单独认定。** 选物订阅当前连接的真实背包变更，重新展示可选物，移空时清槽。选种、装卸、取货、确认前再次核对机器实例、修订、权限、储物格、物品组件和数量。旧选择失效时要求重新选择，确认页不随刷新换绑。返回主界面重新订阅，旧选物页和计时任务失效。只读预览仍走保护槽，不能让底部背包直接变成可搬运的容器。

### 美术与按钮怎样分开

**按所有子页能占用的格子一起校样。** 对照[首批原图](../../schema/gui-art.md)逐格读取 16×16 图标内区，首版盆图 0–35 中有 24 格包含多种底色，确认按钮所在的 21 和 23 各有 11 种颜色，条件按钮 38 有 18 种。六行物流 9–44 有多种底色的格子依次为收集器 30、单品仓 32、中枢 29、出货详情 0。这个计数能指出哪些位置落在原图装饰上。清晰程度仍由实机叠图、悬停和点选判断，多色本身不作为退件标准。

- **把主要装饰移到安全区域。** 在标题文字以外、左右边缘和格间分隔处表现材料与主题。玩家页与配方页把 `x=7…168、y=17…124` 作为可变化的六行内容区。五行盆的前四行占 `x=7…168、y=17…88`，底行还要避让 38、40、43。格内用连贯低干扰底色或统一浅槽，16×16 内让出完整物品轮廓和右下数量角标，不能用复杂插画托住特定物品才看得懂。使用[绘画师的标题与图层约定](../../schema/gui-art.md#图层与定位)，由绘画师统一处理源图。
- **用可撤下的内容表达动作。** 关窗、返回、材料、产物、选中、危险和不可用交给原有按钮图标、独立名称、左右键提示及说明。通用书本沿用页码和分类名。无包用原版图标和同样说明。工作台边框沿用不接收业务动作的原有展示物，只在该页出现。不要给所有空格填占位物，不把每件真实物品和底图重新合成一份模型，不靠大物品跨槽遮盖其他按钮，也不在菜单中额外生成实体。
- **若必须保留整幅复杂机身。** 可在原窗主动进入不同布局时使用一次受原会话约束的替换，再在选物窗口内正常翻页。只有这种明确换版才承担窗口变化，不能在每次刷新时触发。优先让同窗底图兼容子页。已有 Mod 继续显示同一张，未来增强只能在已协商窗口中增加随页面代次撤回的装饰。核心操作必须在没有叠层时也易懂。

### 增量验收

| 验证入口 | 通过条件 |
| --- | --- |
| [FoliaMainMenuTest](../../../src/test/java/org/zexnocs/teaneko/mc/feature/mainmenu/FoliaMainMenuTest.java) | 空名单、满页 45 项、46 项末页、目标离线或重连、权限隐藏、随机传送确认与取消分别检查。若采用原窗返回，针对这一行为调整现有“调用 menu 指令”的用例，断言窗口号、旧页退订、恢复后的入口权限与旧回调隔离。教程、管理和真实传送指令仍走原有验证 |
| [FoliaItemBrowserTest](../../../src/test/java/org/zexnocs/teaneko/mc/feature/itembrowser/FoliaItemBrowserTest.java) 和 [FoliaMenuServiceTest](../../../src/test/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuServiceTest.java) | 分类第二页 → 物品 → 左键配方或右键用途 → 工作台 → 加工与跨组 → 备选 → 逐级返回。对照空结果、首末页、合成空位、45–53 的两种导航。缺乏对应正式配方时用已有夹具。管理员在 `/recipes` 也不能领取，`/itembrowser` 的独立授权和原入口保持 |
| 原版收包、拒包和已有 Mod | 对同一窗口的空态、完整列表和确认页分别截屏。对照带透明边的种袋、深浅色物品、玩家头部、附魔和数量角标。标题框与物品区分开，背包投影用第 0、8、9、35 格和移空场景核对，快速返回和过期确认没有误扣。记录每次主动跨窗口的原因，单纯换页不改变容器号 |
