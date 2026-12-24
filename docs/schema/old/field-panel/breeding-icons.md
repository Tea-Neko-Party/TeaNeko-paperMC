# 育种面板的植物材质与图标

> 开发器于 2026/12/24 核对本地实现并归档。[实现与隔离服证据](../../../plan/old/breeding-interface.md)和[操作说明](../../../crop-breeding.md)单独维护。下文保留原设计及定稿时的状态，图中样例不代表生产服验收。

> **[第四版单页育种面板](breeding-ui.md)采用「阶段」方案。** 下图以右列为准。左侧九宫格优先复用田间阶段贴图，「印记」和「种袋」仅在缺少合适的阶段图时依次替代。三种画法供策划对照，游戏内无需切换。
>
> 新增一种植物，育种面板需要另画的植物贴图为 **0 张**。下图是选型草图。另见原版客户端的[密植田实拍](../../sketches/panel/dense.png)和[全部田况与无包对照](breeding-panel.md)。菜单图标尚未接入正式资源包。

![同一块田的第三、四版对照，从上到下依次为成熟、接粉、密植。新版田里显示植株，中间保留种子袋，最右侧使用不同工具](../../sketches/field-icons-compare.png)

看最后一排。八株都是卷尾双尾麦，**正中青角是本株，北边和西边两株还没成熟，西南空着**。用同一个种子袋铺八格时，玩家得逐个指过去才找得到哪两株还要等。换成现成的青苗和金穗，先看图就能判断大概，指向邻株再核对能否供粉。

## 同一株植物在三个位置怎么画

| 玩家想知道什么 | 使用的素材 | 卷尾双尾麦示例 |
| --- | --- | --- |
| 左侧九宫格里长着什么 | 按真实形态取[田间阶段贴图](../../../../resourcepack/README.md#生长阶段模型)。首批作物未熟用 `5.png`，成熟用 `7.png` | [青穗](../../../../resourcepack/assets/teaneko/textures/item/crops/cat_tail_curled/5.png)长成[金穗](../../../../resourcepack/assets/teaneko/textures/item/crops/cat_tail_curled/7.png)，形态仍是卷尾 |
| 正常收获能拿到什么 | 5 放实际产物，6 放现有[种子袋](../../../../resourcepack/README.md#共用种子袋)。上排只写物品名和预计数量，下一排的篮子、盾牌分别说明[属性点数和概率](breeding-ui.md#第一行看收成第二行看属性) | [猫尾穗](../../../../resourcepack/assets/teaneko/textures/item/crops/cat_tail_ear.png)预计收获 1～2 支，双尾麦种子预计收获 1～2 粒 |
| 空架上可能长出什么 | 13～15 的候选沿用各物种的种子袋，名称写物种和每次检测概率 | 双尾麦只列一袋，卷尾概率写在袋上，接粉前不预告抽中的形态 |

左侧只表达**未熟、成熟**两种状态。即便刚播下，也选能认出物种的图。小麦最初只有几根短芽，照搬到箱子里很像空位。示例里 40% 和 60% 都用青穗，真实进度看标题和中心格。田里仍按实际进度显示各阶段，成熟、供粉和变草按原规则判定。

以后扩种时的原始印记与种子袋回退方案见[后续物种图标](../../breeding-icons.md#以后加一种植物)。

## 哪些图标值得重画

![第一至三排对照六种形态的未熟图、成熟图和袋面印记。下方是共用标记、田块、操作与特性，每项均有十六像素原图和三倍预览](../../sketches/field-icons.png)

图中前三排都来自已有素材。第四版新画 **24 张 16×16 透明图标**，其中 8 张用于定位和状态、4 张用于操作、12 张用于现有特性。保留沙漏、篮子、盾牌、剪刀、锄头和返回箭头。图标只用于面板，点镰刀或手套无需携带对应工具。

| 位置 | 画面和含义 |
| --- | --- |
| 左侧与分隔列 | 本田用青角，空邻位留一个[小圆点](../../sketches/field-icons/field_blank.png)。3、21 用[细木条](../../sketches/field-icons/field_rail.png)，12 用[青釉扣](../../sketches/field-icons/field_divider.png)对准本田这一行 |
| 10 作物架 | [等亲本](../../sketches/field-icons/field_rack.png)时中央留空，[正在接粉](../../sketches/field-icons/field_pollen.png)时架内出现花粉。标题分别写还差几株、每次出苗概率 |
| 4 异常与 24 身世 | [警示三角](../../sketches/field-icons/weed_warning.png)提示风险或减速。已经变草时，田中沿用[普通杂草、蔓草、棘草](../../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropVisuals.java)。[双亲分支](../../sketches/field-icons/family.png)只表示这株出生时的亲本 |
| 17 对当前植株动手 | [镰刀](../../sketches/field-icons/action_reap.png)收获，剪刀摧毁未熟苗，[手套](../../sketches/field-icons/action_uproot.png)徒手拔草。三种形状和动作名都不同 |
| 26 处理田和架 | 有架用[架子与向上箭头](../../sketches/field-icons/action_remove.png)拆架。无架空田才出现锄头「还田」 |
| 8 确认 | 仅摧毁或还田时出现[红色印章](../../sketches/field-icons/action_confirm.png)。指向先读动作与损失，原格箭头取消。详见[同窗确认](breeding-ui.md#左键与菜单共用一次收获) |

### 两项特性怎么认

22、23 只放本株已有的特性。图案对应特性，和物种、等级无关。「回弹 1」与「回弹 3」都是一支卷穗，指向才看具体等级和作用。标题沿用[种子袋的符号与配色](breeding-ui.md#特性分行与配色)，只有一级的特性省略数字。可对照[卷穗](../../sketches/items/field-spring.png)和[护籽](../../sketches/items/field-reserve.png)的悬浮说明。下表沿用[现有特性表](../selection/crop-traits.md#特性表)。

| 适用范围 | 图案一 | 图案二 | 图案三 |
| --- | --- | --- | --- |
| 共用 | [易变 · 双向箭头](../../sketches/field-icons/trait_mutable.png) | [破限 · 冲出边界](../../sketches/field-icons/trait_limit.png) | [灵性 · 星光](../../sketches/field-icons/trait_spirit.png) |
| 共用 | [结实 · 饱满籽粒](../../sketches/field-icons/trait_fertile.png) | [保种 · 双叶护籽](../../sketches/field-icons/trait_reserve.png) | [传承 · 链环](../../sketches/field-icons/trait_legacy.png) |
| 共用 | [锁变 · 挂锁](../../sketches/field-icons/trait_locked.png) | [净苗 · 叶尖水滴](../../sketches/field-icons/trait_clean.png) | [瘪籽 · 干瘪种皮](../../sketches/field-icons/trait_shriveled.png) |
| 首批专属 | [小麦分蘖 · 同根双苗](../../sketches/field-icons/trait_tillers.png) | [蒲公英绒长 · 绒伞](../../sketches/field-icons/trait_fluff.png) | [双尾麦回弹 · 卷穗](../../sketches/field-icons/trait_spring.png) |

## 原版客户端怎么显示

- **有资源包。** [田间模型](../../../../resourcepack/README.md#生长阶段模型)会把同一张图排成多行或交叉枝叶。菜单只取其中的平面贴图。建议构建资源包时从现有形态声明生成菜单模型，邻株引用原图，本田模型再引用同一张四角图。每格仍是一件物品，无需逐种手写模型清单，也无需运行时合图。袋面印记是制袋前的源图，若选用它，需在生成时保留独立引用。
- **没有资源包。** 沿用[手册的原版替代物](../../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropJournal.java)，例如麦种、蒲公英、火把花种子。中心固定在 10，名称加「本田」，邻格写方位、物种和成熟状态。操作以名称区分，危险操作仍在原窗确认。仅菜单内的工具替代物隐藏攻击伤害、攻击速度等原版装备属性，参见[还田锄头](../../sketches/panel/plain-empty-26.png)和[收获按钮](../../sketches/panel/plain-ripe-17.png)。
- **交给开发器核对。** 原版客户端分别查看密植田和接粉架，检查四角是否挡住穗尖、两株未熟麦是否可辨、候选与留种是否仍为整袋。两种小麦的成熟图十分相近，品系以名称和说明为准。面板读取打开时的状态，悬停只读说明。
