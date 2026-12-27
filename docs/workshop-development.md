# 工坊开发指南

原四机适用 MC-1.8.0。MC-1.9.0 本地候选另接入两台加工机、回收机和 14 款可放置的机身。玩法见[首玩指南](workshop-quickstart.md)，规则见[生产](schema/neko-pilot.md)和[物流](schema/neko-pilot-logistics.md)，验证见[实施记录](plan/old/neko-pilot-implementation.md)。本版无供电前置，不模拟电量。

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
- **按确认即时结算。** [回收机](schema/recycler.md#结算与取回)把规则版本、未满一枚的余量和出口样品及数量保存在同一库存字段。预览锁定原槽、整叠数量、单件样品和机器修订。确认时重新识别并复核，足量扣料后在同一次提交中写入全部进度和产出，领取另走工坊交付。重启核账依据这笔操作固定的三维或阶位重算，不能套用新物种表。无定时进度。拆机条件包括余量为零，机主放弃零头必须另行确认。
- **开放合成。** 工作台的原料与成品同时进入公开配方和用途索引。机器内部按机型区分加工配方，不能放在工作台直接合成。重启恢复只续完先前已确认的批次，不能自动把余料排入下一批。菜单、实物外观和已登记的库存应显示同一批次的状态。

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

开发时先对照[记录契约测试](../src/test/java/org/zexnocs/teaneko/mc/feature/workshop/WorkshopCodecTest.java)、[另一种生产机的接入测试](../src/test/java/org/zexnocs/teaneko/mc/feature/workshop/WorkshopProductionTest.java)和[事务测试](../src/test/java/org/zexnocs/teaneko/mc/feature/workshop/WorkshopStoreTest.java)。至少用本机的真实字段检查非空拆除、旧档缺项、重复请求和过期报价等适用分支。涉及外部交付时，验证计划与实际增减不符会在改槽前被拒绝，并复用停服、断电和同档重启场景。

## 做一次可靠的交付

先选定本次操作的入口。现场请求使用带连接标识的 `FoliaOnlinePlayerRef` 和 `submit(entry, actor, request, work)`，自动收集使用没有玩家的重载。`WorkshopRequest` 固定本次操作号、动作和原始参数，业务再绑定主人、入口实例和发起人。重提同一请求只查原结果，不能改用新号重做，也不能用旧号替换参数。

1. 在回调里校验预览修订、在线要求、同主关系和操作条件。`require(ref, revision, true)` 同时绑定加载代次。未绑定在线代次的关联机只允许更新设置或关系。只读快照不能作为下一次的扣减依据。
2. 汇收到未定品仓时，在列举候选前调用 `requireLoadedSet()`。启动补扫未完时先登记受影响的仓，等 `IWorkshopObserver.ready()` 再看。已在线候选都经 `edit.offer` 报价，无货的盆也要记录下一结算点。到期、同主加载集合改变或任一报价过期都要重新计算。玩家手存不需要比较各盆。
3. 仅内部转移时，`take(offer, amount)` 与目标记录的 `write` 在同一事务内提交。每台来源机在一笔内只能扣取一次。`take` 返回 `false` 时立即返回 0。即使回调忽略失败、捕获扣取异常或仍上报正数，整笔也不会生效。参与扣取的生产库存字段由 `take` 独占，前后都不能直接 `write` 该字段，写回相同值也会使整笔失效。同机其他设置和另一实例的库存独立核验。`read` 能看到同笔写集。回调结束后不能继续拿旧编辑对象改记录。
4. 存入时用 `deposit(slot, sample, expectedCount, max)` 明确选中的储物槽、单件完整组件、原整叠件数及本次上限。右键只取一件也要核对原整叠件数。取出用 `withdraw(sample, max)` 先试装背包。两者都会自动登记玩家端点，一笔只能试算一次。等待试算的完成阶段，只按返回数量增减机器库存并返回该数，未能交付时不改库存并返回 0。
5. 向单箱或木桶交付时由现有物流流程取得报价，在同一笔操作里用 `external(plan, endpoint)` 登记一次。玩家存取无需再调用此方法。先按机器原文预留，所属域独占该端点并持久化改动前的完整槽位及标记。授权提交后，端点再次核验并认领一次改槽权。原版后像和回执写入同一存档，落盘复读成功后才结机器账。释放前禁止其他操作转走这批实物。
6. `COMMITTED` 按回执实际数量刷新。`REJECTED` 表示确定没有转移，允许玩家重选。`UNCERTAIN` 保留机器、端点与操作号，停止自动重发。撤销先于回调时，迟到的玩家任务丧失执行权。已开始且没有完整结果时只能核账。

未受理或当前无权查询时，`submit` 的完成阶段可能以 `RejectedExecutionException` 结束。此时无法判断原交易是否成交，不显示“已拒绝”或“已返还”，不自动换号重做。恢复查询资格后沿用原号及相同参数核对。仅观察者失去资格时，原交易照常结案。

同一机器的观察者在提交后读取新快照。`removing` 是例外，它只用当前编辑对象清理同主关系。变更任一库存字段都会阻止拆机结算，不能访问世界或另起提交。界面刷新走已有会话，选物页和确认页绑定打开时的修订，关闭、换页和断开后注销旧订阅。

### 让第一次可见的点击就生效

工坊面板用 `openSession` 或 `replaceForViewer` 开窗后再调用 `watchForViewer` 时，首次订阅刷新完成前，菜单服务会拦截点击。开窗先在玩家执行域校验权限，设置标题、皮肤和行数。布局留空，或只显示没有动作的核验提示。等订阅生效，再检查权限和最新修订，一次绘出内容与可用按钮。加工倒计时也从这一帧开始预约。

换页后不重放旧槽位的点击。验收时在真实按钮首次出现后立即单击，核对扣料、库存和返回页面。若操作来得过早，尚未开放的按钮不应出现在界面上。

### 同窗投料

[碾磨机和提取机](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingPanel.java)共用[投料菜单](menu.md#投料菜单)。选料时保存背包原格、当时按键、完整品样、原叠数量、可投数量和目标修订。背包变动与机身通知都触发重绘。对应原件或机内状态变化时，旧预览不能继续提交。

投料格为 19，取消为 25，机内原料和成品分别显示在 10、16。确认时用本次操作号发起 `workshop.submit`，把选料时的原槽、品样、原数量和本次可投数交给 `edit.deposit`。例如右键选一件再左键确认，交付依据仍是右键选中的一件。机内原料写到原有库存字段，未加工的可用量按实际取货另走 `withdraw`。界面上的样品不计入库存，物流不能提走预览。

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

区块中的 `teaneko:workshop/site` 保存版本化的放置凭证。正常拆机在掉落之前核实权限、空机条件和修订，平台撤销原身份后把同一字段改写为 `remove1` 待回收凭证。确认实物已移除且对应凭证已落盘后，关系清理、删登记和回收记录同时提交。正常停服等待交接结束，异常中断后扫描仅续办同一修订，重新验空。已结案只清理匹配的凭证，绝不补掉落。缺锚、实物已换、修订冲突或未决时保留现场。

## 栽培与外观

[栽培周期](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterCycle.java)保留母种样品和品系。田间与盆内共享有效特性及草害计算。开轮即固定时长、用料和本轮的判定结果，半程才公开草害。更新到当前时刻时依次推进，直到遇到满组、等待用料、停机或仍在生长的轮次。离线时不会补做外部送货。取走库存才释放容量。

世界展示只安排下一次可见阶段和结算点。八个阶段的盆栽模型从田间贴图派生，机身、植株和仓牌各自更新。新增外观沿用[展示模型声明](block-rendering.md)，只引用[已交付原图](schema/neko-pilot-art.md)。配套资源包的四位数字由单件图标和分位数据组成，最多显示 4096。只给授权连接发送仓牌内容，不能使用私有通道时共用空白牌，具体库存仍能由主人打开面板读取。原地切换游戏模式时，按登录代次、世界和已订阅区块合并一次玩家实体域同步。下一刻重核本人标牌授权，旁观时撤下图标与数字，恢复生存后按当前库存重建，无需移动或重新开窗。

## 故障复核与回退

工坊使用 `general_data` 的 `teaneko.workshop` 命名空间。`registry` 中 `site/` 是已提交机器，`open/` 是区块放置许可，`pending/` 记录未决交付，`removed/` 保存实例和拆除号。`operation/<UUID>` 的 `claim` 绑定请求，`outcome` 记录结案结果，外部交付的 `detail` 含端点、槽位及机器前后像，`proof` 保存已成交的原版后像证明。`unit/` 跟踪玩家文件或区块的占用、序号和上次成交进度。同区块不同箱桶共享保存单元。日常查询按号读取，停写核账另行核对原文。

普通 `stop` 先关新写入，保留执行域和存储服务，等在途操作结束才继续原版停服。异常退出时按[停写核对与恢复](../deploy/folia/guarded/README.md#停写核对与恢复)检查。先完成可证明的文件重做，再按票据与真实原版存档决定业务结论。已授权且确认是后像的，只按原号提交预先确定的机器写集。确证未改的按原号拒绝。已结案的不得重放，不因玩家事后移槽或消耗而补发。设计和故障矩阵见[交付恢复方案](workshop-delivery.md)。

正常关服与外部存储断电的保证不同。数据库提交、区块和玩家存盘之间没有共同的原子提交点。异常停机后先阻止自动写入，保留故障现场，核对同一操作号的登记、端点、实存和后续流转。单凭最后一次玩家回执或相同数量不能判定可以补发。证据不足时保持停用，按[升级与回退](changelog/MC-1.8.0.md#升级与回退)处理。回退需使用同一停写点的世界、玩家、数据库、配置和配套程序。
