# 菜单与前端模板

普通箱子菜单使用一至六行，每行九格。要在同一个窗口从背包提交物品，使用[投料菜单](#投料菜单)。条目很多时，使用[巨型箱子菜单](#巨型箱子菜单)，由客户端能力决定展示方式。箱子模板只保存标题、行数、槽位和图标，业务动作由调用方提供。另有普通容器布局、铁砧输入和书本确认。参见[扩展基础 API](extension-foundations.md)。

[菜单服务](../src/main/java/org/zexnocs/teaneko/mc/core/menu/README.md) 提供会话、交互和模板。独立的 [模板编辑器](../src/main/java/org/zexnocs/teaneko/mc/feature/menueditor/README.md) 维护权限、窗口和草稿。预览与注解菜单都从 `FoliaMenuTemplate.render()` 获得独立布局，代码定制只改动本次渲染结果。

## 主菜单与教程

输入 `/menu` 打开六行主菜单，左键进入功能，右键阅读教程。主菜单和教程目录只收录玩家功能，管理员也一样。操作和实机截图见[菜单外观和自动更新](gui.md)。管理工具集中在独立的[管理员菜单](#管理员菜单)。

玩家主菜单、「我的家」、「玩家传送」与随机传送确认共用六行 `main_menu` 背景。第 49 格在首页是关闭按钮，名单中可以是页码，空名单和随机传送确认中留空。进入子页时只变更格子，点击返回主菜单会重新执行 `/menu`。教程目录、选书页和管理工具保留各自原来的布局。

输入 `/guide` 进入教程目录。各功能的位置与主菜单一致，左右键都能阅读。单册直接开书，多册先选书。点章名可跳页，页脚的「章节」回到本章所在的目录页，「选手册」返回原来的选书页，单册的「教程目录」返回总目录。公开手册组可用 `/guide <入口标识> [页码]` 直达，页码从 1 开始。

安装[配套 Mod](../client-mod/README.md) 后，教程会用宽幅界面显示文字和插图。点击章节或用方向键、Page Up 和 Page Down 翻页。点击「放大文字」切换字号，正文较长时用滚轮或上下方向键继续阅读。合成页使用游戏内工作台和物品原图，按实际配方显示数量与位置。田地布局、收集器朝向和局域网络使用摆放示意图。普通书、未识别的页标和不完整的导航仍用原版阅读界面。

| 槽位 | 入口 | 从主菜单进入后的操作 |
|---|---|---|
| 11 | 我的家 | 选一个已保存的家，左键传送。还没有家时提示用 `/home set` 设家 |
| 13 | 随机传送 | 左键绿色染料确认，点箭头取消。直接执行 `/rtp` 仍立即开始搜索 |
| 15 | 玩家传送 | 左键玩家申请前往，右键邀请对方。对方在聊天栏点击接受或拒绝 |
| 21 | 杂交选育 | 两键都打开[三册目录](crop-breeding.md#杂交选育三册手册)，可选基础教程手册、属性图鉴或植物图鉴，也可用 `/guide breeding` 直达 |
| 23 | 配方图鉴 | 左键打开[图鉴](#物品浏览器)，右键读做法、栽培、收集和联网取货教程 |

`teaneko.menu.use` 和 `teaneko.guide.use` 分别控制主菜单和教程目录，默认授予所有玩家。两者可分别授权，入口与其教程沿用所属功能的权限。只有教程权限时可以直接用 `/guide` 选书。撤销教程权限会隐藏纯教程入口和右键阅读提示。主菜单不会授予传送、领取、管理等额外权限。

## 管理员菜单

游戏内输入 `/adminmenu` 打开三行管理菜单，独立权限为 `teaneko.adminmenu.use`，默认只授予 OP。可用权限插件向指定管理员授予这一节点和所需的功能节点。仅有模板管理或模型预览权限仍无法进入管理菜单。

| 槽位 | 入口 | 左键操作 | 所需功能权限 |
|---|---|---|---|
| 11 | 模型预览 | 打开 `/itembrowser`。领取还需要 `teaneko.item.give` | `teaneko.item.browse` |
| 13 | 菜单模板 | 通过 `/menutemplate list` 列出已保存模板 | `teaneko.menu.admin` |
| 15 | 插件状态 | 执行 `/teaneko`，在聊天栏查看版本与核心就绪状态 | `teaneko.command.status` |

有 `teaneko.guide.use` 时，右键可读相应管理教程，书页底部的「管理员菜单」返回 `/adminmenu`。每次打开和点击都会复核窗口权限，撤销权限后旧窗口的操作和阅读都会被拒绝。各功能指令仍使用原有权限，玩家仍可直接用 `/teaneko` 查询状态。

## 注册主菜单入口

在功能模块中新增一个带 [`@FoliaMainMenuEntry`](../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/api/FoliaMainMenuEntry.java) 的具体类。注解已包含 Spring 组件注册。以下示例展示已有指令与教程的组合，实际接入时使用自己模块的指令和权限。

```java
@FoliaMainMenuEntry(id = "recipe_shortcut", slot = 40, icon = Material.BOOK,
        title = "配方速查", description = {"查找材料的加工方法。", "可按分类浏览。"},
        permission = FoliaItemBrowser.RECIPE_PERMISSION, command = "recipes", actionLabel = "查配方")
public final class RecipeShortcut implements IFoliaGuide {
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(new FoliaGuidePage("选物品", "左键看做法。\n右键看用途。"));
    }
}
```

- 默认注册到玩家主菜单。管理入口在注解中写 `adminOnly = true`，例如[模型预览](../src/main/java/org/zexnocs/teaneko/mc/feature/itembrowser/FoliaModelTutorial.java)。归属由声明决定，`permission` 只决定能否操作该功能及阅读对应教程。
- `id` 全局唯一，`slot` 在所属菜单内唯一。左上角为 0，向右逐格递增，下一行从 9 开始。功能可使用 0 至 44，末行留给导航。玩家主菜单和教程目录保持六行，管理员菜单按最大声明槽位增加一行导航。启动时统一校验并发布完整目录，修改注解需重新构建并重启。
- 简单入口使用 `command`，填写本插件指令名和固定参数，省略斜杠。点击以玩家身份调用插件命名空间下的指令。只访问指令时无需实现接口。
- 需要选择目标或确认时，省略 `command`，实现 [`IFoliaMainMenuAction`](../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/api/IFoliaMainMenuAction.java)。可参考[随机传送确认](../src/main/java/org/zexnocs/teaneko/mc/feature/rtp/RtpMenuEntry.java)与[在线玩家选择](../src/main/java/org/zexnocs/teaneko/mc/feature/tpa/TpaMenuEntry.java)。同时声明两种操作会使目录注册失败。
- 实现 [`IFoliaGuide`](../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/api/IFoliaGuide.java) 即可提供对应教程。只提供书页时，所属菜单左右键都能阅读。一章一页，多章时每八章增加一页目录。为满足原版每本一百页的上限，超过 88 章会按完整章节自动分卷。正文建议每页九行以内，每行约十个汉字，给标题和导航留空。通用说明只写规则，作物条目只写当前对象。跨作物查询通过分类和目录选取，不在提示或连续正文里罗列所有作物。
- [`FoliaGuidePage`](../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/api/FoliaGuidePage.java) 的双参构造沿用手册主题图。需要单章配图时，把稳定的插图键作为第三个参数传入，再在 [Mod 插图表](../client-mod/src/main/resources/assets/teaneko/reader/plates.properties)中绑定图片。插图键与章名、显示顺序无关。
- 多册入口实现 [`IFoliaGuideCollection`](../src/main/java/org/zexnocs/teaneko/mc/feature/mainmenu/api/IFoliaGuideCollection.java)，按展示顺序声明各册的图标、书名、摘要和章节。书名在组内唯一，每册独立编页。分卷沿用原始册号和插图标识，超过 45 项的选书面板自动分页，末行留给导航。见[杂交教程](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropTutorial.java)。公开手册的页脚只返回已登记的同组目录，打开、翻页和点选均复核权限。管理教程仍返回管理员菜单。

[`FoliaMenuService`](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuService.java) 的 `openForViewer` 与 `updateForViewer` 在玩家实体域复核窗口权限和会话后生成布局。子页面可指定额外权限，普通更新和翻页沿用该权限。异步查询完成后使用原点击的玩家快照和会话标识更新，参见[家的选择页](../src/main/java/org/zexnocs/teaneko/mc/feature/home/HomeMenuEntry.java)。`withPlayerStage` 在回调期间借用玩家并返回可观察的工作阶段，按钮与后续阶段不得保留玩家对象。

## 物品浏览器

从 MC-1.11.0 开发版起，安装匹配的 TeaNeko Render 与 JEI 后也能[在背包中查看做法与用途](jei.md)。两种入口共用公开配方声明和 `teaneko.recipe.browse`。在图鉴中右键公开的加工机，也能查到它可处理的原料和产物。

| 入口或动作 | 权限 | 默认授权 | 操作 |
|---|---|---|---|
| `/recipes` | `teaneko.recipe.browse` | 所有玩家 | 左键查看该物品的合成方式，右键查看用途。管理员在图鉴内也只能查看 |
| `/itembrowser` | `teaneko.item.browse` | OP | 按分类预览所有已注册且带 `@FoliaItemModel` 的物品 |
| 模型预览中普通左键点击物品 | `teaneko.item.give` | OP | 在仍有浏览权限时领取一件由物品注册表新建的物品 |

打开、点击和更新均在玩家实体域复核窗口权限。领取时单独检查发放权限，背包已满时提示玩家，不覆盖物品或向地面掉落。背包中的成品保留原始名称、描述、模型和持久身份，不附加目录操作提示。右键、Shift、数字键、拖动或双击均不能领取。

1. 首页先显示「全部物品」，再按分类标识排序列出有物品的分类。图标提示包含分类名称和物品种数。
2. 选择分类或「全部物品」。共用模型的不同物品分别列出，保留原名和描述，附加物品标识和操作提示。每个目录的「全部物品」只合并该目录收录的物品，空分类不显示。
3. 普通目录每页最多 45 项。底栏箭头翻页，书本显示目录和页码，指南针返回分类页。没有条目时保留一页并显示「暂无内容」。
4. 玩家图鉴和管理员预览的物品列表都支持[巨型箱子菜单](#巨型箱子菜单)。配套 Render 可滚动查看、搜索物品标识。公开物品也可按中文名搜索。分类首页、配方详情和备选页保留各自的布局。

玩家图鉴按机器、材料、栽培插件、产物、种子、农用物资和工具分类。图鉴只查询[插件声明的配方](extension-foundations.md#配方声明与原料保护)。原版材料和产物只在相关配方详情与备选页中显示。详情页只供查看，制作时请打开对应的工作站或背包。

- **工作台合成**的顶部中央是工作台，左侧 3×3 九宫格显示原料，右侧显示单次产物和数量。有序合成按图案保留空格。查看用途时，左上角显示正在查询的物品。资源包加载成功时用独立的木框，未加载时用白色玻璃框。
- **无序合成**在工作台右边多一本绿色知识之书。每份材料各占一格，位置不限。悬停看制作条件。占一至四格且未限定工作台时，也可用背包的 2×2 合成栏。工坊配方均需工作台，包括只用三格的单品仓和收集器。
- **其他工作站与机器**仍在中央显示设备，左侧显示原料，右侧显示产物。催化剂标明保留。原料或产物超过九项时，用倒数第二行的箭头切换分组。

点有备选提示的原料可查看全部候选。工作台、加工、用途和备选页上，带有查询提示的公开插件物品都可以继续点开做法。例如从收集器进入拨轮，接着查看猫尾穗的来源。也可以先右键猫尾穗看用途，再点单品仓的产物图标查看做法。

底栏箭头切换配方，书本显示页码，指南针逐级恢复之前的配方、原料分组、候选页或物品页。工作台配方的这些按钮都在右下角。一次查询最多保留 16 层，已在当前路径查过做法的物品不重复跳转。未公布的物品只显示匿名提示。没有合成方式或用途时显示对应说明。图鉴路径始终只读，领取仍需另开管理员模型预览。

分类、物品、备选、非工作台配方和空结果使用 `recipe_browser`。工作台有序与无序配方使用 `recipe_detail`，不再叠加玻璃。已加载资源包时，仅在跨这两类版面时使用 `replaceForViewer` 核对原窗口、连接和权限后换窗。相同版面内的翻页继续更新原窗。没有加载资源包时，图鉴各页在同一窗口操作。模型预览仍是单独的管理功能。

管理员输入 `/itembrowser` 打开分类页。公开物品沿用图鉴分类，例如在「机器」里找栽培盆，在「种子」里找双尾麦种子。尚未开放制作的机器也可在管理员的「机器」中预览。启用配套资源包后，在「模型测试」或管理员的「全部物品」可查看[猫猫抹茶](../resourcepack/README.md#猫猫抹茶)。预览专用机器和测试样品不进入玩家图鉴。移除所有模型物品后，预览目录仍可打开「全部物品」。

在「农用物资」中左键硝磷基肥可查看无序配方。火药和骨粉各放一份，得到三份硝磷基肥。右键基肥可以查用途，左键杂交架能看到任意原版栅栏门加一份基肥的无序配方。在「种子」中查看双尾麦种子，在「产物」中右键猫尾穗查看栽培盆、单品仓等[工坊配方](workshop-quickstart.md)。两者都标有[田间来源](crop-breeding.md#第一次收获)。种子可在田里复种，或留作母种。自然杂交没有工作台产物条目，潜行右键空架看下一次检测和出苗后的物种占比。管理员可在 `/itembrowser` 左键领取杂交架和初始品系。双尾麦样品为 1 阶、潜力 0 级、基础 180 秒、4 / 4 / 3、无特性的直尾。

### 物品如何进入玩家图鉴

在已注册物品的 [`@FoliaItemModel`](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaItemModel.java) 中用 `recipeCategory` 指定两个目录共用的分类，例如 `recipeCategory = "seeds"`。留空时，仅管理员预览按 `category` 收录该物品，玩家图鉴的分类和「全部物品」均不收录。无模型物品、只有 PNG 或尚未注册的工厂不会进入这两个目录。

两个目录共用 [`@FoliaItemCategory`](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaItemCategory.java) 的分类名称和图标声明。同一分类标识只声明一次，名称引用语言文件。声明方法和图标示例见[分类与图标](../resourcepack/README.md#分类与图标)。

## 管理权限与指令

使用游戏内玩家执行 `/menutemplate`。权限为 `teaneko.menu.admin`，默认授予 OP；编辑器在实际打开、点击修改和保存时重新检查权限，撤销权限后不能继续变更草稿或保存。

| 指令 | 行为 |
|---|---|
| `/menutemplate create <ID> [行数]` | 新建空草稿并打开编辑器，默认六行，不覆盖已有模板。 |
| `/menutemplate edit <ID>` | 从已保存模板开始编辑，替换此前草稿。 |
| `/menutemplate edit` | 重新打开当前未保存的草稿。 |
| `/menutemplate view <ID>` | 只读预览已保存模板。 |
| `/menutemplate save` | 保存当前草稿，并检查磁盘模板是否仍为开始编辑时的版本。 |
| `/menutemplate name [名称...]` | 覆盖选中图标的名称；省略文字恢复捕获时的原名称。 |
| `/menutemplate lore [第一行 \| 第二行...]` | 覆盖选中图标的描述，用 `|` 分行；省略文字清空描述。 |
| `/menutemplate title <标题...>` | 修改草稿标题。 |
| `/menutemplate clear` | 清除选中槽位的图标。 |
| `/menutemplate reload` | 显式重新读取模板文件，首次加载失败后也可用于恢复。 |
| `/menutemplate list` | 列出已保存模板。 |

ID 使用一至六十四位小写字母、数字、下划线或短横线，以字母或数字开头，不使用系统保留文件名。标题、名称和描述支持 MiniMessage 展示样式，例如 `<gold>菜单标题`；命令、链接、悬浮和插入等交互标签不会作为模板交互执行。

## 编辑图标

1. 空手左键点击顶部箱子格，选中目标槽位。初始选中第一个格。
2. 左键点击下方背包物品，将其完整图标副本复制到选中槽位；也可把物品放在光标上，再左键点击顶部格复制。
3. 右键点击顶部格清除图标。Shift、数字键、丢弃键、双击、交换副手和拖拽均不会移动物品。
4. 关闭界面后，用 `name`、`lore`、`title` 等指令调整文字，使用 `/menutemplate edit` 重新查看草稿，最后执行 `save`。

所有库存移动都会被取消，原背包物品和光标物品保持原样。模板中的副本只能展示，不能取回背包。复制保留数量及完整组件。原版图标可直接显示，使用自定义模型的图标需要客户端加载对应的[资源包](../resourcepack/README.md)。

关闭编辑窗口或打开预览会保留当前纯数据草稿。退出服务器、插件停用或执行新的 `create` / `edit <ID>` 会丢弃未保存草稿。保存中的草稿暂不接受修改或替换，等待文件任务完成后可继续编辑。

## 模板文件与冲突

文件位于插件数据目录的 `menus/<ID>.json`。模板格式如下，`data` 必须使用编辑器生成的非空 Base64 物品数据，下面的占位文字不能直接使用：

```json
{
  "version": 1,
  "id": "example",
  "title": "<gold>示例菜单",
  "rows": 6,
  "slots": {
    "0": {
      "data": "由编辑器生成的 Base64 物品数据",
      "name": "<green>图标名称",
      "lore": ["第一行描述", "第二行描述"]
    }
  }
}
```

槽位从 `0` 开始，六行模板的范围为 `0` 至 `53`。`name: null` 保留捕获时名称；`lore: null` 保留原描述，`lore: []` 清空描述。文字覆盖单独保存，原始物品数据仍然保留。

保存会比较编辑开始时的原模板和当前磁盘内容。其他管理员或外部编辑器已经修改模板时，本次保存明确失败并保留草稿，不覆盖外部改动；执行 `edit <ID>` 可重新读取当前版本，但会放弃旧草稿。新建草稿的同名文件若已经存在，也会拒绝覆盖。

模板目录变化由文件服务监听并发布新的完整快照，也可以手动执行 `reload`。重载失败保留此前可用快照；未保存草稿继续保留自己的原版本，后续保存仍检查冲突。文件变更通知与业务菜单如何刷新由平台菜单绑定负责。

`FoliaMenuTemplateService.onReload` 交付本次订阅专属的注销句柄。相同回调实例不能重复订阅。回调在文件异步域执行，可以安排刷新，禁止阻塞等待文件队列。当前通知期间新增的监听器从下批开始接收变更。经托管队列写回同一通知链已经变更过的模板会被拒绝，后续独立编辑仍可保存。

## 箱子与其他容器菜单

`FoliaMenu` 是箱子布局，省略行数时使用六行；`FoliaContainerMenu` 提供 `HOPPER`、`DISPENSER` 和 `DROPPER` 布局。它们实现 [IFoliaInventoryMenu](../src/main/java/org/zexnocs/teaneko/mc/core/menu/IFoliaInventoryMenu.java)，共用 `FoliaMenuService` 的会话、按钮、物品移动保护和关闭逻辑。新布局可实现该接口，在 `createInventory(holder)` 中创建独立库存，并保留传入的 Holder 和声明大小。

```java
var menu = new FoliaMenu(Component.text("操作"), Map.of(
        0, new FoliaMenuButton(icon, click -> actionService.execute(click.player()))));
return menus.open(playerRef, menu);
```

图标从当前 Entity 域拥有的物品捕获为独立序列化快照。`FoliaMenuButton.described(stack, hints...)` 将提示追加到副本的描述，保留原始物品。按钮回调在后续 Entity 任务中执行，不能从库存事件中直接换窗口。异步动作的 `CompletionStage<Void>` 应覆盖全部业务副作用。同一会话的前一个动作未结束时不接收第二次动作。按钮闭包只持有服务和不可变业务信息，不缓存 `Player`、库存或世界活对象。

仅需在当前玩家实体域同步操作背包时，可用 `withPlayerAction((click, player) -> { ... })`。会话、布局版本和窗口权限验证通过后才借出玩家对象，动作需要额外权限时在回调内复核。借用只持续到回调返回，不可将玩家或库存传入后续异步任务。

| 动作来源 | 窗口替换、关闭或离线时 |
|---|---|
| 按钮构造器、`withAction`、模板的 `action` | 只摘除窗口对共享工作的观察。原操作由扩展负责。 |
| `withOwnedAction`、模板的 `ownedAction` | 撤回本次点击独占的工作。动作内部关闭窗口后才返回的句柄也会被撤回。 |

修改图标保留动作的取消约定。外部操作可通过 [ScopedStage.external](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#取消与期限) 提供真实撤销方法与期限。

箱子、铁砧、书本和模板编辑器共用 [FoliaMenuListener](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuListener.java)。注册完成后才接收新会话。停用先停止接收请求，再在锁外结束会话、撤销监听。注册期间关闭会回滚已经准备的资源。

`openSession(playerRef, menu)` 返回 `FoliaMenuSession`。句柄把操作绑定到打开时的玩家快照和会话标识。使用 `session.update(buttons)` 更新原窗口的完整按钮映射，省略的槽位会清空。标题或布局变化时，`session.replace(menu)` 返回新会话。使用 `session.close()` 关闭对应会话，可通过 `session.closed()` 观察关闭结果。

异步更新也可以使用点击快照中的 `sessionId` 调用 `menus.update(player, sessionId, buttons)`。旧请求无法改动后来打开的窗口。已排队但尚未执行的旧布局点击会取消。 窗口失效还会撤回排队的打开、更新、点击与结果反馈任务。实际关闭库存的调度单独保留。

`session.closed()` 可用于解除业务订阅。`session.close()` 只关闭自身，`menus.close(playerRef)` 关闭本服务拥有的该玩家窗口。运行期间停用组件须先组合 `closeAll()` 等待 Entity 清理，再调用同步 `close()`；完整停服期间只能尽力安排窗口关闭。关闭失败时窗口继续保有物品移动保护，允许恢复条件后显式再关闭。

### 可选 Mod 的槽位高亮

安装配套 Fabric Mod 后，箱式、漏斗、发射器和投掷器只读菜单的上栏仅在可操作处显示悬停高亮。空白、装饰和静态提示仍按原样绘制，有说明的图标仍可悬停阅读。玩家背包、普通箱子和未安装 Mod 的客户端保留原版高亮。点击权限和物品移动保护仍由服务端处理。

用 [`FoliaMenuButton`](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuButton.java) 声明操作区。仅传图标时为静态展示。构造时传入动作，或调用 `withAction`、`withPlayerAction`、`withPlayerStage`、`withOwnedAction` 后才可操作。`withIcon` 保留原声明。停用按钮时返回静态图标，避免绑定空操作。例如[栽培盆](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/planter/PlanterPanel.java)的空插件位先显示提示，停机且从背包选中合适插件后才绑定投料动作。已有物品、预览数量和只读进度都不能凭外观取得点击权。

服务端通过原版开窗和槽位更新同步[高亮标记](../src/renderProtocol/java/org/zexnocs/teaneko/view/MenuHighlights.java)。标题根样式的 `insertion` 标识窗口和协议版本，动作标记只写入图标展示副本的持久数据容器（PDC）。[客户端](../client-mod/src/main/java/org/zexnocs/teaneko/client/menu/MenuSlotHighlights.java)只读取当前窗口和悬停槽，不匹配可见标题，也不按容器编号缓存。窗口标记缺失或版本不匹配时沿用原版。高亮独立于菜单背景和世界渲染设置。

## 给不同的箱子菜单配图

原版 26.3 在容器背景后绘制标题，之后绘制槽内物品和悬停提示。项目用标题的独立位图字体铺出上半部，再把文字起点移回原位。效果见[实机截图](gui.md)，普通箱子和下半部背包沿用原版显示。无需改动原版通用箱子纹理，也无需菜单专用客户端 Mod。

1. 在 `resourcepack/assets/<命名空间>/textures/gui/menu/` 下放正式 PNG。宽度为 176，高度为 `17 + 18 × 行数`，支持一至六行。左上角对齐容器，标题从 (8,6) 开始。第一格物品从 (8,18) 开始，每格相隔 18 像素。把按钮图案、物品名称和数量留给真实图标，背景勿印操作文字。预览图放在资源目录外。
2. 构建资源包时[生成器](../src/main/java/org/zexnocs/teaneko/mc/build/MenuSkinResources.java)会为每张图生成对应的 `font/menu/<相对标识>.json`。不要手写字体表。插件与 ZIP 须来自同一构建。
3. 在对应功能中声明 [`FoliaMenuSkin`](../src/main/java/org/zexnocs/teaneko/mc/core/menu/api/FoliaMenuSkin.java)，打开窗口时在玩家实体域选择标题。下例使用[现有图鉴底图](../resourcepack/assets/teaneko/textures/gui/menu/recipe_browser.png)，`title` 为已本地化的普通标题。

```java
var catalog = new FoliaMenuSkin(new NamespacedKey("teaneko", "recipe_browser"), 6);
return menus.openForViewer(player, permission, viewer -> {
    var heading = catalog.title(title, 6, menus.hasMenuResources(viewer));
    return new FoliaMenu(heading, 6, buttons);
});
```

资源包不可用或行数不同，标题仍使用原文。已依赖资源包的窗口在本次连接失去配套资源时关闭。不同版面通过主动导航换窗，示例见[工作台详情与备选页](../src/main/java/org/zexnocs/teaneko/mc/feature/itembrowser/FoliaRecipePages.java)。

MC-1.11.0 开发版的[八机主窗](../resourcepack/README.md#工坊外观)按机身选底图。碾磨机、提取机与回收机为三行，单品仓四行，栽培盆、收集器、转运器五行，中枢六行。背包另计。以[回收机](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/recycler/RecyclerPanel.java)为例，原四页素材属于早期版面。现用 `recycler_live` 在同一三行窗选料、确认回收和复核弃余。菜单切换到不同标题或行数时，用 `replaceForViewer` 绑定原窗口再替换。持续授权等后果需要显示在标题时也按此处理。

自定义物品可在 [`@FoliaItemModel`](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaItemModel.java) 上声明 `menuFallback = Material.HOPPER` 等原版物品。未加载配套资源时，初次打开、翻页和自动刷新都只在独立的展示副本上替换 `teaneko` 模型。按物品身份选择，某个种子和分类封面即使共用一张图也能分开显示。未声明、没有物品身份或其标记损坏时显示原版载体。业务操作仍按原规则严格校验身份。

图标的材料、身份、数量、名称和提示保持不变，玩家背包实物、按钮快照及其他命名空间的模型也不变。例子见[未加载包时的图鉴](images/gui-catalog-plain.png)。自建测试容器若手工装配菜单服务，需要同时提供 `IFoliaItemRegistry`。

## 数据变化时刷新当前页

需要持续显示业务状态的页面使用 [`FoliaMenuService.watchForViewer`](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuService.java)。从 `openSession` 返回的会话或按钮点击取得窗口标识。每次切页重新登记，只让当前页响应，避免每隔若干刻查询所有打开的窗口。

新窗口准备接入订阅时，先校验权限，只显示空布局或没有操作的提示。把业务按钮留到订阅的首次绘制，此前菜单会拦下点击。具体的开窗顺序见[工坊面板接入](workshop-development.md#让第一次可见的点击就生效)。

下面是带异步查询的写法。`owner` 为玩家 UUID，`layout` 以已保存的家列表生成整页按钮映射。完整接入见[我的家](../src/main/java/org/zexnocs/teaneko/mc/feature/home/HomeMenuEntry.java)。只需读取已发布内存状态的页面可以省略查询函数，见[玩家传送](../src/main/java/org/zexnocs/teaneko/mc/feature/tpa/TpaMenuEntry.java)。

```java
var owner = click.player().uuid();
return menus.watchForViewer(click.player(), click.sessionId(), HomeService.PERMISSION,
        refresh -> homes.watch(owner, refresh),
        () -> homes.findAllHomes(owner),
        (viewer, homesSnapshot) -> layout(viewer, homesSnapshot));
```

1. 先登记订阅，再读取首屏。订阅函数返回该页专属的 `AutoCloseable`。数据源在变化提交后调用 `refresh.run()`，只发信号，不从通知线程访问在线玩家或库存。
2. 返回的完成阶段在首屏更新后结束。后续通知由页面合并。异步查询只读取业务快照，窗口仍有效时才在玩家实体域生成按钮。新数据到来时作废过时的查询结果。图标和可操作状态都相同时可省去槽位写入，绑定的操作仍取自最新页面。启用或停用按钮时，即使图标相同也会同步[高亮状态](#可选-mod-的槽位高亮)。
3. 动作执行时再次检查权限、目标身份和实际库存。切页、一次性 `update`、换窗以及断开连接会解除原页订阅。确认页也要观察目标变化，不能用点开确认前保存的按钮恢复现场。
4. 时间变化没有新的写入事件。对正在显示的倒计时，按下一次会改变显示值的时刻安排一次唤回。页面不再显示或计时暂停时撤销预约。生产和交付由业务模块推进，关闭窗口不应中断它们。

## 数字图标

在菜单类上用 [`@FoliaMenuIcons`](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaMenuIcons.java) 的 `numbered` 指定一张或多张已有贴图。构建会生成独立的[数字模型](../resourcepack/README.md#菜单数字图标)。同一张图可重复声明，也可以继续给普通按钮使用。下面用育种面板的沙漏演示，`title`、`name` 和 `lore` 由所属功能从语言文件取得，名称或说明里保留实际点数。

```java
@FoliaMenuIcons(numbered = CounterMenu.ICON)
final class CounterMenu {
    static final String ICON = "teaneko:crops/journal/hourglass";
    private static final NamespacedKey TEXTURE = FoliaItemModelUtils.parse(ICON, CounterMenu.class.getName());

    CompletionStage<Void> open(FoliaMenuService menus, FoliaOnlinePlayerRef player, String permission,
                               int points, Component title, Component name, List<Component> lore) {
        return menus.openForViewer(player, permission, viewer -> {
            var button = FoliaMenuButton.numbered(TEXTURE, Material.CLOCK,
                    menus.hasMenuResources(viewer), points, name, lore);
            return new FoliaMenu(title, 1, Map.of(4, button));
        });
    }
}
```

- [`FoliaMenuButton.numbered`](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuButton.java) 接收 0 至 999 的整数，越界抛出 `IllegalArgumentException`。物品数量始终为 1。返回的按钮可以继续绑定动作，数值改变时用新按钮更新会话。
- 在玩家实体域的布局工厂里调用 `menus.hasMenuResources(viewer)`。服务端需要公布包 ID 和匹配本次构建的 SHA-1，并确认当前连接加载成功。缺少摘要、拒绝、未完成或失败时使用传入的原版材料，不写入模型和数字数据。
- [独立背景](gui.md)在开窗时选择，同一窗口内的数据仍可更新。配套引导会核对本次连接的内置资源或原版推包结果，光影开关不影响菜单资源资格。相同内容重载不会撤销资源。真正失效时只关闭用到该资源的当前会话，避免残留缺失的模型或字形。普通窗口不会被强制换窗。示例见[育种面板](crop-breeding.md#看苗和留种)。

## 通用翻页菜单

[FoliaPagedMenu](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaPagedMenu.java) 适合有序的只读条目列表。构造时冻结顺序，页面从 1 开始。支持 2 至 6 行，末行为导航。条目可以是物品标识或其他不可变业务数据。每次只为当前页调用渲染器，按钮可各自绑定异步动作。

以下示例中 `menus` 为 `FoliaMenuService`，`items` 为 `IFoliaItemRegistry`，`keys` 为有序物品标识列表。权限留空表示公开菜单。

```java
var pages = new FoliaPagedMenu<>(menus, 4, Component.text("目录"), keys,
        (key, page) -> new FoliaMenuButton(items.create(key, 1)), null);
return menus.open(playerRef, "", () ->
        new FoliaMenu(Component.text("浏览"), pages.rows(), pages.page(1)));
```

`open(playerRef, permission, factory)` 会在玩家实体域校验权限后调用首屏工厂。上一页和下一页自动更新同一窗口。渲染器收到的第二个参数是该条目所在的页码，进入子目录时可以把它保存在返回按钮中。

```java
var back = FoliaMenuButton.named(Material.COMPASS, Component.text("返回分类"))
        .withAction(click -> categories.show(click, originPage));
```

将 `back` 作为子目录的最后一个构造参数，进入时从分类按钮返回 `children.show(click, 1)`。两级使用相同行数。窗口标题保持不变，导航栏标签随目录切换。页码随按钮绑定，不在共享服务中记录玩家当前页。

## 巨型箱子菜单

[`FoliaLargeChestMenu<T>`](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaLargeChestMenu.java) 复用 `FoliaPagedMenu<T>` 的条目顺序、按钮和返回动作。普通六行箱子留一行做导航。配套 Render 确认窗口后，按屏幕可用空间显示 12 列、5～7 行，一屏可以看 60～84 项。滚动只改变可见内容。机器能存多少物品由自己的库存决定。

| 客户端 | 浏览 | 搜索 |
| --- | --- | --- |
| 原版、只用资源包、旧 Mod、协商未完成 | 箭头翻页 | 不提供 |
| 配套 Render，菜单未启用搜索 | 滚轮或滚动条 | 不显示输入框，服务端拒绝搜索请求 |
| 配套 Render，菜单已启用搜索 | 滚动查看匹配项 | 由菜单声明可搜索的文字，清空后回到全部结果 |

默认用 `new FoliaLargeChestMenu<>(pages)`，需要搜索时再传入可公开的文字。下面取自[公开物品列表](../src/main/java/org/zexnocs/teaneko/mc/feature/itembrowser/FoliaItemBrowser.java)的做法。`keys` 只包含玩家有权查看的物品，`items.recipeNames()` 提供注册时生成的名称快照。

```java
var pages = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, title, keys, this::button, back);
var names = items.recipeNames();
var menu = new FoliaLargeChestMenu<>(pages,
        key -> names.getOrDefault(key, key.asString()) + " " + key.asString());
```

进入分类时调用 `menu.show(click, 1)`。从详情返回时沿用这次打开的 `menu` 和条目所在页码，普通窗口能回到那一页，增强视图能恢复搜索词和滚动位置。每次重新进入分类都用当时有权查看的条目新建菜单。

菜单通道独立于世界模型渲染。客户端绘制服务端发来的公开图标，点击时提交本次窗口、显示版本、格号和按键。服务端核验连接、会话、修订、权限和可用动作。普通分页始终使用原始条目。

## 投料菜单

[`FoliaDepositMenu<T>`](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaDepositMenu.java) 把玩家下方的背包和上方声明的投料位置关联起来。栽培盆、单品仓、中枢代存、回收机、碾磨机和提取机都用同一套选料操作，详见[工坊上手指南](workshop-quickstart.md)。未接入的普通菜单仍拦截背包操作。

1. 生存或冒险模式、光标为空时，点击本人下方 36 个储物格之一。左键以原叠数量为上限，右键一件。业务按品样和余位报价，实物仍在原格。已有选择时不能再从下栏改选，先用上栏撤选键。
2. 在已点亮的目标格按左键提交。按原连接、页面、机器权限和修订核对原槽、整叠件数及完整组件。[工坊交付](workshop-development.md#同窗投料)按本次报价从原槽扣料，不能因为后来腾出空间就多扣。新投主料可直接加工，回收格直接结算。单品仓改品仍须在仓前另行复核。
3. 撤选或提交前关窗只清预览。已受理的交付按原操作号核账，不能在关窗、换页或掉线时另行返还。库存的展示副本没有提取权，取货另走业务声明的按钮。Shift、拖动、双击、数字键与副手交换不能代替上述动作。

[加工面板](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingPanel.java)用 `new FoliaDepositMenu<Deposit>(Set.of(DEPOSIT), …)` 声明目标 10、选料规则及绘制。先开空的三行窗口，依当前会话号调用 `watchDepositForViewer`，订阅本人背包、机器和线路变化。首刷再发布可用按钮。追加时 10 保留机内实存，4 只读本次可投数，25 撤选。投前核对本次数量，不能把 4 或 13 的工艺显示绑定为提交入口。

[投料页](../src/main/java/org/zexnocs/teaneko/mc/core/menu/DepositPage.java)在选料、重绘及提交前核对原件。无选择时目标不得有动作。撤下全部目标动作即清空选择，点击其他有效上栏动作也会消费当前选择。换到不接料的确认或筛选页时用 `watchForViewer` 替换订阅。中枢选实仓后才为原仓绑定 29，换仓不沿用上一仓的报价。按页核对[槽号及复核键](workshop-development.md#同窗投料)，不要把底图上的空位注册成按钮。

## 注解模板与代码定制

扩展位于 Spring 根扫描包内，实现 [IFoliaTemplatedMenu](../src/main/java/org/zexnocs/teaneko/mc/core/menu/api/IFoliaTemplatedMenu.java) 并标注 `@FoliaMenuTemplateBinding(template = "ID")`。注解包含 Spring 组件声明，不需要再次添加 `@Component`。同一个模板可供多个菜单类复用。

```java
@FoliaMenuTemplateBinding(template = "settings")
public final class SettingsMenu implements IFoliaTemplatedMenu {
    private final FoliaExecutionService execution;

    public SettingsMenu(FoliaExecutionService execution) {
        this.execution = execution;
    }

    @Override
    public void customize(FoliaOnlinePlayerRef player, FoliaMenuBuilder menu) {
        menu.title(Component.text("玩家设置"));
        menu.icon(0, icon -> {
            icon.editMeta(meta -> meta.displayName(Component.text("点击确认")));
            return icon;
        });
        menu.action(0, click -> execution.runForPlayer(click.player(),
                borrowed -> borrowed.sendMessage("已确认。")));
    }
}
```

示例要求 `settings.json` 的第零槽存在图标。缺失图标时 `action`、`ownedAction` 和 `icon` 明确失败，便于发现模板与代码不一致；`button(slot, button)` 可新增或完整覆盖按钮，`remove(slot)` 可移除，`rows(int)` 可改变行数。调用 `templatedMenus.open(playerRef, SettingsMenu.class)` 打开模板菜单；运行期只读取初始化时编译的类型映射，不再次扫描 Bean 或注解。

文件热更新后，同布局窗口更新按钮；标题或行数变化会更换窗口并产生新会话。代码定制重新应用，因此代码覆盖的文字优先于模板外观。删除文件会关闭该模板的活动窗口。渲染失败时记录原因，图标渲染失败不会改写现有显示。`customize` 会重复调用，只用于构建外观和绑定行为，不在其中发物品、扣款或执行其他业务副作用。

定制器不能沿同一渲染分支再次打开或刷新同一玩家、同一声明类型的菜单。将后续操作放进按钮回调。重扫声明时打开菜单仍读取旧快照，新快照校验成功后才切换。

首次文件加载尚未完成时，业务菜单打开会明确失败，可在模板就绪后重试。若服务端或其他插件取消新布局的窗口打开，旧窗口仍保有物品移动保护，但其按钮已停用，应关闭后重新打开。 模板服务停止时撤回排队的文件调度和实体渲染。已进入文件写入的操作自行完成资源清理，迟到的窗口交给原会话关闭。

业务内存状态发生变化时，可调用 `templatedMenus.refresh(session)` 重新渲染原会话；标题或行数被热更新替换后，原会话句柄会结束。按钮里也可用 `menus.update(click.player(), click.sessionId(), buttons)` 更新当前布局。模板热更新不会覆盖管理员尚未保存的编辑草稿。 刷新进行中再次收到独立请求时共用本轮完成阶段，并把等待中的更新合并成一次后续渲染。

## 铁砧输入

`FoliaAnvilMenuService` 使用 Folia 提供的原生 `MenuType.ANVIL`，无需 NMS、反射或包协议库。图标只用于显示，全部物品移动取消；经验和材料费用为零。

```java
var input = new FoliaAnvilMenu(Component.text("输入名称"), inputIcon, "默认名称", confirmIcon);
return anvils.open(playerRef, input).thenCompose(submitted ->
        nameService.rename(submitted.player(), submitted.text()));
```

返回阶段在右侧结果槽确认后完成，包含玩家身份、会话标识和文本。关闭、离线、替换、取消和打开失败以异常结束。初始文本遵循原生铁砧五十字符限制。业务须自行校验确认文本。玩家不能取得输入或确认图标，窗口关闭前会清理虚拟槽。 会话结束会撤回排队的打开和确认任务，实体域的虚拟物品清理继续执行。

`cancel(playerRef)` 精确清理服务拥有的该玩家铁砧窗口；运行期停用前必须组合 `cancelAll()` 完成 Entity 清理，再调用 `close()`。完整服务器关闭阶段是否还能执行 Entity 任务取决于 Folia，不能使用插件热卸载代替正常停服流程。原生铁砧物品归还路径须纳入实机验收。

## 书本确认

```java
var book = new FoliaBookMenu(Component.text("说明"), Component.text("TeaNeko MC"),
        List.of(Component.text("这里填写说明文字。")), Component.text("[确认]"));
return books.open(playerRef, book).thenCompose(submitted ->
        actionService.execute(submitted.player()));
```

正文可提供一至九十九页，服务另加独立的最后确认页，避免正文截断遮住按钮。正文排版仍遵循原生书本限制。定义还可传入 `Duration` 设置有效期，默认两分钟，从请求提交起计时。每次请求只确认一次，回调验证所属玩家并进入其 Entity 域。替换、离线、取消、过期和服务关闭都会结束结果阶段。会话结束时也会撤销尚未运行的打开和确认任务。单个调用方取消结果视图不会取消会话。 平台可保留原生按钮直到有效期结束。回调只弱引用菜单服务，先核对会话身份，过期或重启前的按钮不会访问新会话的玩家。

原生客户端关闭书本没有对应的可观察事件，关闭书本不代表确认权立即失效。调用方可用 `books.cancel(playerRef)` 主动取消，或等待有限有效期；不能把确认当成客户端仍显示原书本的证据。服务不会为了关闭书本去关闭玩家其他窗口。

## 验证边界

自动化验证覆盖受控实体调度下的复制、权限、分页、分类返回、保存冲突和窗口关闭。Folia 26.3 隔离服已用原版客户端与可选客户端 Mod 逐页核对玩家菜单、配方和背包，并用双人连接核对同窗变化。与其他插件的事件配合以及实际跨 Region 执行另行核对。

高亮专项使用独立测试 Mod 加载菜单代码，在 Fabric 26.3 直连和 26.2 经 ViaVersion、ViaBackwards 连接时核对收集器配方页。两版的静态格均无悬停高亮，说明可读，返回按钮、背包和普通箱子仍有高亮。同窗换页后原按钮变为空格时高亮消失，普通箱子复用原配方窗口编号后仍正常。该项未覆盖机器投放实操。 MC-1.11.0 八机新界面仍需另验首帧、选料失效、双人操作、授权提示和关窗后的交付结果。

实施记录见[菜单底层](plan/old/menu-foundations.md)、[翻页与物品浏览](plan/old/item-browser.md)和[数字图标联机对照](plan/old/menu-number-overlay.md)。
