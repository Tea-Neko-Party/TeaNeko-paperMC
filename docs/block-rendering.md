# 方块展示与服务端引导

实物决定能否交互和产出，展示只呈现当前外观。原版 26.3 客户端使用同版资源包，无需安装 Mod。这里说明如何接入与切换。现场截图、采样条件和限制见[固定分组实测](block-rendering-validation.md)和[动态合并实测](block-rendering-merge-validation.md)。

![原版客户端中的连片育种田与混种植株](images/render-field-mixed.png)

## 运行模式

在 Java 的 `-jar` 之前传入 `-Dteaneko.render=模式`。组合默认固定为 4×4，按需选择[相邻合并](#相邻合并)。更改模式需要完整停服重启。下表描述展示能力。使用新版工坊的服务器无论选择哪种展示，都要保留[存储保护](../deploy/folia/guarded/README.md#存储保护与升级)及同版独立引导。

| 模式 | 启用条件与用途 |
|---|---|
| `auto`，默认 | 下发的资源包 SHA-1 与插件匹配时，有独立引导就用虚拟组合，无引导就用实体组合。服务端完全没有配置资源包时保留逐格展示，供手动装包使用。 |
| `virtual` | 要求独立引导和摘要匹配。只给已收到区块且具备本批资源的玩家发送展示，服务端世界中没有这批展示实体。 |
| `grid` | 使用非持久的真实组合实体。适合普通启动或手动装包的本地测试。边长 1 也会把同格各部件合到一个展示里。 |
| `single` | 逐格实体对照。基础层和上层各一个，便于排查取光、剔除或组合模型问题。 |
| `off` | 关闭方块展示。播种、计时、交互、收获、手册和区块存档沿用实物路径。 |

`auto` 在服务端声明了资源包但摘要错误时停止本次展示初始化。`virtual` 缺少引导时同样报告原因。方块展示是可选初始化器，检查启动日志中的「方块渲染」以及「已启用虚拟组合」或「已启用实体组合」，不要只看插件是否启用。

真实实体由原版追踪，无法按玩家过滤。未加载匹配资源包的客户端可能看到缺失模型。虚拟模式会在玩家拒绝、加载失败、移除资源包时撤下展示。仅在本地勾选 ZIP 不会提供对应的服务端回执，手动验证请选择 `grid`。两种路径都保留原版交互和观察手册的替代图标。

**单品仓的私有标牌需要虚拟模式、MC-1.9.0 配套引导和本次连接已确认的同版资源。** 机身上的空牌对所有人相同。满足条件后，只有获准的放置人看得到物品图标和十进制实存。未定品时留空，定品后即便取空仍显示原图标和 0。配套引导下的实体模式只显示公开机身，获准的玩家可在面板查看完整数量。缺少存储保护时不能读写工坊。

## 机器的玻璃载体

栽培盆、收集器、单品仓和工坊中枢仍用服务端玻璃处理放置、碰撞和交互。本次连接具备同版资源、所在格的机身已经提交后，才会在该连接把玻璃显示成不可见的干燥屏障。普通玻璃不变。拒绝资源包、缺少配套展示或关闭展示时保留实物。已有机器沿用原身份和存档，无需重新放置。

![原版客户端实拍。左侧为普通玻璃，右侧依次是单品仓、收集器、工坊中枢和栽培盆。](images/workshop-glass.png)

从 MC-1.12.0 起，左键挖掘不能拆机。主手拿猫猫科技扳手右键机器时，按实际操作者检查目标方块的破坏权限、工坊拆除条件和背包容量。生存模式下，拆下的机器收入操作者背包。

扩展通过 [FoliaBlockView](../src/main/java/org/zexnocs/teaneko/mc/core/render/api/FoliaBlockView.java) 的 `hideGlass` 明确选择该行为。默认保留载体。区域按位置和放置实例发布，玩家连接只接收已发送区块中的变更。虚拟模式的[独立引导](#独立引导)还会按连接处理单块、区块节和完整区块重发，不改写共享包或真实世界。网络回调只查已发布快照。

## 可选客户端绘制

虚拟模式使用两次独立判断，原版和安装 [TeaNeko Render](../client-mod/README.md) 的玩家可以在同一块田里操作。服务端仍要配置有效的资源包 URL、ID 和 SHA-1。使用 `-Dteaneko.render.client=false` 正常重启可关闭服务端的客户端协商，恢复所有连接的常规推包。

1. **配置阶段核对资源。** [独立引导](../src/foliaBootstrap/java/org/zexnocs/folia/mixin/FoliaPackConfigurationMixin.java)在原版注册表同步前发送 `teaneko:pack` 询问，使用随机标识区分每轮配置。仅对登记的可选包，在原任务执行位置复查包 ID、SHA-1、协议和完整素材指纹。答复必须早于原版注册表选择。强制包、其他包、旧客户端、未答复、迟到、文件不同或通道不通时都走原版流程，不新增等待，不吞下已发出的包，不代替客户端报告加载成功。
2. **进入世界后核对绘制。** `teaneko:view` 校验目录，按世界、区块和高度同步单格快照。空场地不提前接管。首批网格上传成功，准备期间的差分也已确认，才撤下该玩家的公共虚拟展示。私有标牌按权限独立发送。客户端 `/teanekorender off`、无法取得光影状态或本地绘制失败时恢复原版虚拟展示，配套连接保留模型选框。重载后按当前资源栈重新协商。

[资源清单](../src/renderProtocol/java/org/zexnocs/teaneko/view/ViewAssets.java)按相对路径排序，记录正式包中每个 `assets/` 文件的 SHA-256。仅改一张 PNG 或字体也会改变指纹。客户端在资源准备线程检查自带文件和实际生效文件，网络回调只拿最终结果。[连接状态](../src/foliaBootstrap/java/org/zexnocs/folia/FoliaRenderChannel.java)区分配套内置和本服同 ID、同摘要的原版成功回执。菜单、机身、玻璃投影和私有标牌共用这项判断。失效只影响相应连接，原版主动换包仍以真实回执为准。

客户端从发出 `Hello` 起记录订阅所属连接。网络线程收到断开事件时，将连接身份交回客户端线程复核。仅当前订阅可以撤销自身，旧回调无法关闭新世界的网格或向新连接发送停止消息。客户端先摘下会话引用，再释放每个自有顶点缓冲，保留首个异常和后续异常。换世界、重载和停机沿用同一清理入口。

### 模型选框

育种田、杂交架、田间和栽培盆里的植株各用一个长方体选框。幼苗按当前阶段的可见高度画框，生长后随模型变化。框的横向范围限制在本格内，连架伸入邻田的部分不会把框撑到邻格。

机器选中时只画一个长方体。框的起点和长度、宽度、高度取自当前机身和已显示的状态部件，保留模型的朝向和偏移。比如仓储接口靠近方块的一侧，中继桩虽有一格高，横向仍要收窄。未显示的附件不计入边界。盆内植株单独判断，长高时不改变盆身选框。

[轮廓几何](../client-mod/src/main/java/org/zexnocs/teaneko/client/OutlineGeometry.java)沿用绘制网格的顶点、朝向与抬升。静态贴图按实际 UV 裁去透明像素，动画贴图采用面边界。[田间视线](../client-mod/src/main/java/org/zexnocs/teaneko/client/FieldSight.java)先把射线裁到每块田的横向范围内，再比较田面、植株和正上方可穿透的杂交架。只有最近的可见面决定选层，长方体内的空白不拦截视线。瞄准裸土侧面时保留原版框。栽培盆仍按机身和植株的真实表面比较，只有机器会把视线延伸到不可见载体的格内远端，盆口仍能遮住盆内植株。

[准星复核](../client-mod/src/main/java/org/zexnocs/teaneko/client/SelectionOutline.java)解决斜看密植作物时点到后排或低一层田地的问题。原版比较完方块和实体后，若已命中方块，客户端只在这段视线经过的已加载田地里寻找更近的可见植株或架子。先命中前排麦叶时，再从同一视点朝交点下方的真实耕地顶面检测一次。只有原版先命中该田上表面、途中没有可选实体且仍在原命中距离和玩家交互距离内，才沿用这次原版命中进行挖掘和使用。选框保留首次看见的那层。叶隙、架缝、遮挡、机器、实体、世界边界、未命中及订阅失效都保留原版目标。

主手拿普通建材或按取物键时保留原版操作。副手火把不影响主手选田。主手已对纠正后的田面完成一次方块使用且原版返回 `PASS` 时，本次不再沿旧方向用物或继续尝试副手。长按时若目标已收获、换株或卸载，松键后再操作。客户端不增加交互距离，不修改碰撞、网络协议、物品身份或服务端权限判定。

两版 Mod 在构建时都将服务端登记的原版播种物标识放入 JAR 根目录的 `teaneko-starters.txt`。清单只用于区分建材和播种物，不含血统，不随服务器资源包下发。指定自定义 `-PclientPack` 时，将同一次生成的 `.zip.sha1` 和 `.zip.starters` 放在 ZIP 旁。见[客户端构建说明](../client-mod/README.md)。

### 本人可见的方块虚影

MC-1.10.0 支持三种互斥的预览方式。匹配的 Render 1.4.0 系列在本地计算，旧版 Render 继续接收服务端的方块虚影，普通客户端收到仅本人可见的粒子。关闭全部预览后也不发粒子。主手拿暮铃手杖，副手拿可由玩家正常放置的原版方块，瞄准真实方块的一面即可看到拟放位置。虚影只对本人可见。它没有碰撞和选框，也不会遮住准星的真实目标。右键时服务端重新核对实物、材料和权限，最终放置结果以服务端为准。

[本地预览协商](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaLocalPreview.java)使用独立的 [v2 控制帧](../src/renderProtocol/java/org/zexnocs/teaneko/view/ILocalPreviewPacket.java)。服务端按本次连接提供工具、副手物品和数量上限。确认代次一致后先撤下旧虚影、停止瞄准任务，再回显就绪。双方共用[连通面遍历](../src/renderProtocol/java/org/zexnocs/teaneko/view/PlaneSelection.java)，客户端不上传选面结果。协商超时或撤销后只给当前玩家发粒子，旧代次的确认不能重启本地计算。

粒子按玩家的实际触距与已加载区域选面，移动时每四刻、静止时每八刻复核。每轮最多标记 24 格，更多位置依次轮换。全服每 50 毫秒最多受理 12 次粒子探测、发送 192 个单点，预算不足时跳过，不补排。客户端的粒子设置会影响可见性，已经发出的点会自然消散。这些额度只影响展示。

需要兼容旧版虚影的功能可在玩家 Entity 执行域借用 [FoliaBlockPreview](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaBlockPreview.java)。先用 `available(player)` 判断本次连接是否支持 v1 虚影。在调用方已核对的当前区域内，向 `show(player, anchor, face, tool, targets)` 传入真实命中格、面、主手物品键及按顺序排列的目标格到拟放 `BlockData` 的映射。目标格是计划填入的位置，不能再沿命中面偏移。每次复核后重交有效计划，离手或目标失效时调用 `clear(player)`。服务不保留玩家、方块及可变的 `BlockData`，也不创建轮询任务。

[预览帧](../src/renderProtocol/java/org/zexnocs/teaneko/view/BlockPreviewFrame.java)只往已登记 `teaneko:preview/v1` 的连接发送，与世界展示协议 3 独立。每帧包含递增序号和最多 128 个物理位置。手杖每批最多尝试 64 次放置，门、床等一次可占两个位置。每格保留自己的拟放状态，同一状态只编码一次。计划变化立即替换，相同内容最早在 4 个玩家刻后续发，空计划撤销。客户端不上传候选格。原版、旧 Mod 或通道受阻的玩家可正常使用工具，服务器资源包本身不提供这一层动态虚影。

[客户端](../client-mod/src/main/java/org/zexnocs/teaneko/client/preview/BlockPreview.java)核对连接、维度、命中格和面、双手及已加载区块。[绘制](../client-mod/src/main/java/org/zexnocs/teaneko/client/preview/BlockGhost.java)按拟放状态取得当前资源栈中的方块模型，用原版半透明通道提交，保留深度遮挡。半砖可在原格合并，楼梯、栅栏、附墙火把和门的各部分按收到的属性选模型。床头、床尾和木桶可按模型绘制。箱子、旗帜等需要专用渲染或缺少模型时，用带深度遮挡的浅蓝色线框标明形状。没有可用形状时只标出格界。邻接变化、额外放置和权限检查以服务端实际执行为准，预览不能阻止放置。使用 v1 时，准星离开原格或改瞄另一面即停画。在服务端尚未撤销或替换计划时，重新对准原格原面且实物核验通过即可恢复，不延长原计划有效期。换槽、换手、实物变化、卸载、换世界、资源重载、退出、关闭本地绘制或连续 30 个客户端刻未续期都会清除计划。

### 光影切换核对

装有 Iris 的连接在原版收集本帧物品时选择路径。开启光影后，[本地物品图层](../client-mod/src/main/java/org/zexnocs/teaneko/client/WorldItemModel.java)使用原版 `submitItem`，让游戏按当前材质格式提交。关闭光影后，客户端直接绘制同一批已上传的网格。两条路径共用裁剪、亮度和摆动数据，无需服务端撤销与重发。资源重载、换世界、连接中断仍各自清理原来的状态。

客户端按实际推进的游戏刻判断绘制是否中断。光影编译时暂停十几秒，恢复后只会补有限的游戏刻，不会一次耗尽绘制限额。连续 100 个客户端刻没有完成绘制时，恢复原版虚拟展示。协商、上传和激活各允许等待 400 个客户端刻。提交本身抛错时立即回退，不用等满限额。

26.3 和 26.2 在改动前均拍到田间、架上及盆内幼苗，连续帧还发现了开启光影时等待虚拟展示的短暂缺口。改动后已回放两版的光影开关和低帧输入，并用原版提交队列核对分层、姿态和光照。最终光影像素、动态阴影和资源重载画面仍需在显示与输入完全隔离的环境复测。

首次世界加载成功后，[安装建议](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaClientNotice.java)通过当前连接登记的通道辨认客户端，仅向未登记者私发一次与客户端版本匹配的[安装指南和下载链接](../deploy/folia/README.md#选装下载页)。服务端装有 ViaVersion 时读取转换前的连接协议，否则读取 Folia 原生协议。没有匹配的发布记录就跳过推荐。此时无需等待资源包和本地网格就绪。换世界不重复提示，退出或关闭后同一账号的新连接不继承旧任务。

下节的分组参数只改变原版布局。Mod 使用本地 8×8 网格，按单格照明。两条路径从同一份实物快照得到方向、阶段、边框和动画。见[混合联机与回退](client-rendering-validation.md)及[性能实测](client-rendering-performance.md)。

## 相邻合并

输出方式和布局分开选择。以下参数仅作用于实体组合和虚拟组合，放在 `-jar` 之前。从 MC-1.5.0 起提供矩形和 8×8 组合，请使用同一次构建的插件与资源包。

| 启动参数 | 同一世界、区块和高度内的布局 |
|---|---|
| `-Dteaneko.render.merge=fixed` | 默认保持固定网格。原有 `-Dteaneko.render.width=1`、`2`、`4` 继续有效。指定 `8x4`、`4x8` 或 `8` 会强制平铺相应模型，适合对照复测。 |
| `-Dteaneko.render.merge=rectangle` | 从 4×4 开始，沿 X 合并至 8×4，沿 Z 合并至 4×8。 |
| `-Dteaneko.render.merge=square` | 在矩形规则上允许四个连通的基础网格合并至 8×8。不满足条件时可以保留矩形或 4×4。 |

动态模式请保留 `-Dteaneko.render.width=4` 或省略尺寸参数。其他基础尺寸与动态合并混用会导致本次展示初始化失败。启动后检查「方块渲染」日志里的输出、基础网格和合并上限。

沿任意一对基础网格的公共边，有两个实际占用格相接才尝试合并。例如同高同 Z 的 X = 2 与 4 起初各自显示，补上 3 后合并，拿掉 3 后拆回。仅对角相接不会合并。已有的有效组优先保留，可整体升为更大组。多个候选先按减少的展示数，再按 Z、X 升序选择，同位置优先沿 X。网格不跨区块，边框仍按真实邻接跨区块收边。

同组共用一个取光点和剔除范围。组内一格变化就要同步整组的槽位，集中变化在同一轮合并提交。普通生长与局部摆动不会改变占用关系。展示布局只存在于内存，切换时无需修改方块数据。

实体和虚拟模式都建议从固定 4×4 开始。集中生长、同时进场的同步开销较高时，可在密集且布局稳定的场景试用 `square`。只需连接两排或两列基础网格时可用 `rectangle`。经常改造边界、植株阶段分散或火把明暗差异明显时，优先保留小组。大组会扩大视野边缘的绘制范围，详见[实机选型](block-rendering-merge-validation.md#第五批-选型与回退)。

## 部署和回退

1. 按[构建与部署](../README.md#构建与部署)从同一次构建取得 Shadow JAR、资源包 ZIP 和 `.zip.sha1`。正常停服并备份世界、插件数据、旧包地址及摘要、启动命令和旧版产物。
2. 以已发布的 MC-1.9.0 为例，在 `plugins/` 中只安装一个 `TeaNeko-MC-1.9.0.jar`。将 `TeaNeko-MC-1.9.0.zip` 放到客户端可下载的位置，设置 `server.properties` 的 `resource-pack`、`resource-pack-sha1`，同一资源包沿用 `resource-pack-id`。见[同机分发资源包](../deploy/folia/README.md#同机分发资源包)。
3. 启用工坊或使用受保护存档时，按[启动保护手册](../deploy/folia/guarded/README.md)核验存档并使用同批独立引导。仅未受保护的普通测试服可直接启动 Folia，此时不支持虚拟组合和工坊存取。
4. 分别使用原版和配套客户端进服。原版接受资源包，内置资源匹配时核对本服可选包没有重复推送。检查孤立田、相邻田、原版耕地、栅栏门与不同朝向的架子。确认收获后仍有土面，离开视距或重新连接后显示最新状态。
5. 只回退合并策略时，正常停服，去掉 `teaneko.render.merge` 和 `teaneko.render.width` 两个参数，或显式使用 `-Dteaneko.render.merge=fixed -Dteaneko.render.width=4`。保留同一套插件、ZIP、摘要及引导方式，重启并核实日志为固定 4×4。
6. 引导失败时保持停服，复查插件、引导和 Folia 版本及摘要。受保护的世界不能绕过引导启动。仅需停用客户端绘制时，保留引导，在停服后给服务端 JVM 设置 `-Dteaneko.render.client=false`。需要回退整套版本时，按[启动保护手册](../deploy/folia/guarded/README.md)核验同一停写点的完整备份，成套还原世界、玩家、容器、插件数据、数据库和旧版产物及配置。

## 独立引导

仅适用于 [Folia 26.3 Build 31](../version.properties) 和 Java 25。启动包、补丁版服务端、库依赖都要与[版本清单](../src/foliaBootstrap/resources/folia-bootstrap.properties)及启动包内的 Paperclip 清单一致。启动前确认当前目录是服务器目录，已按正常流程准备服务端并接受其许可。

首次在用于构建或启动的服务器目录运行一次解包。下面的 JAR 文件名可按实际文件名调整。

```sh
java -Dpaperclip.patchonly=true -jar folia-26.3-31.jar
```

在项目根目录构建独立 ZIP。`-PfoliaHome` 指向上一步生成 `versions/` 与 `libraries/` 的目录，默认是项目下的 `run/`。常规插件构建不要求本地存在服务端。

```powershell
.\gradlew.bat foliaBootstrap -PfoliaHome="<本地目录>"
```

打包会先执行 `testFoliaBootstrap`，用锁定版本的协议和 Netty 队列核对展示元数据类型、写入失败、换世界、解绑与资源包确认。可用相同的 `-PfoliaHome` 单独运行该任务，无需启动服务器。

MC-1.8.0 为私有标牌增加了独立的三轴缩放。机器玻璃修复还更新了按连接观察方块重发的逻辑。从 MC-1.8.1 起，引导 ZIP 文件名包含插件版本。MC-1.9.0 增加玩家原生放置入口，仍锁定 Folia 26.3 Build 31。启用建筑手杖或升级虚拟展示时须停服并同步替换同一次构建的插件和引导。原有展示继续使用单位缩放。

产物为 `build/distributions/TeaNeko-FoliaBootstrap-26.3-31-MC-1.14.0.zip`。将 ZIP 解压到服务器根目录，保持 `bootstrap/TeaNeko-FoliaBootstrap.jar` 和 `bootstrap/lib/` 的相对位置。它们不放入 `plugins/`。依赖为 `sponge-mixin-0.17.5+mixin.0.8.7`、`asm-analysis-9.11.1`、`asm-util-9.11.1`，离线构建可用 `-PrenderLibraries=本机目录` 提供这三个文件。[构建任务](../gradle/folia-bootstrap.gradle.kts)校验摘要。Mixin 原包附带许可，另在引导 JAR 中保留 [ASM 许可](https://asm.ow2.io/LICENSE.txt)。

本地开发用 [`runFolia`](../README.md) 完成启动前核账和首次初始化。受保护的服务器使用[值守入口](../deploy/folia/guarded/README.md)，首次升级旧档需要先核账、备份和迁移。保留生产环境变量和原工作目录。值守脚本使用 `auto`，启用固定宽度 4 的合并和客户端协商。不能直接启动引导 JAR 跳过存档核验。

通用 [Linux 启动脚本](../deploy/folia/README.md)只用于未启用存储保护的普通启动。锁定引导不得自动追随新的 Folia 构建。启动日志应在服务端主入口之前分别确认连接注入与存储保护注入。摘要不符、缺库或注入未命中会在加载世界前失败。升级时需重新核对注入点、类加载顺序、元数据协议和联机回退。

## 扩展接入

新方块优先用[静态注解或动态提供器](examples/render/README.md)自动登记外观，两种输出共用同一声明。需要自行管理外观时，[展示服务](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaRenderService.java)由 Spring 提供。扩展在所属 Region 提交业务状态后发布可见快照，恢复时根据实物重建。平台不保存业务状态，不根据展示是否存在决定掉落、交互或计时。

### 独立模型与垂直堆叠

以下示例只说明声明方式。可以在扩展已有的具体类型上集中声明模型，无需为每个部件创建可领取物品。模型和贴图仍由[资源包构建器](../resourcepack/README.md#世界展示模型)验证。

```java
@FoliaViewModels({
        @FoliaViewModel(value = "example:body", rotations = {
                FoliaViewRotation.NONE, FoliaViewRotation.LEFT,
                FoliaViewRotation.BACK, FoliaViewRotation.RIGHT
        }),
        @FoliaViewModel(value = "example:indicator", detail = true, lift = 0.25f)
})
```

在已有放置、状态提交、区块恢复和拆除回调中使用同一套 API。`body` 和 `indicator` 是声明对应的 `NamespacedKey`，`partId` 是上层部件本次安装的 UUID。相同部件刷新时继续使用原身份。

```java
var light = powered
        ? new FoliaBlockView.Detail(partId, indicator, null, FoliaViewRotation.NONE)
        : null;
var view = new FoliaBlockView(instance.instanceId(), body, rotation, light);
renderer.show(block, view, null);
```

- 每个真实坐标对应一个 `FoliaBlockView`。基础层可以带一个独立的可选上层，二者朝向可不同。移除上层时重新提交仅含基础层的快照。
- 整个实物拆除时调用 `renderer.remove(block, instance.instanceId())`。迟到的旧实例移除不会删除同位置的新实例，业务延迟提交前仍需按真实放置身份复核。
- 三层堆叠使用三个实际 Y 坐标与各自的放置身份，分别调用 `show`。上层实物也可以拥有自己的部件。拆换中层无需重建整列。可见性由原版载体、模型几何及遮挡共同决定。
- 同一高度的同类基础模型需要拼接时，指定 `connected`。主体和边框使用[连片模型声明](../resourcepack/README.md#世界展示模型)。普通地表仅连角时保留完整外沿。[八邻框架](../resourcepack/README.md#八邻框架)分别记录四个对角，以便独立处理角柱和缺角。没有声明连接的部件不参与邻接索引。

### 私有标牌

[方块外观提供器](../src/main/java/org/zexnocs/teaneko/mc/core/block/api/IFoliaBlockViewProvider.java)的 `view` 只提供公开外观。需要私有物品与数量时，在同一提供器的 `label` 返回 [FoliaPrivateLabel](../src/main/java/org/zexnocs/teaneko/mc/core/render/api/FoliaPrivateLabel.java)。传入唯一候选玩家 UUID、当前权限判定、图标材质、可选物品模型、0 至 9999 的实存以及相对机身的布局。不要传递原物品、仓内数据或活方块。权限判定在玩家实体域运行，只读当前玩家和可安全共享的状态。

在方块所属 Region 完成存取、改品或授权变更后调用 `refreshView`。失权、无法核实或未定品时返回 `null`。自行管理外观的扩展在 `show` 后调用 `showLabel(block, instanceId, label)`，并在方向变化后同步更新。卸载、移除或替换实例会撤下原标牌。旧实例不得给同位置的新实物发布标牌。

`Layout` 按模型的 0～16 坐标给出图标中心 X、数字中心 X、共享中心 Y 和正面 Z、图标宽高及四位数总宽。[单品仓示例](schema/neko-pilot-art.md#摆放与切换)使用 `new FoliaPrivateLabel.Layout(4.74f, 10.3f, 8f, 15.85f, 4.64f, 6.03f)`。原版物品展示与可选客户端会在模型空间绕 Y 轴旋转半圈。原图正面朝 +Z 时，世界南、东、北、西依次用 `BACK`、`RIGHT`、`NONE`、`LEFT`。

原版和 Mod 共用同一条连接的两个虚拟编号，物品与数量均不进入公开网格或 Mod 快照。切换绘制模式时撤销旧编号并重新核验。离开订阅区块、拒包、断开或失权也会清理标牌。联机验收需用两名玩家同看一个仓，分别核对 0、999、1024、4096、撤权和重新登录。菜单数字图标仍限制为三位，完整库存使用标题或说明。

### 阶段与动画

静态部件可用 `template` 复用几何模板，不用注册背包物品。例如[三级杂草](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropVisuals.java)通过 `@FoliaViewModels` 成组声明，共用交叉枝叶的几何，贴图各自独立。

仅使用 `@FoliaViewModel(lift = 15f / 16)` 时，构建器从同类型的 `@FoliaItemModel` 读取全部形态和阶段。`Detail.form` 提供形态键，`stage` 传从零开始的阶段，静态部件传 `null`。未声明的模型、阶段或朝向会报告错误。空位只来源于没有部件或明确的移除。

[育种扩展](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropVisuals.java)根据田间状态发布土面、植株可见形态与阶段。[杂交架](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropRack.java)通过定义上的 `@FoliaViewModel` 绑定自身的方块生命周期。双尾麦成熟时附带 `new FoliaViewSwing(0.22f, 4)`，每段插值 4 刻。组合路径暂时抽出这一株，摆动后按原实例和修订合回。边缘变动只改基础层，替换、收获和区块卸载会撤销旧动作。恢复时传空，授粉轨迹和音效由业务事件控制。杂交架的载体与拆还由实物定义处理。展示层只读取邻接关系，不决定能否穿行或接粉。

### 同格静态装饰与噬元种外观

[ElementSeedAppearance](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/ElementSeedAppearance.java) 只根据已结算快照选件。种阶为 0～3，阶段为 0～7。按风、水、火、土、序、变传入六项非负精确实存，包含留存，复合成分由来源展开一次。容量、未来吸收量和操作权限都不参与选色。育成与传代见[田间指南](crop-breeding.md#在空架旁传代)。

在田块所属 Region 核实当前田、株和修订后，使用原有的 `FoliaRenderService` 发布整格。下面展示三阶盛放时的水七火三。

```java
var stored = List.of(0, 7, 3, 0, 0, 0).stream().map(BigDecimal::valueOf).toList();
var view = ElementSeedAppearance.view(fieldId, plantId, 3, 7, stored);
render.show(block, view, null);
```

同株变色沿用两个 UUID。清株保留田面时提交 `new FoliaBlockView(fieldId, view.base(), view.rotation(), null)`，移除整格才调用 `render.remove(block, fieldId)`。同一可见组合无需重复发帧。当前接口只算一次快照。后续若接入持续供给，来源侧按显色规则合并同阶段变化，稳定 1 秒或最长 3 秒后再核最新修订。首次、换阶段、原显色耗尽、空储及撤除立即更新。

- 阶段 0～3 共用早期轮廓，4～6 分早代和进化型，7 按四阶分别呈现一朵短萼、一朵展萼、三花、五花。自阶段 5 起按实存选色。空储保留暗色花形。占比至少 10% 的颜色才参与，与最高项相差不超过 6 个百分点的颜色并首，均按未取整的值比较。单主色时左右按合格色数取主主、主次或次三，等量按元素顺序。双强按固定顺序分芯，三至六项并首用均衡花芯，盛放时按两侧掩码点亮。副花固定。
- [资源生成器](../src/main/java/org/zexnocs/teaneko/mc/build/ElementSeedResources.java)从同一份 `parts()` 声明取件，复用 16 像素原图和锚点。每格按 24 像素定尺，根部抬高 15/16 格，双面交叉 ±45°。两个角各自按原位排片，南面读原片，北面读同一行的镜位片。居中片两面共用，宽底左右交换，缺片只省对应面。两面 UV 都正向读取，避免近侧同时挡住同一半花芯。只生成中件与独立侧件，不展开整株配比。三件共用一个 `Detail` 身份、朝向和修订，只参与绘制，保留原田选取与碰撞范围。
- 原版网格按面积 N 和行优先格号 i，把底、中、A、B 分配到 `i`、`N+i`、`2N+i`、`3N+i`。8×8 的最后一格使用槽 255。无附属件时可省略末两路，空码和缺位均显示为空。合并、拆分、替换和清除都按当次布局重建。逐格模式用 `teaneko:render/detail` 在同一上层组合中、左、右三件。
- 展示目录格式 2 标明角色。世界展示 `teaneko:view` v3 的标志 `0x04` 在中件之后携带 A、B 两个序号，缺省同时清除。普通和 Iris 绘制路径共用同格光照，装饰不参与准星改选。插件、独立引导、资源包和两版 Render 需同批核对。旧端无法协商时按连接保留原版接包与展示路径。

### 派生植株模型

同一作物在另一处需要不同尺寸或高度时，可在承载它的类型上独立声明派生上层。[栽培盆](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterBlock.java)使用以下参数。

```java
@FoliaViewModel(stageSource = "teaneko:crops", stageTarget = "teaneko:machines/planter/plants",
        stageScale = 0.86, detail = true, lift = 9f / 16)
```

构建器收齐所有声明后，按来源目录下各原始形态的相对路径和阶段号生成 `items/` 与 `models/item/` 两份入口。静态外观和派生结果不参与再次派生。目标目录不可重复，入口不能覆盖已有模型。运行时用 `FoliaItemModelUtils.derived(form, source, target)` 取得新形态键，原阶段号单独传入 `Detail`。

`stageScale` 必须为有限正数。构建器围绕底面中心 `[8, 0, 8]` 等比缩放元素端点和旋转中心，保留原贴图与 UV。含旋转的元素须提供三维数值 `rotation.origin`，缩放后的各坐标须在 `[-16, 32]` 内。原版网格和可选客户端各自按同一个 `lift` 抬高模型，几何中无需再叠加高度。

## 运行边界

| 层次 | 数据与执行域 |
|---|---|
| [场景](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaRenderScene.java) | 区块内在所属 Region 按坐标、实例与修订发布。只保存不可变外观，卸载丢弃。 |
| [邻接](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaTileLinks.java) | 同世界同高度最多检查八邻格。跨区块且当前 Region 已持有目标时直接刷新，其他区域合并受影响的位置，通过执行服务返回目标 Region。 |
| [尺寸与槽位](../src/main/java/org/zexnocs/teaneko/mc/core/render/model/FoliaGridSize.java) | 资源生成与输出共用宽、深和物品键。每层沿 X 逐行编号，上层偏移为宽乘深。中心按两轴独立计算，取光偏移由变换抵消并计入剔除范围。 |
| [布局](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaGridLayout.java) | 每层最多 16 个基础网格，各自维护占用位和输出组。边界或空实变化只检查受影响的邻组。独立高度分别拆合，不查询玩法或扫描附近实体。 |
| [组合](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaGridBatch.java) | 负坐标向下对齐。同一区块的改动共用一次延时提交。先撤销旧展示，再按最终布局输出基础层、上层及可选的两路装饰。局部摆动按区块、起始刻和时长共用回调，结束时按实例与修订回到当前组。 |
| [虚拟输出](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaVirtualDisplays.java) | Region 以完整区块快照发布变化。按玩家连接、世界和已发送区块订阅，只把有变化的组发给当前观看者，在玩家 Entity 域创建物品参数、分配编号和提交发包。离开、解绑和关服释放订阅与临时编号。 |
| [真实输出](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaWorldDisplays.java) | 保存本轮非持久展示的 UUID 和最后图像，校验归属后原位更新。快速重载时只检查实体加载事件送回的对象，回收同一次运行内已失去句柄的展示。不搜索附近实体。 |

[独立引导](../src/foliaBootstrap/java/org/zexnocs/folia/FoliaBootstrap.java)在 `org.bukkit.craftbukkit.Main` 之前加载 Mixin。展示传输的注入点为 [Connection.channelActive(Lio/netty/channel/ChannelHandlerContext;)V](../src/foliaBootstrap/java/org/zexnocs/folia/mixin/FoliaConnectionMixin.java) 的 `RETURN`，要求恰好命中一次。[连接观察器](../src/foliaBootstrap/java/org/zexnocs/folia/FoliaRenderChannel.java)在 Netty 的 `packet_handler` 前观察区块发送、移除、登录、重生和资源包推送或卸载。出站包写成功才发布变更，入站回执须对应本连接的包 ID 和已推送摘要。拒绝或失败会结束该次请求，必须重新推送才能确认。重生通知重绑当前世界，断线清除索引。网络回调不读 Bukkit 世界或存档。

插件通过 [ServiceLoader 接口](../src/main/java/org/zexnocs/teaneko/mc/core/render/bridge/IFoliaDisplayTransport.java)取得能力。[传输实现](../src/foliaBootstrap/java/org/zexnocs/folia/FoliaDisplayTransport.java)向服务器统一分配器申请实体编号，使用原版展示元数据包。启动组件不持有业务 Bean 或玩家目录，连接绑定在插件关闭前解除。展示编号、短码、网格位置和待播效果都不写入实物。

[配置阶段注入](../src/foliaBootstrap/java/org/zexnocs/folia/mixin/FoliaPackConfigurationMixin.java)借用注册表同步的往返，在原版准备推包之前判断内置资源。进服后的[可选客户端通道](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaClientChannel.java)另用插件消息协商绘制。Region 在原版组合编码前提交分层快照，[连接会话](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaViewSession.java)在玩家 Entity 域按可见集合发送。不同世界、区块、高度的快照独立，物品短码、布局和展示实体编号只用于原版。客户端只发送控制请求，不能提交实物状态。
