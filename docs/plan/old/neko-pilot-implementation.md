# MC-1.8.0 工坊实施与验证

2026/12/25 开始。[总计划](neko-pilot.md) · [架构约定](neko-pilot-architecture.md) · [生产](../../schema/neko-pilot.md) · [物流](../../schema/neko-pilot-logistics.md) · [美术清单](../../schema/neko-pilot-art.md)

## 分工与进展

主开发负责平台、工坊实存与交付、栽培盆六品、田间接入、面板公共资源、集成和实测。副开发负责 `workshop/logistics`、三机与两零件、物流文案、路由、箱桶授权及独立验证。首版无电力，沿用三种母种。详见[开发指南](../../workshop-development.md)、[物流实现和验证](neko-pilot-logistics-validation.md)。下列时间为本地 2026/12/25。

| 批次 | 主开发范围 | 状态 |
| --- | --- | --- |
| 1 | 操作入口、条件存取、放置与回收 | 已实现。真实 H2、区域夹具、隔离服拆放及重启已验 |
| 2 | 栽培盆、插件、配方和菜单 | 已实现。三种作物取货、四款插件安装和 11 件生存合成已验 |
| 3 | 单机与网络联调、两类交付、渲染 | 已联编。双端 4096 件和权限已验，物流专项见独立记录 |
| 4 | 构建、隔离服双端、生存路线与恢复 | 已完成开发验收，交负责人终审。生存从杂交到首收、拒包回退、启动顺序、满组边界、旁观撤牌、半程救治与 RC11 全量均已验 |

## 共用契约

以下类型位于 `mc.feature.workshop.api`，公共服务通过 Spring 注入。所有读视图都是快照，不能据此直接扣货。物流通过同一入口读写，单机也不另起库存。

- `MachineRef(FoliaBlockPosition position, NamespacedKey type, UUID instanceId, UUID ownerId)`。`StackSample.of(ItemStack)` 保存单件，`item(int)` 还原，`similar(StackSample)` 仅在拥有物品操作的域调用，`maxStackSize()` 读取上限。
- `IWorkshop` 提供 `List<MachineRef> machines(UUID owner)`、可空的 `at(FoliaBlockPosition)` 和 `find(UUID instanceId)`，含离线。`online(MachineRef)`、`pending(MachineRef)`、`long revision(MachineRef)`、`read(ref,String key,Class<T>,T initial)`、可空 `offer(ref)`。`Transfer.Offer(ref,long revision,StackSample sample,int available)`。
- `IWorkshop.submit(MachineRef entry, UUID opId, Function<IWorkshopEdit,CompletionStage<Integer>> work)` 用于自动操作。`submit(MachineRef entry, FoliaOnlinePlayerRef actor, UUID opId, Function<IWorkshopEdit,CompletionStage<Integer>> work)` 用于现场操作。按主人串行、返回 `CompletionStage<Transfer>`。结果字段 `opId()`、`amount()`、`status()` 为 `Transfer.Status.COMMITTED/REJECTED/UNCERTAIN`。动作返回 0 表示撤销，配置成功返回 1，实物交付返回真实件数。只在回调内决定变更，不嵌套提交。异步回调只传不可变值。
- `IWorkshopEdit` 提供 `opId()`、`boolean require(MachineRef,long revision,boolean online)`、与上面同签名的 `read` 和 `offer`、`void write(MachineRef,String key,Object value)`、`boolean take(Transfer.Offer,int amount)`。按同主实例写自有不可变记录，用 Jackson 3，键用 `logistics` 等。显式 `require` 可校验预览版本和在线要求，默认读写也核对当前身份、所有者、修订，离线成员只允许改关系。盆报价与扣减验证同一修订。写入在回调返回后统一提交，失败不提交半份变更。
- 玩家储物槽 `edit.deposit(int slot,StackSample sample,int expectedCount,int max)` 和 `edit.withdraw(StackSample sample,int max)` 返回 `CompletionStage<Integer>`，存入时试算和改槽都要核对选物时的原数量，不能用本次上限替代。只准备可实交数，调用者据此更新仓或盆。最终改槽和回执由公共层执行。同一事务至多一个外部交付。`IWorkshop.authorized(Player,MachineRef entry)` 在玩家域检查当前入口、主人及距离。
- 箱桶由副开发在目标域试算，`edit.external(Transfer.Plan plan,Supplier<CompletionStage<Transfer.Status>> execute)` 只登记执行器。`Transfer.Plan(String endpoint,List<Transfer.Slot> slots,int amount)` 保存实际端点与数量，`Transfer.Slot(int index,@Nullable StackSample before,int beforeCount,@Nullable StackSample after,int afterCount)`。`execute` 在持久化保留后只调用一次，目标域再验身份、授权、槽位及改槽，成功返回 COMMITTED，明确未动或恢复完整为 REJECTED，异常不明为 UNCERTAIN。副开发按目标串行后进入主人队列。
- `IWorkshopObserver.changed(MachineRef ref, Change change)` 由独立 Bean 实现，`Change.LOADED/UNLOADED/UPDATED/REMOVED`，异步通知。`IShipment` 为副开发实现的唯一 Bean，`FoliaMenuButton button(MachineRef planter,FoliaOnlinePlayerRef player,boolean textured,Runnable back)`，提供出货摘要和改选入口。盆六个 ship 键由主开发注册。
- `WorkshopMachine` 为抽象方块定义，同时实现 `IFoliaBlockViewProvider`。构造 `super(IWorkshop workshop, NamespacedKey key)`，初始手持方块与载体统一用 `Material.GLASS`。子类实现 `public void open(MachineRef ref,FoliaOnlinePlayerRef player,boolean sneaking)`、`public FoliaBlockView view(Block,FoliaBlockInstance)`，按需覆盖 `public boolean removable(MachineRef ref)` 默认允许空机拆除，由公共层验权和未决。`workshop.at(...)` 取当前实物快照。独立 `IFoliaBlockViewProvider.label(Block,FoliaBlockInstance)` 可返回私有仓牌。
- `WorkshopIcons.icon(String name,Material fallback,boolean textured)` 用美术清单 `menu` 的短名或完整路径取得图标，返回 `ItemStack`。复用 `neko_tech` 分类，物品身份为 `teaneko:` 后接无斜线短名，模型按清单使用完整路径。工作站声明按本批工作台限制接入。

## 运行约束与已修问题

- `WorkshopPlots` 在同一世界用水平跨度判断任意 16×16，跨 Y、跨区块和跨放置者一起计数。`WorkshopPermits` 提前写区块许可，放置事件内只预留，未就绪则拒绝且保物。启动从库存目录恢复离线位置，再核对区块字段。
- 启动先核对目录、已加载区块和全部观察者，完成后统一开放操作、自动结算和物流。异步补扫或观察者初始化失败则保留方块保护，停止工坊写入。到期结算和普通请求共享同主队列。读候选调用 `edit.offer`，包括当前无产品的盆。首次汇收前调用 `requireLoadedSet()`，绑定启动补扫就绪和同主装卸代次。未就绪时先登记等待的目标，`IWorkshopObserver.ready()` 只在补扫成功后发一次。手存在工坊整体就绪后不需要比较各盆。
- 现场选物先看原整叠数量，再按本次上限试算，最终改槽前复核相同样品和原数。预留后、玩家回调开始前取消可安全撤销，迟到任务失去执行权。回调已开始却无法确认结果时隔离，已有明确结果时按实际回执结算。
- 正常拆空机由平台验权、验空、预留并撤销原身份。区块字段从放置凭证切换为含原修订和操作号的 `remove1`。同主关系清理、移除机器和写回收号一起提交。重启只续办原修订，已有同号回收记录仅清旧标记，所有恢复路径都不补掉落。
- 首次同坐标拍摄发现旋转后机身偏移。修正组合展示绕格心旋转的平移量，盆内六种形态各八段按原图缩放 0.86 并抬高 9/16。仓牌实拍发现黑字与深绿底反差小，仓牌改浅色字，菜单原数字阴影不变。

## 自动验证

以下批次可能包含相同用例，分别计数。最终以标准全量任务为准。

| 阶段 | 实际证据 |
| --- | --- |
| 方块与配方 | 独立定向 43 项通过，含同坐标嵌套事件、放置或拆除被取消、合成台限制。派生模型测试逐一核对 48 组入口与引用 |
| 初次集成 | 03:21 独立工作目录强制重编后 9 组 67 项通过。依赖守卫从本轮 class 读取，额外按相同嵌套规则扫描 929 个类型，未报告循环 |
| 放置、实存与定品 | 03:30 五组 71 项全过。`WorkshopStoreTest` 15、`PlayerSlotsTest` 9、`PlanterPanelTest` 6、`DeliveryRoundTest` 18、`TeaNekoResourcePackGeneratorTest` 23 |
| 启动门控 | 03:38 五组定向 51 项通过。`WorkshopLifecycleTest` 验证补扫完成前不可操作，补扫或观察者失败均不能放行，正常启动先通知就绪再发布在线机器。隔离服 `natural-rc5-033914.log` 03:39:26 仅有一条完整就绪消息 |
| 全量构建 | 初次使用默认测试堆时第 1009 项出现 `Java heap space`。单独增大测试堆至 1 GB 的对照轮为 1017 + 4 项通过。修正测试夹具保留图标模拟对象的问题后，03:47 根项目默认堆强制重编，主测试 1021、引导测试 4，零失败、零跳过，另查 933 个含嵌套类型未报告依赖环 |
| 放置许可回收 | 03:52 独立重编 20 组 215 项。核对预热中卸载、回收中重新预热、旧许可写入冲突、未决占位阻挡邻区、末个占位释放与新登记并发，及工坊、方块、工作站和模块边界 |
| 受控故障 | 真实内存 H2 配合模拟 Folia 区域、玩家和区块。覆盖改槽前断线、执行中取消、已取得结果后取消、同号重放、事务回滚和未决重启冻结。阻塞同主队首，拆另一空机，正常关闭队列，首次恢复只清一次关系，第二次恢复仅清旧标记，原位置可再使用 |
| 首次汇收 | 交换 7 支穗、3 份小麦的加载顺序，异品都留盆。候选在提交前上线、半程结算仍空、卸载和手动存入分别验证。详见[物流验证](neko-pilot-logistics-validation.md) |

## 缓存清理启动顺序

[隔离启动记录](../../../deploy/folia/guarded/exercise.md)中出现清理任务抢在阶段索引首扫之前执行。旧 `CacheCleanupTask` 在单例初始化期间登记，`TaskStageScanner` 在 Spring 刷新事件里才发布快照。调度先启动时，任务链会读到未就绪状态。

- `CacheCleanupTask` 改由现有 `ReloadService` 在任务阶段扫描器之后初始化，读取已发布状态，首次成功只注册一次。首扫报错仍正常报告。显式重载成功后才补登记，后续重载不重建定时器。任务链未改，未触发懒扫描，生产周期不变。
- `temp/pilot-main/cache-order-red.xml` 在旧实现确定性复现两项失败。修复后 `cache-order-chain.xml` 五项通过，含刷新事件前调用实际定时器、刷新后经过真实任务链清理、首扫失败、显式恢复、重复重载和关闭。连同任务、扫描和模块边界 44 项通过。
- 同一隔离存档的压力对照临时将缓存清理周期、定时器调度间隔均设为 1 毫秒。旧 `order-bootstrap-fast-rc7-035447.log` 实际记录 25 次未就绪错误，随后仍有启动完成、工坊就绪和退出码 0。修复后 `order-bootstrap-fast-rc8-035617.log`、`order-standard-fast-rc8-035637.log`、`order-bootstrap-normal-rc8-035658.log`、`order-bootstrap-fast-rc8-035720.log` 四轮均正常停启，含两种入口和默认周期。每轮有且只有一次工坊恢复就绪，无错误或未处理异常。只验应用生命周期，外部启动器另行演练。

## 根工程构建

04:06 开始的 RC11 使用 Java 25、Folia 26.3 稳定构建 31，Gradle 默认测试堆。执行 `compileJava test processResources resourcePack shadowJar foliaBootstrap --rerun-tasks`，18 项任务全执行。主测试 105 组 1034 项，其中工坊 14 组 139 项，含物流 80 项。另有引导测试 4 项。两套测试都没有失败、错误或跳过。额外扫描 934 个含嵌套类型的依赖关系，未发现循环。与前面独立定向测试不累加。

| RC11 产物 | 校验值 |
| --- | --- |
| `build/libs/TeaNeko-MC-1.8.0.jar` | SHA-256 `af48653991f05964676f8a8be6498ddf8bd62b10da3c802a9b01779501fd3b18` |
| `build/resourcepack/TeaNeko-MC-1.8.0.zip` | SHA-1 `033c6ff32b441b437b7bee09dfbe9ea5ee03b27f`，与同名 `.sha1` 文件相同 |
| `build/distributions/TeaNeko-FoliaBootstrap-26.3-31.zip` | SHA-256 `8b3bd949f7ab914665f9103d2e112570e726ed1150bd449edd17fc8b9ec36aa5` |

已查验压缩包完整性和重复条目，插件入口、`plugin.yml` 的 `TeaNekoMC`、`MC-1.8.0`、`26.3`、Folia 支持均正确。无 dev 配置、构建工具或引导实现混入插件。引导内主包与隔离验证的 JAR 匹配。资源包的 252 张物品贴图均为 16×16。按 `pilot.json` 对照 77 个面板图标、11 件物品原图与合成像素、5 份机身模型和图集，均一致。六种盆栽形态各八阶段的 48 组物品入口、模型和贴图引用齐全。

## 隔离服与客户端证据

主开发在 `temp/pilot-main-world` 独立副本中使用 Folia 26.3 构建 31、独立文件 H2 和本地资源包服务。只监听回环。旧世界来自测试存档副本。`temp/pilot-main` 保存每轮冻结产物、服务端日志和 `evidence-HHMMSS.jsonl`。截图目录为 `home-26.3-ViewLeft-vanilla/screenshots` 和 `home-26.3-ViewRight-vanilla/screenshots`，拒包连接把 `vanilla` 换为 `fallback`。客户端为真实原版 26.3 图形进程，以本地驱动操作，无客户端 Mod。以下是测试环境的实际事件与库存，未接入正式服。

| 日志或证据号 | 操作和核对结果 |
| --- | --- |
| `startup-rc1-030407.log`、`craft-rc1-030621.log` | 正常启动旧世界副本。生存工作台竖排三个原料，实际取出栽培盆，一次放下并打开。`craft205-030621.png`、`empty-030621.png` |
| `plant-rc2-031135.log`、`plant-rc2-031234.log` | 以指定合法品系的测试种子分别装入双尾麦、小麦、蒲公英。X 207、208 分属两区块，209 的第三盆失败且保物，冷区块首次未放入。重开仍有一盆，在 228 成功。实看旧田保留 4 / 5 / 2。`growing-207-031135.png`、`oldfield-031234.png` |
| `survival-rc2-031650.log` | 生存工作台逐一合成、取出其余十品，原版材料和测试穗由隔离服提供。簧片与拨轮确实进入下一级配方。放置单品仓并打开。`bench-工坊中枢-031650.png` |
| `stock-rc2-032046.log` | 重启后 36 格装满时 2 穗不扣。腾位后右键一件再连续左键，关窗复核三盆分别取到 2 穗、5 麦、7 蒲公英，与库存相等。取尽时产品格保留预览，按说明和实物数量判断 |
| `modules-rc3-032221.log` | 非空机生存破坏被拦截。预约停机、二次确认立即取回母种。用实际合成的四款插件分别装入。测试耗材分次存 1 和 2，余料未清时不能拆件，全部取回后能拆。定量设 2 轮。`two-started-032221.png` |
| `pair-rc3-032339.log`、`pair-rc3-032726.log` | 两人同服。玩家逐叠存至 1024，再跨重启存至 4096。右键取 1 后为 4095，存回恢复 4096。仓主收到两个私有展示，访客同位置没有这两项，开仓与破坏均失败。`owner-pre-032726.png`、`guest-pre-032726.png` |
| `pair-rc3-032508.log`、`pair-rc3-032936.log` | 分别以不带引导、主人拒包复验。仓牌不发送私有内容，主人仍可从仓中取存。拒包时实际样品图标出现缺图，见 `no-pack-planter-032936.png`，后续复验见 034252 |
| `evidence-033125.jsonl`、`retire-rc4-033212.log`、`bed-rc4-033321.log` | 两轮自然完成后收取 4 穗，取尽不重开。首次脚本过早读取客户端预测槽位，改在重启核实，母种与 4 穗均在。卸回定量，生存打破空罩只捡到 1 台盆，原位重放为空，重启仍为空，原仓仍有 4096。`contrast-033212.png` 复核浅色仓牌 |
| `bed-rc4-033321.log` | 原版火药与骨粉各 16 得基肥 48，8 扇普通栅栏门做 8 架。实际用锄头开 24 格、施肥、种两亲本、搭架，余肥 16。开架可见两侧亲本尚未成熟 |
| `cross-rc4-033517.log`、`natural-rc5-033914.log` | 保留两边双亲，清掉架上其他幼苗，X 300 和 308 自然出现双尾麦。X 300 成熟收下两粒种子、一支穗。实收穗加泥土和堆肥桶制盆，在 X 343 放盆，投入一粒实收母种，余一粒。生长 5、产量 3、抗性 4，首轮显示 9 分 7 秒。见 `natural-300`、`natural-craft`、`natural-run`、`natural-world` 后缀 `-033914.png` |
| `reject-rc6-034252.log`、`evidence-034252.jsonl` | 修复后拒包，核对上半区每个非空槽的物品模型。选取实收种子、装入和取回，小麦盆有母种有货，取一件 13 → 12，已定品的仓 4096 → 4095 → 4096。开窗、选物及刷新全部使用原版模型。见拒包图 `plain-seed-choice`、`plain-crop-207`、`plain-take-207`、`plain-select`、`plain-credit` 后缀 `-034252.png`。下半区真实背包不改模型，未装包时种子仍为紫黑占位 |
| `manual-rc6-034645.log`、`manual-rc6-034734.log` | 访客第一次获穗显示一次引导，重启再次获得不重复。第一次脚本把分两次发的穗当成一叠，未摆满九格，错误配方只以后一次为准。实际 7 支穗、1 粒种子、1 铜锭摆满工作台无产出，点结果格再关窗全部原数退回。`/recipes` 普通玩家逐项看完 11 件做法，右键猫尾穗依次查到拨轮、栽培盆、簧片、单品仓。访客截图 `wrong-wheel-034734.png`、`tech-034734.png` |
| `natural-rc7-034845.log`、`evidence-034845.jsonl` | 跨正常停服和重启按实际经过时间补算，X 343 首收 1 支猫尾穗。玩家实取后原种仍为 5 / 3 / 4，背包还有另一粒及实取的一支，重开无余货，第二轮已开始。`first-harvest-034845.png`、`first-taken-034845.png` |
| `full-rc7-035021.log`、`full-rc7-035110.log` | X 208 装入余下那粒实收种子和工作台制作的施肥Ⅰ。填满背包 36 格，连续四次取种和拆件，机器和背包数量保持不变。重启后两件仍在，腾位后各取回 1 件，复开盆为空。`full-lock-035021.png`、`full-released-035110.png` |
| `reject-rc9-035754.log`、`evidence-035754.jsonl` | 新版拒包再次核对上下半区、选种、取货及存回。面板盆身显示为堆肥桶，双尾麦种子显示为火把花种子，猫尾穗显示为小麦。第二轮自然产生的 1 支穗取到背包后与首收合并为 2 支。仓 4096 → 4095 → 4096。见 `plain-crop-343-035754.png` 和 `plain-take-343-035754.png` |

### 私有仓牌原地撤权

- 副开发在多仓场景报告切到旁观仍能看到仓牌。`mode-rc9-040401.log` 复现，当前仓窗已关，但 32 客户端刻后旧数据中仍有石头和数字。见 `mode-closed-040401.png` 及 `evidence-040401.jsonl`。
- `FoliaVirtualDisplays` 监听未取消的模式变化，绑定当前登录和世界。`FoliaViewSession` 把已订阅区块中本人标牌的重核并入下一次实体域同步。沿用发送前的权限判断，既能撤销，也能原地恢复。不增设轮询。私牌和模块依赖定向 20 项通过。
- `mode-rc10-040511.log` 在同一坐标和视角切换。仓主开仓 4096 件，转旁观后关窗且私有展示清空，恢复生存后自动出现新的图标和 4096，再开仓仍为 4096。见 `evidence-040511.jsonl`、`mode-before-040511.png`、`mode-hidden-040511.png`、`mode-restored-040511.png`。

- `mode-rc11-041150.log` 用根工程正式构建复验，原地切换仍为 4096 → 空牌 → 4096，关窗与开仓正确。见 `mode-hidden-041150.png`、`mode-restored-041150.png`、`evidence-041150.jsonl`。

副开发[双人独立复验](neko-pilot-logistics-validation.md)中，切旁观撤下 4 块牌的 8 项私有展示。恢复生存后显示 1024、999、22、6，访客三阶段均无私有信息。主开发核对独立测试包和 RC11 的 41,602 项归档条目，仅 `FoliaViewSession.class` 因换行产生差异，`javap -c -p` 指令输出一致。

### 满组边界对照

单独复制出 `temp/pilot-limit-world`。仅在停服的副本上用 `LimitState.java` 设置小麦 63 件、蒲公英 62 件、本轮拟产 2 件，开轮时间前移 1 小时。预置部分用于控制边界，未计为自然收获。之后完全由插件、原版图形客户端和正常存盘完成。

- `limit-rc9-040038.log` 首次进入，两个盆都只到 64 件，满组暂停。关窗再开不变。停服只读回查 `limit-040038-saved.log`，均为 `FULL`、64 件、无运行轮次，母种均在。
- `limit-rc9-040132.log` 重启后仍是 64 件。每盆右键一次，背包各多一件，盆内各 63 件，进度从 0% 开始且提示本轮最多放入一件。`limit-040132-saved.log` 确认两盆均为 `RUNNING`、63 件、本轮 1 件，小麦 120 秒、蒲公英 100 秒。见 `capped-207-040132.png`、`resumed-228-040132.png`、`evidence-040132.jsonl`。

### 半程判草与补药

沿用边界存档副本，另外使用新盆。测试品系为生长、产量、抗性各 200、净苗一级的双尾麦，按服务端正常逻辑开轮判草，未改轮次、草级或时间。补药与无插件对照都用 RC11。各次 `rescue-时分秒-saved.log` 是本轮停服后只读核验的数据库摘要。

- X 208 初次探测用直接提供身份的测试插件和药剂，插件实际显示为纸。`rescue-rc10-040619.log` 的驱动按正式合成名等待，安装成功后未命中断言。续测 `rescue-rc10-040720.log` 时首次开轮未出草，见 `rescue-040720-saved.log`。药量实测以下列合成实物为准。
- `dose-rc11-040902.log` 提供试验原料和上述品系，生存合成并放置三盆，其中两盆合成簧片、除草剂和除草Ⅰ，另制一份药投入每盆。`rescue-040902-saved.log` 核对 X 247 无草，X 248 二级草、1 份药，X 265 无插件、一级草，均为首轮。冷区首次未就绪时保留物品，重试成功。
- `treat-rc11-041027.log` 在 X 248 打开时为 47%，同一窗口自动停到 50%，显示需要 2 份、还差 1 份。点击取种未变更实物。`rescue-041027-saved.log` 确认 `WAIT_HERBICIDE`、余药 1、产品 0，轮次仍为 1。见 `observe-before-041027.png`、`need-medicine-041027.png`。

- `treat-rc11-041110.log` 重启仍是 50%、余 58 秒、盆内有药 1 份。玩家用发酵蛛眼、木炭、骨粉和玻璃瓶合成一份药并右键补入。两份一起扣清，进度 50% → 51%，预约本轮后停机。`rescue-041110-saved.log` 回读第 1 轮、已过半程、余药 0、拟收 1、预约停机。X 265 无插件对照在一级草后退化，潜力 21 → 10，三项 200 → 90，无产品，实取一粒退化母种。见 `need-medicine-041110.png`、`medicated-confirm-041110.png`、`unprotected-041110.png`。
- `treat-rc11-041229.log` 再次启动，X 248 已按预约停机。实取 1 支穗，重开可见原种三项仍为 200、净苗一级、产品已取尽。`rescue-041229-saved.log` 核实同一盆仅 1 轮，余药和库存均为 0，状态 `IDLE`。见 `treated-mature-041229.png`、`treated-withdraw-041229.png` 和 `evidence-041229.jsonl`。

## 整体验收与限制

- 副开发已交回三机、两零件及独立实测。两片田汇收、断开与接替、箱桶剩余 5 和 2 件、双人权限和换箱都经原版客户端核对。满仓边界以停机预置库存起步，实交 14 件，取走 5 件后自动再交 5 件，最终仓内 4096 件与背包新增 5 件合计 4101 件。物流测试库 187 项回执中，35 笔实际外部交付均已对号，无未决。详见[物流验收](neko-pilot-logistics-validation.md)。
- 根构建 RC11 上述五轮原版实测各有且只有一次工坊恢复就绪，已核对停插件、保存世界与全局数据、保存玩家和区块文件刷写完成。双端跨区块的实测布局在观察时均由同一 Folia Region 持有，独立 Region 间切换仅有定向测试。拒包可操作面板，背包中的自定义模型仍可能缺图。未实测第三方领地插件和生产 MySQL。
- 隔离服按正常停服再启动验证。外部背包、世界与数据库没有跨存储的共同提交点。断电强杀自动无损、线上数据库和正式服部署均不在上述结论内。异常后需先保留现场、停写核账，部署与回退由负责人和部署器另行复核。
