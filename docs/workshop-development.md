# 工坊开发指南

本文按 MC-1.14.0、Folia 26.3 #31 的八机代码说明。栽培盆、碾磨机、提取机、回收机、单品仓、收集器、转运器和工坊中枢均不要求供电，另有 13 款机身。原四机的[实施记录](plan/old/neko-pilot-implementation.md)对应 MC-1.8.0。玩法见[首玩指南](workshop-quickstart.md)，规则见[生产](schema/neko-pilot.md)和[物流](schema/neko-pilot-logistics.md)。

## 从哪一层接入

所有实现都在 [mc.feature.workshop](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop)。以下路径以该目录为起点。

| 要做的事 | 从哪里读 | 需要保持的约束 |
| --- | --- | --- |
| 加入可放置实物 | `api/WorkshopMachine`、`planter/PlanterBlock` | 用 `MachineRef` 区分世界坐标、类型、实例和放置者。同坐标重放会得到新身份 |
| 注册物品与制作方式 | `planter/PlanterContent`、`logistics/LogisticsContent` | 真实配方、做法和用途共用声明，工作台限定的配方标注 `workbenchOnly()`。图标属于 `neko_tech`，附件的图标不注册成新品 |
| 定义持久数据 | `api/IWorkshopRecords`、`planter/PlanterRecords` | 每个类型和字段只能有一个解码器。保留格式版本，遇未知字段或不一致状态停止处理 |
| 读写库存或设置 | `api/IWorkshop`、`api/IWorkshopEdit`、`WorkshopTransactions` | 预览读快照，真正的修改必须重新校验。同主队列内禁止等待另一笔同主操作 |
| 连接外部容器 | `transfer/PlayerSlots`、`logistics/ContainerTarget` | 先试算并保存槽位前后像，持久预留后在实际端点复核和改槽 |
| 显示进度或仓牌 | `planter/PlanterPanel`、`planter/PlanterDisplay`、`logistics/LogisticsBlock` | 菜单只投影库存。姿态、贴图和网络消息均不能决定存量 |

## 从机身接入到开放生产

- **只有机身。** [机身声明](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/machine/MachineContent.java)登记物品及方块，[记录声明](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/machine/MachineRecords.java)取同一组标识。没有库存字段和工作台配方。保留管理员浏览分类，空置 `recipeCategory`，避免未开放的物品出现在玩家配方页。工作态只作为同一实物的附加模型。
- **开始生产。** 碾磨机和提取机用一套[加工流程](workshop-quickstart.md#碾磨机和提取机)。从机身列表移交时同时移走旧物品、方块、模型和记录声明，沿用原来的物品和机器标识。可缺省的库存字段能读取无字段的旧记录，第一次投料时建立库存。若必须让旧机器一开始就有数据，先做实际迁移，再要求字段必填。
- **按确认即时结算。** [回收机](schema/recycler.md#结算与取回)把规则版本、未满一枚的余量和出口样品及数量保存在同一库存字段。预览锁定原槽、整叠数量、单件样品和机器修订。左键点亮的回收格即确认，重新识别并复核，足量扣料后在同一次提交中写入全部进度和产出，超出出口容量整笔拒绝，领取另走工坊交付。重启核账依据这笔操作固定的三维或阶位重算，不能套用新物种表。无定时进度。拆机条件包括余量为零，机主放弃零头必须另行确认。
- **开放合成。** 工作台的原料与成品同时进入公开配方和用途索引。机器内部按机型区分加工配方，不能放在工作台直接合成。菜单、机身和物流都读取同一份生产库存。开窗、预览和刷新不触发加工。

### 加工机逐份锁料与旧档

[加工库存](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingStock.java)把主料、工艺、成品和截止时刻放在 `processing` 字段。先按字段内的 `version` 判断，不能按插件版本、是否有余料或是否打开过面板推断授权。

| 状态 | 可做的事 | 恢复边界 |
| --- | --- | --- |
| v1 旧批 | 只续原 `remaining`，含已锁但待出口腾位的份数 | 未排余料可退。旧主料未清空时拒绝混投与补料，取走成品不会启动闲料 |
| 新机或已清空主料 | 首次有效接收由 `ProcessingStock.accept` 同笔写 v2、锁一份并定截止 | 保留已有出口，异品或容不下整份时拒收。只读旧档不升级 |
| v2 有料 | `inputCount` 包含在制。运行时 `batch = remaining = 1`，可退数为 `inputCount - remaining` | 手投同品可追加至原料堆叠上限，不重置当前截止。自动补料等空闲 |
| v2 出口堵塞 | 不锁下一份，未锁主料可退 | 玩家取货、收集和直送都由 `withdraw` 按实际腾位重排。仍放不下时继续等 |

[加工周期](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingCycle.java)每份 8 秒。到期扣一份主料、增加整份产物，按原截止接续，最多推进至料尽或堵塞。堵塞期不计入下一份。一次产 3 件、上限 64 时，出口从 63 减到 62 仍堵，减到 61 才从本次取货起重新计满 8 秒。生产由机身到期唤醒和库存变更驱动，关窗不停止生产。

MC-1.14.0 用折星豆演示单料工艺。只在 [ProcessingRecipe](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingRecipe.java) 中登记 `FOLDSTAR_BEAN(GRINDER, "foldstar_bean", Material.PURPLE_DYE, 1)`。碾磨机认收成 `teaneko:foldstar_bean`，每颗免电加工 8 秒，产出 1 份原版紫色染料。种袋、普通纸和菜单回退图标对应的可可豆都不能替代。四参声明只登记机器加工，图鉴、JEI 和收送沿用同一条规则。

[加工回执](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingRecords.java)用 `processing.put_auto` 核对实际接收与首份排期，旧 `processing.put` 只验原 v1 存料结果。新旧退料、取成品都依前态复算。玩家原槽扣减与生产库存变化必须属于同一笔交付，不在完成回调中再启动一笔。

## 新机最少要做什么

从一台只在工坊内部生产的机器开始。停服排空、原版存盘和重启恢复由平台统一办理，扩展不用注册停服监听、开数据库事务或写恢复脚本。需要连接玩家背包时，可以先看[独立新增一台带库存的机器](workshop-delivery.md#独立新增一台带库存的机器)，了解接入范围和实机验证方法。

1. 在自己的功能包继承 [WorkshopMachine](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/api/WorkshopMachine.java)，传入工坊服务和唯一的实物键。实现外观、`open` 和 `removable`。后者负责玩法上的拆除条件，例如要求先解绑。库存验空由公共层另外执行。放置、加载、拆除和交互的公共入口已固定。
2. 注册一个 Spring 管理的 [IWorkshopRecords](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/api/IWorkshopRecords.java)。`machines()` 认领本模块的机型，无库存的控制器也要列出。每种实物只能有一个归属，别的模块可以按需贡献不同名的字段。启动时会比对实物和记录目录。
3. 明确哪些字段含有物品。凡可取回、可交付或会消耗的材料、种子、部件和产品都应由 `Field.inventory` 覆盖。仅设置与关系可用 `Field.setting`。不把物品藏在设置里，平台不能由 Java 类型推断物品含义。

把记录声明放在 `mc.feature.workshop` 的功能子包里，用 `@Component` 或 `@Service` 标注具体实现。独立核账命令会在这个包树中按接口扫描。声明类可以和实物放在同一文件，使用静态嵌套类即可。它的构造、类初始化和校验应只用纯数据，不依赖机器实例、在线服务或当前时钟。这样停服后就能读回同一格式，无需再注册一份恢复器。

下面是[栽培盆记录](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterRecords.java)里的两项声明。新机换成自己的实物键、字段名和不可变状态类即可。

```java
@Override
public Set<NamespacedKey> machines() {
    return Set.of(PlanterContent.PLANTER);
}

@Override
public Map<String, Field<?>> fields(NamespacedKey type) {
    return PlanterContent.PLANTER.equals(type)
            ? Map.of(GROWTH, Field.inventory(State.class, State::empty, State::removable)) : Map.of();
}
```

工厂只在新登记时调用。带工厂的字段是必填项，读取旧记录时缺失会停止恢复，新增必填字段须提前安排迁移。按需创建的记录可传 `null` 工厂，例如[空仓](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/LogisticsRecords.java)尚未定品时没有库存记录。验空规则必须覆盖这个字段里所有能取回的物品，正常拆机和重启续办都要通过。

| 这台机器还要做什么 | 需要实现的部分 | 公共层负责的部分 |
| --- | --- | --- |
| 只改本机设置、在工坊内转移物品 | 在 `submit` 中读写快照，跨机转移先绑定每台参与机器的在线修订 | 同主串行、冲突拒绝、事务回执、停服排空 |
| 按时间产出、向其他机器提供报价 | 实现 [IWorkshopProduction](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/api/IWorkshopProduction.java)，业务按结算点触发 `advance`，按玩法接入物流路由 | 启动核对机型、库存字段及类型，核对报价时效和按量扣减 |
| 向玩家、单箱或木桶交付 | 由持有库存字段的模块声明 `matchesSource` 和 `matchesTransfer`，用下节流程试算 | 预留前与停写核账时复用同一套校验，统一执行存盘、结案和恢复 |
| 新增一种原版存储目标 | 先在公共层补齐身份、独占、正式存盘、冷读和恢复验证，再供机器复用 | 未支持的目标不进入改槽物品流程 |

生产状态实现 `IWorkshopProduction.IState`，提供下一次结算时间、成品样品和件数。无货时用空样品和零件数，无定时任务时用 `Long.MAX_VALUE`。规则只计算 `advanceTo` 和 `takeProduct` 的新快照。字段名字相同不会自动启用生产，也不会自动成为网络成员。

外部交付默认拒绝。来源校验要绑定入口、实际扣货机、请求参数及适用的修订。数量校验要从原状态、目标状态和槽位计划独立核对方向、样品、实际件数和其余应保持不变的字段。一次外部交付只能改变一台机器的一个库存字段。不要用始终返回真的校验器，也不要在校验中访问当前世界或在线玩家，离线恢复仍须得到相同结论。

开发时先对照[记录契约测试](../src/test/java/org/zexnocs/teaneko/mc/feature/workshop/WorkshopCodecTest.java)、[另一种生产机的接入测试](../src/test/java/org/zexnocs/teaneko/mc/feature/workshop/WorkshopProductionTest.java)和[事务测试](../src/test/java/org/zexnocs/teaneko/mc/feature/workshop/WorkshopStoreTest.java)。按本机真实流程核对存取和交付数量。涉及外部交付时，验证计划与实际增减不符会在改槽前被拒绝。实机结束后正常存盘、停服。全项目禁止断电、强制中断和反复重启测试。

## 让一条现有做法可登记为中枢样板

MC-1.14.0使用[原工作站声明](../src/main/java/org/zexnocs/teaneko/mc/core/recipe/api/FoliaStationRecipe.java)和已发布的公开配方目录。扩展同类做法时，只在原声明上调用 `allowPattern(1)`，参见[硝磷基肥与杂交架](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/NekoCrops.java)。无需向中枢或客户端另交一份配方表。

- 先确认原料逐格完全消耗、无容器返还和额外副作用，产物和件数固定。首批接受无序合成，每格一件，最多有一个格子提供多种替代。用料和成品都要能在单品仓中堆叠。同一声明上的 `workbenchOnly()` 和样板许可互斥。
- [HubRecipes](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/HubRecipes.java) 对照公开条目和原声明判断资格。真实仓物要同时符合原料匹配器和登记时所选品样。扩展新门种可随原配方出现，旧样板仍只用原来选定的门种。
- [缺料查上一步](workshop-quickstart.md#缺料时查上一步)沿用已授权中枢的同一帧库存和样板。`HubCraft.View.sourcesFor` 按完整品样匹配其他有效登记的产物。新增可登记做法无需另配前后关系。菜单只为确有缺口的原料开放一步查询，每次制作独立选仓、预览和提交。
- 做法兼容版本跟随制作语义。修改消耗、产出或替代规则，导致旧选择不能按原意执行时，提升该版本。变更语言或界面时保留原版本。移除许可或使旧样板失效后，保留机主撤销的入口，不能替换旧登记的原料或产物。
- [HubStock](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/HubStock.java) 为查货和合成提供同一批实仓数据。预览不占用库存。核准的一份制作在同一笔工坊内部提交中扣料、入仓和记账。领取另走原仓的玩家存取，不能根据合成回执再次发货。
- 样板跟随中枢实物。有登记时，即使断开了所有仓，也应使用现有拆机确认。已失效的样板同样计入。确认之后登记内容改变，若仍有登记，需重新确认。拆机页只警告会丢失样板，不显示受限做法。

**升级和回退。** 中枢的 `craft_patterns` 是可选设置，旧中枢没有这个字段时按空表处理。库中一旦出现新字段，旧版解码器会拒绝读取，即使登记已全部撤销。升级前保留同一停写点的世界、玩家、数据库和配置。回退时保留新字段的读取能力，或按[恢复规范](#故障复核与回退)处理，不要单独回滚一座仓。

## 接入本地加工线路

**收加工成品。** [本地收货](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/LocalCollection.java)只在收集器上创建许可。用加工机、收集器和目标仓的实例确认线路。持续许可保存在收集器可选设置 `collection_permits` 中。旧机没有此字段就不收加工成品。旧盆关系、仅能打开菜单或能向仓里放物品，都不能代替这一授权。

- 新工艺沿用[加工声明](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingRecipe.java)。[成品核对](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingProduct.java)确认机型与实际出口能交出的完整品样。主料和当前批次不能用来推断出口留下的旧货。旧品样无法识别时停止该线，仍允许按原许可暂停或解除。
- [仓内交付](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/DeliveryRound.java)按目标仓排队，再进同主事务。试送只取点名的一件。未定品仓先合看同仓获准的盆产和加工成品，异品并存时等机主先存一件。使用 `edit.offer` 报价和 `edit.take` 扣出口，在同一次编辑里按实收数写入仓。不要把加工成品归入盆产分类。
- 试送、增权和搬运要重验当前设备、许可、范围、朝向与在线条件。暂停或解除只减少原许可，可从仍在线的关联端操作。恢复要重新检查并换许可号。库存、关联、区块装卸或原批到期触发重查。收走成品可能让来源机解堵续作，入仓后还可能触发另一条已获准的补料线。

**给加工机补主料。** [本地补料](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/LocalSupply.java)从转运器背后的已定品仓或加工成品口取货，正面只接主料。同一高度、同一机主、三台紧贴成直线。上游的同一成品口在收集和直送之间只选一路。下游的一个主料口只接受一条补料线。暂停仍占用，另选方向先解除。

- [加工机进料](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingInput.java)在受料机所属区域核品样和工艺。`inspect` 的 `stored` 包含在制，`space` 是当前可接收量。旧闲料返回 `legacy_input`，在制、堵塞或待重核时不扣货。`receive` 与玩家手投共用 `ProcessingStock.accept`。返回 0 时放弃整笔，成功时同笔接料并排期。
- 在同一笔编辑中重查来源。仓线按实存减全仓留量，直送按原报价减本线留量。实际可送量还受主料缺口、可用空间和单组上限约束。转运试送最多一件，到机即加工。持续需另行确认，补到值 1～8 限制机内数量，不限制累计消耗。按目标实际接收量扣仓或原成品报价，任一步不成立就放弃整笔草稿。持续补料按转运器合并唤醒，实存、许可、留量、装卸或批次变化时重查。
- [线路设置](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/LogisticsRecords.java)保留原 `teaneko:transporter` 实例。许可写转运器的 `supply_setting`，共用留量写单品仓的 `silo_reserve`。无许可字段的机壳不送，无留量字段的仓按零读取。仓改品前须解除相关线路并清空留量。手取和手动样板合成不受自动补料留量限制。
- [路由恢复](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/NetworkRoutes.java)把 v1 仓补和直送许可一律视为暂停，保留线路、占位和原许可号。需机主重验端点并明确授权后换号启用 v2。收集许可、盆关系、入网凭证和仓留量维持原语义。
- 暂停与解除复核机主、当前入口和原许可，远端卸载、旧品样失效时仍可减权。停送只拦后续搬运，已成交的新料照常加工。持续线可在机主离线但设备在线且可核实时工作，不能补算离线搬运。设置成功与实际搬运回执分开。

**升级和回退。** 本地收货、补料和留量均会保存新字段。旧解码器遇到未知字段可能拒绝启动。清空设置不能代替[同一停写点的完整回退](#故障复核与回退)。

## 做一次可靠的交付

先选定本次操作的入口。现场请求使用带连接标识的 `FoliaOnlinePlayerRef` 和 `submit(entry, actor, request, work)`，自动收集使用没有玩家的重载。`WorkshopRequest` 固定本次操作号、动作和原始参数，业务再绑定主人、入口实例和发起人。重提同一请求只查原结果，不能改用新号重做，也不能用旧号替换参数。

涉及多座实仓的预览可参照 [HubCraft](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/HubCraft.java)。只核对实际参与的中枢和仓，读取前后比较各自修订和 `IWorkshop.loadEpoch`，负值不可用。进入队列执行时先用 `edit.require(ref, revision, true)` 绑定当前代次，再与预览比对。卸载再加载即使修订相同也要重看。代次不进入存档或原号参数。

登记、撤销与制作都要在编辑回调内调用 `edit.requirePermission(FoliaItemBrowser.RECIPE_PERMISSION)`。声明的节点全部生效，不能用无玩家提交代替。公共层核对相关实物后，回到原连接的玩家实体域同时判断现场操作资格与附加权限。以这一次复验作权限裁决，拒绝时不改物料，事后撤权不推翻已成交回执。

1. 在回调里校验预览修订、在线要求、同主关系和操作条件。`require(ref, revision, true)` 同时绑定加载代次。未绑定在线代次的关联机只允许更新设置或关系。只读快照不能作为下一次的扣减依据。
2. 汇收到未定品仓时，在列举候选前调用 `requireLoadedSet()`。启动补扫未完时先登记受影响的仓，等 `IWorkshopObserver.ready()` 再看。已在线候选都经 `edit.offer` 报价，无货的盆也要记录下一结算点。到期、同主加载集合改变或任一报价过期都要重新计算。玩家手存不需要比较各盆。
3. 仅内部转移时，`take(offer, amount)` 与目标记录的 `write` 在同一事务内提交。每台来源机在一笔内只能扣取一次。`take` 返回 `false` 时立即返回 0。即使回调忽略失败、捕获扣取异常或仍上报正数，整笔也不会生效。参与扣取的生产库存字段由 `take` 独占，前后都不能直接 `write` 该字段，写回相同值也会使整笔失效。同机其他设置和另一实例的库存独立核验。`read` 能看到同笔写集。回调结束后不能继续拿旧编辑对象改记录。
4. 存入时用 `deposit(slot, sample, expectedCount, max)` 明确选中的储物槽、单件完整组件、原整叠件数及本次上限。右键只取一件也要核对原整叠件数。取出用 `withdraw(sample, max)` 先试装背包。两者都会自动登记玩家端点，一笔只能试算一次。等待试算的完成阶段，只按返回数量增减机器库存并返回该数，未能交付时不改库存并返回 0。
5. 向单箱或木桶交付时由现有物流流程取得报价，在同一笔操作里用 `external(plan, endpoint)` 登记一次。玩家存取无需再调用此方法。先按机器原文预留，所属域独占该端点并持久化改动前的完整槽位及标记。授权提交后，端点再次核验并认领一次改槽权。原版后像和回执写入同一存档，落盘复读成功后才结机器账。释放前禁止其他操作转走这批实物。
6. `COMMITTED` 按回执实际数量刷新。`REJECTED` 表示确定没有转移，允许玩家重选。`UNCERTAIN` 保留机器、端点与操作号，停止自动重发。撤销先于回调时，迟到的玩家任务丧失执行权。已开始且没有完整结果时只能核账。

未受理或当前无权查询时，`submit` 的完成阶段可能以 `RejectedExecutionException` 结束。此时无法判断原交易是否成交，不显示“已拒绝”或“已返还”，不自动换号重做。恢复查询资格后沿用原号及相同参数核对。仅观察者失去资格时，原交易照常结案。

同一机器的观察者在提交后读取新快照。`removing` 是例外，它只用当前编辑对象清理同主关系。变更任一库存字段都会阻止拆机结算，不能访问世界或另起提交。界面刷新走已有会话，选物页和确认页绑定打开时的修订，关闭、换页和断开后注销旧订阅。

### 让第一次可见的点击就生效

工坊面板用 `openSession` 或 `replaceForViewer` 开窗后再调用 `watchForViewer` 或 `watchDepositForViewer` 时，首次订阅刷新完成前，菜单服务会拦截点击。开窗先在玩家执行域校验权限，设置标题、皮肤和行数。布局留空，或只显示没有动作的核验提示。等订阅生效，再检查权限和最新修订，一次绘出内容与可用按钮。从这一帧开始预约进度重绘，实际截止取库存记录。

换页后不重放旧槽位的点击。验收时在真实按钮首次出现后立即单击，核对扣料、库存和返回页面。若操作来得过早，尚未开放的按钮不应出现在界面上。

### 同窗投料

[栽培盆](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterPanel.java)、[单品仓](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/SiloPanel.java)、[回收机](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/recycler/RecyclerPanel.java)、[碾磨机和提取机](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingPanel.java)共用[投料菜单](menu.md#投料菜单)。选料时保存背包原格、当时按键、完整品样、原叠数量、可投数量和目标修订。背包变动与机身通知都触发重绘。对应原件或机内状态变化时，旧预览不能继续提交。

下表为开发版主页面上栏槽号，从 0 开始，每行九格。投料区只有已选实物对应的目标能接受左键。设置、确认与管理页有各自的动作表，不把同一个编号跨页解释为同一操作。

| 入口 | 行数与投料目标 | 另行保护的动作 |
| --- | --- | --- |
| 碾磨机、提取机 | 3 行，10 主料 | 追加时 4 所示本次数量、13 工艺、15 堵塞提示只读，16 取货、19 退未锁余料、22 物流、25 撤选 |
| 栽培盆 | 5 行，10 插件、19 母种、28 补给 | 7 物流、22 进度、25 取收成、36 配方或拆插件、37 退补给、38 取种、42 停或续养、43 放弃救治、44 撤选或返回。复核页 39 取消、41 执行 |
| 回收机 | 3 行，10 回收 | 13 余点只读，16 取芽珀。22 有选择时撤选，未选且成品已取空、有余点时可发起弃余，复核用 21／23 |
| 单品仓 | 4 行，11 存入 | 4 品样、13 实存、15 取货、22 留量、28 线路、31 撤选、34 设置。空仓改品另看新旧样，30 取消、32 确认存一件 |
| 工坊中枢 | 6 行，9～17 选实仓后才开放 29 代存 | 31 同品合计只读，33 从原仓取，49 撤选或返回。筛选和排序不能更换已选实仓，不能远程改品 |
| 收集器、转运器 | 5 行普通箱，无玩家投料目标 | 线路试送、持续、暂停与解除分开。机身复核用 39／41，六行管理窗用 48／50。试送成品入仓和试送主料开工后果不同 |

MC-1.14.0 在下列三处增加读数。

- 空盆选袋后，19 按本次成品余位显示基础份数与整轮用时。满仓先取货，等肥时只计算补足后的生长期。左键确认才投种。已有母种时，选袋只在 19 对照两粒，假设取空收成，按当前插件、余肥和缺肥设置各算一整轮，已用肥不加回。待药先救治。比较没有投料报价，22、25 保留实况，44 撤选后恢复操作。可直接改选另一袋，原叠、修订、加载代次或结算点变化会撤下旧比较。
- 栽培盆的投种、装插件、补料与比较共用玩家可见位置。原索引 0～8 显示快捷栏 1～9，9～35 显示背包的行和列，票据仍绑定原索引。19 的上方说明属于盆中母种，比较时按母种、候选分列种袋名、袋面三维和各自的一轮试算。份数表示一轮内的基础收获次数，每份另判多收。
- 中枢 31 对当前可核的同品仓分别计算 `max(0, 实存 − 本仓共留)` 再合计。33 显示所选仓共留和超出数，手取仍可动用留量。线路实送另看许可和目标余位。
- 回收机 10 显示所选快捷栏或背包位置、原数、扣数和剩余。投后差额用本次结算的余点计算，按同料或同分种子向上取整。空机回收 64 根甘蔗余 640000 点，还差 36 根。再交 36 根得 1 枚，离下一枚需 100 根。恰好装满时提示先取货，超容整笔拒绝。13 看计价与进度，16 只领实存。换料先按 22 撤选，误点第二叠不会替换原格。外置简中可用 `recycler.teaneko.preview.slot`、`preview.need` 和 `preview.confirm` 覆盖新提示，后两键也带相同前缀。原三键仍可加载。

中枢主窗 38 筛选、40 样板、42 管理。管理或样板返回时只沿用本窗的条件、顺序和有效仓票，重新核对原仓及权限，重建订阅。背包选择和已发起的确认不能跨页保留。汇收页开启自动汇收后仍回该页，49 逐级退到管理页和仓列表。首页 4 停收的复核结束后回首页。

仓前存入、改品和中枢代存选料时，由 `SiloAccess.Slot` 保存入口与实仓的加载代次。重绘、提交以及队内 `edit.require` 绑定后都要核对原代次和实仓修订。重载后即使库存相同也须重新选料，代次不写入持久化请求。选料时只能存一件，期间即使有人取走 32 件，也不能将已核对的数量扩大成 33 件。

确认时用本次操作号发起 `workshop.submit`，把选料时的原槽、品样、原数量和本次可投数交给 `edit.deposit`。例如右键选一件再左键确认，交付依据仍是右键选中的一件。机内原料写到原有库存字段，未加工的可用量按实际取货另走 `withdraw`。界面上的样品不计入库存，物流不能提走预览。

### 只按实际取出的件数扣货

以[实测单件盒](workshop-delivery.md#独立新增一台带库存的机器)的取出分支为例。盒子用 `Cell` 保存至多一件物品。`FIELD` 是它的库存字段名，`Cell.empty()` 是空盒。玩家确认时固定 `opId` 和预览修订 `revision`。重提时使用原值。

```java
var request = WorkshopRequest.of(opId, "probe.get", Long.toString(revision));
return workshop.submit(ref, actor, request, edit -> {
    if (!edit.require(ref, revision, true)) {
        return CompletableFuture.completedFuture(0);
    }
    var cell = edit.read(ref, FIELD, Cell.class, Cell.empty());
    var sample = cell.item();
    if (sample == null) {
        return CompletableFuture.completedFuture(0);
    }
    return edit.withdraw(sample, 1).thenApply(delivered -> {
        if (delivered == 1) {
            edit.write(ref, FIELD, Cell.empty());
        }
        return delivered;
    });
});
```

这里的 `delivered` 是试装结果。返回的 `CompletionStage<Transfer>` 才给出成交状态。对应的 `matchesSource` 要求入口就是扣货机器，且原始参数与修订一致。`matchesTransfer` 要求动作、字段、玩家端点、样品和件数都匹配，盒子由一件变为空，目标槽位恰好多一件。漏掉任一校验方法时，默认拒绝外部交付。

多件仓库还要校验菜单选中的品种和访问路径。可对照[单品仓的存取流程](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/SiloAccess.java)和[对应的离线校验](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/logistics/LogisticsRecords.java)。

## 执行域、放置与重启

- **Entity** 核对当前连接、归属、触达距离和物品。只在回调内借用玩家与背包。跨域传 `StackSample`、整数和不可变标识。
- **Region** 核对方块、区块锚点和实际库存。服务端玻璃负责碰撞和交互。加载同版包的连接在看到机身后使用[客户端载体投影](block-rendering.md#机器的玻璃载体)，旧区块无需迁移。真实性来自平台实例和区块锚点，不能凭玻璃、菜单图标或展示实体推断机器。箱桶的身份、授权和槽位在目标域复核。
- **Async** 在同主队列内准备写集，调用 EasyData 提交。多个区域互相独立，队列内组合完成阶段，不在区域或玩家任务里阻塞等待。
- **Global Region** 负责生命周期和加载遍历的编排。先绑定观察者、装载离线目录，再核对当前区块。`WorkshopPresence` 只发布复核通过的实例，卸载即撤销本代资格。已加载区块补扫、首次登记的区块保存与现场核验、全部观察者初始化均成功后，统一开放操作和自动结算。`ready()` 用于登记恢复意图，操作在观察者全部初始化完成后执行。

启动应见「工坊恢复就绪，区块补扫和观察者初始化完成，生产与物流已开放。」只看到插件加载、目录读取或服务器启动完成时仍需等待。若恢复失败，方块保护继续生效，生产和物流保持关闭，应先停服核查。

任意连续 16×16 的水平范围内最多两盆。`WorkshopPlots` 按世界隔离，核对相邻分片、所有高度、所有放置者及离线实物。`WorkshopPermits` 提前准备可触达区块的放置许可。热路径只做内存判定和预留。冷区块、锁竞争或未决记录会保留手中物品，待核对后重试。普通放置取消按本次票号释放，不能删除新占位。

许可首次写入由业务唯一键仲裁。只有事务阶段明确返回 MySQL 死锁回滚（1213、40001）时，保留旧标记，下一次预热或点击可再申请。相邻区块只能续办已经完成现场扫描的恢复，不能跳过在途登记。许可值冲突和提交结果不明仍暂停建盆，玩家会收到联系管理员的提示。

上次启动遗留 `open` 的区块在恢复时多核对一份[持久身份快照](extension-foundations.md)。每个栽培盆必须能对上同位置的登记实例、类型和占位归属。锚点损坏但已计数时，继续隔离该机器。缺少登记、出现异地重复实例或身份无法读取时，保留该区块及八个邻区的建盆保护，待修复后重新核对。没有旧标记的区块不额外遍历。

重扫开始即撤回前次核对结论。旧许可先条件换成本次启动代号，写入回执只更新实际标记。确认最近一轮核对通过且没有在途登记和写入，才解除邻区保护。没有预热需求时再按本次代号关闭许可。这样即使补录或新一轮扫描与数据库回执交错，重启时仍有证据可查。

新放置或本次启动首次加载时，先在所属 Region 核对载体、平台身份和放置锚点，通过同一物理区块的保存队列正式落盘并回读。原有机器沿用已提交库存，新机确认后才能建账、接收第一件物品。接管前已卸载的机器暂不开放，保留原凭证等下次加载。进入新机登记的数据库事务后，先写入机器和回执，最后锁读对应的拆除标记并确认它不存在。这样避免在持有缺行间隙锁时继续插入。所有步骤仍在同一事务，已拆机器换票重建会使本次新增行和回执一起回滚。

区块中的 `teaneko:workshop/site` 保存版本化的放置凭证。普通挖掘不能拆机。主手持正式扳手右键时，先验在线本人、原机、原修订、机型的验空与拆除条件。生存模式用注册机身生成单件样品，核实组件往返一致，并按真实储物格试装，允许合法合堆。原生破坏权限通过后，在实际移块前再次检查同一预留、主手、身份与容量。移块前拒绝只撤本次预留。成功后同步撤销原身份，将现场改写为 `remove2`，绑定存档、实例、原修订、拆机者、退役号和生存样品。创造凭证无返还。机身不落地。

在线拆机在原调用栈同步轮到物理区块队首时，借用原格向所属 Region 登记一刻延时任务。排队只传本次调用独立的原生 `ScopedValue` 键，离开调用栈后不再借用原格。原生破坏退出后才首次取证，到期重新取得方块，复核空气、原标记和平台身份。排队晚到、放置和加载续办都走普通调度，投递失败不重投。

在补扫前用 `FoliaBlockPersistence.protectRemovals` 声明原 PDC 字段及标记前缀。原生移块至同步写标之间由平台保护，之后按现有区块字段逐格拦截回填，跨卸载保留，直到同号原文清除才解除。只有已核对正式退役且现场没有新平台实例时，才可在普通新方块上只清旧标。成功删除新版原标后，在持区调用 `resumeFluids`，由平台复核原格并唤醒相邻流体。任何清标路径均不改新方块或凭此重发机身。

1. **退役 R** 在区块正式保存且回读原文后，按同主队列提交关系清理、删登记、退役回执，生存模式同笔建立唯一的 `return/<R>` 待领记录。完成持久核对后才清原标记。区块先卸载就等同区块加载续办。旧 `remove1` 仅按原号退役或清标，不推算掉落、不生成待领。缺锚、实物已换或修订冲突保留现场。
2. **交付 C** 走玩家原生存储桥。每次只取本人一个退役号，预留时把待领改为本次领取号独占。授权后按逐槽原像改真实背包，正式后像核实后核销。确证未改时恢复原待领。断线、背包变化或容量不足可以腾出一格后由本人用 `/nekoreturn` 继续。旧样品可还原且机型身份仍一致时保留原名称和组件，无法还原的单笔留证待核，不换发新版物品。已成交不得按后续背包变化补发。
3. **持久同步** 覆盖退役及交付的预留、授权和结案。H2 必须显式关闭延迟写，每次核对全部实际值后执行 `CHECKPOINT SYNC`。MySQL 核单主身份与日志同步条件。先确认提交，再同步并在同一主库新事务按键核对完整写集及应缺席项。订阅异常先独立预读，见到完整后像才执行正式同步复读。前像不能证明超时的写者已退出。除明确条件回滚外，结果不明时封住原号、停写并拒绝签发正常排空凭据。配置与旧档升级见[停写核对与恢复](../deploy/folia/guarded/README.md#停写核对与恢复)。

## 栽培与外观

[栽培周期](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterCycle.java)保留母种样品和品系。插件先装。新投一袋母种使用 `planter.PUT_SEED_AUTO`，同笔设置定量余轮并尝试开轮。先判满盆、等肥，实际开轮才扣肥、固定时长和本轮结果，半程才公开草害。药足一次扣清并续原轮。满盆等实取腾位，离线不补做外部送货。

[栽培回执](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterRecords.java)仍按旧 `planter.PUT_SEED` 验装种未开轮。旧停机母种保持原状。生长中要求停机则本轮收完再停，待肥、满盆可直接停。仅有母种的空闲态可确认续养，定量有余轮就续余轮。调量、切换模式、拆下计数插件或取回母种会清余轮。取回再投按当前设置另起，定量完成或退化不会自行重种。

世界展示只安排下一次可见阶段和结算点。八个阶段的盆栽模型从田间贴图派生，机身、植株和仓牌各自更新。新增外观沿用[展示模型声明](block-rendering.md)，只引用[已交付原图](schema/neko-pilot-art.md)。配套资源包的四位数字由单件图标和分位数据组成，最多显示 4096。只给授权连接发送仓牌内容，不能使用私有通道时共用空白牌，具体库存仍能由主人打开面板读取。原地切换游戏模式时，按登录代次、世界和已订阅区块合并一次玩家实体域同步。下一刻重核本人标牌授权，旁观时撤下图标与数字，恢复生存后按当前库存重建，无需移动或重新开窗。

## 故障复核与回退

工坊使用 `general_data` 的 `teaneko.workshop` 命名空间。`registry` 中 `site/` 是已提交机器，`open/` 是区块放置许可，`pending/` 记录未决交付，`removed/` 保存实例和拆除号。`operation/<UUID>` 的 `claim` 绑定请求，`outcome` 记录结案结果，外部交付的 `detail` 含端点、槽位及机器前后像，`proof` 保存已成交的原版后像证明。`unit/` 跟踪玩家文件或区块的占用、序号和上次成交进度。同区块不同箱桶共享保存单元。日常查询按号读取，停写核账另行核对原文。

普通 `stop` 先关新写入，保留执行域和存储服务，等在途操作结束才继续原版停服。异常退出时按[停写核对与恢复](../deploy/folia/guarded/README.md#停写核对与恢复)检查。先完成可证明的文件重做，再按票据与真实原版存档决定业务结论。已授权且确认是后像的，只按原号提交预先确定的机器写集。确证未改的按原号拒绝。已结案的不得重放，不因玩家事后移槽或消耗而补发。设计和故障矩阵见[交付恢复方案](workshop-delivery.md)。

正常关服与外部存储断电的保证不同。数据库提交、区块和玩家存盘之间没有共同的原子提交点。异常停机后先阻止自动写入，保留故障现场，核对同一操作号的登记、端点、实存和后续流转。单凭最后一次玩家回执或相同数量不能判定可以补发。证据不足时保持停用，按[升级与回退](changelog/MC-1.8.0.md#升级与回退)处理。回退需使用同一停写点的世界、玩家、数据库、配置和配套程序。
