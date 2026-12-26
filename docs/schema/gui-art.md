# 工坊、田间、玩家菜单与配方图鉴原图

MC-1.9.0 本地候选共有 15 张界面底图，均只覆盖箱子上半部。[回收机四页](sketches/machines/previews/recycler/ui/README.md)单独记录尺寸、槽位和入包名称。以下图册保留原有 11 张底图及其校样。

11 张背景只覆盖箱子上半部。接入时从 [menu-skins](sketches/menu-skins/) 根目录取同名 PNG，保持原尺寸和透明通道。物品、按钮、标题、进度和数字由客户端分层绘制。[预览目录](sketches/menu-skins/previews/)只用于核对，不打入资源包。

[工坊与田间六张面板](sketches/menu-skins/previews/overview.png) · [玩家菜单与图鉴](sketches/menu-skins/previews/menu_trays.png) · [定量、选物与确认](sketches/menu-skins/previews/workshop_trays.png) · [同一底图的状态变化](sketches/menu-skins/previews/states.png) · [三种行数与背包接缝](sketches/menu-skins/previews/inventory.png) · [页面布局与刷新约定](gui-layouts.md) · [标题字体与回退](../plan/old/gui-architecture.md)

| 页面 | 接入原图 | 像素 | 分区与识别 | 校样 |
| --- | --- | --- | --- | --- |
| 猫尾栽培盆 | [planter.png](sketches/menu-skins/planter.png) | 176×107 | 温室木托连起种袋、表管与产品。卧猫伏在左下，定量调节区保持平整 | [叠图](sketches/menu-skins/previews/planter.png) · [槽号](sketches/menu-skins/previews/planter_slots.png) |
| 收集器 | [collector.png](sketches/menu-skins/collector.png) | 176×125 | 蓝铁板、铜管和三铆钉漏斗表盘。表盘没有指针，从槽 10 查看单机去向 | [叠图](sketches/menu-skins/previews/collector.png) · [槽号](sketches/menu-skins/previews/collector_slots.png) |
| 单品仓 | [silo.png](sketches/menu-skins/silo.png) | 176×125 | 麦束、粮袋和宽木牌。存取并列，改品用暗底，网络在下方独立铜扣处 | [叠图](sketches/menu-skins/previews/silo.png) · [槽号](sketches/menu-skins/previews/silo_slots.png) |
| 工坊中枢 | [workshop_hub.png](sketches/menu-skins/workshop_hub.png) | 176×125 | 两条青釉管汇入铜牌。左组查成员，右组查库存与去向。远景灯楼与月色不指示在线状态 | [叠图](sketches/menu-skins/previews/workshop_hub.png) · [槽号](sketches/menu-skins/previews/workshop_hub_slots.png) |
| 出货详情 | [delivery.png](sketches/menu-skins/delivery.png) | 176×125 | 信笺两侧用暖红与青蓝双线收边，中央四行连续留白，供实际列表排布 | [叠图](sketches/menu-skins/previews/delivery.png) · [槽号](sketches/menu-skins/previews/delivery_slots.png) |
| 田间观察 | [field_inspection.png](sketches/menu-skins/field_inspection.png) | 176×71 | 左侧田垄和本田金角，中间三列装订页，右侧独立状态格和操作列 | [叠图](sketches/menu-skins/previews/field_inspection.png) · [槽号](sketches/menu-skins/previews/field_inspection_slots.png) |

## 选物、玩家菜单与配方

| 页面 | 接入原图 | 像素 | 分区与识别 | 校样 |
| --- | --- | --- | --- | --- |
| 盆选物与确认 | [planter_options.png](sketches/menu-skins/planter_options.png) | 176×107 | 两侧缀小白花，四行灰绿选物格与下方提示栏分开 | [叠图](sketches/menu-skins/previews/planter_options.png) · [槽号](sketches/menu-skins/previews/planter_options_slots.png) |
| 工坊列表与确认 | [workshop_list.png](sketches/menu-skins/workshop_list.png) | 176×125 | 蓝钢顶栏中央放概况，铆钉收在两侧，四行物品格加一行底栏 | [叠图](sketches/menu-skins/previews/workshop_list.png) · [槽号](sketches/menu-skins/previews/workshop_list_slots.png) |
| 玩家主菜单 | [main_menu.png](sketches/menu-skins/main_menu.png) | 176×125 | 庭院两侧悬铜灯，入口下方可见茶亭与小桥。卧猫和麦穗收在底栏，避开翻页与关闭位 | [首页](sketches/menu-skins/previews/main_menu.png) · [槽号](sketches/menu-skins/previews/main_menu_slots.png) · [切页](sketches/menu-skins/previews/main_menu_states.png) |
| 配方浏览与加工 | [recipe_browser.png](sketches/menu-skins/recipe_browser.png) | 176×125 | 左侧书脊与右侧彩色索引签，灰紫内页可排分类、物品、备选或两组加工材料 | [叠图](sketches/menu-skins/previews/recipe_browser.png) · [槽号](sketches/menu-skins/previews/recipe_browser_slots.png) |
| 工作台详情与用途 | [recipe_detail.png](sketches/menu-skins/recipe_detail.png) | 176×125 | 铜木方框围住九格，右侧独立托盘放产物，底部导航靠右 | [叠图](sketches/menu-skins/previews/recipe_detail.png) · [槽号](sketches/menu-skins/previews/recipe_detail_slots.png) |

[栽培盆初版原型](sketches/menu-skins/previews/planter_prototype.png)只供比对旧实测。接入用根目录的 [planter.png](sketches/menu-skins/planter.png)，其中 29–33 已让出完整横向托盘。停机定量时在设置图标两侧叠加四个调节键，撤下后不会留下四个独立按钮框。

### 玩家主菜单庭院版

首页、我的家、玩家传送和随机传送确认共用一张底图。首页六个入口之间不画固定槽框，第四、五行用低对比的茶亭、拱桥和水面衔接。切到名单后，床或头像可以排满前五行。

- **前五行**共 45 格。4、11–15、21–23 共 9 格的 16×16 内区各自为单色，覆盖全部首页入口、确认键和空名单提示。其余 36 格保留淡景。
- **底栏**的 45、47、49、53 各留一块 16×16 单色底。46、48、50–52 只画草叶、卧猫和麦穗，[槽号图](sketches/menu-skins/previews/main_menu_slots.png)不标这五格。
- **[同窗切页校样](sketches/menu-skins/previews/main_menu_states.png)** 依次展示撤去教程权限、随机传送确认、两种空名单和两种满页。末排分别高亮「我的家」的槽 39 和「玩家传送」的槽 10。

## 图层与定位

- **底图**用 8 位 RGBA 原色，左上角与箱子重合。仅上方两角共 6 个像素全透明，其他像素不透明，避免装饰区露出多余的原版格线。三、五、六行的最右列 `x=175` 分别有 69、105、123 个实像素。不要裁掉外沿、加留白或拉伸。
- **标题**从 `(8,6)` 起。所有原图在 `x=8…167、y=4…15` 都留有 160×12 的纯色区。底色 `#F3E6C8`，建议中文用 `#404040`。两色按 sRGB 计算的对比度约 8.38∶1。背景字形用白色且无阴影，中文另用默认字体。以稳定短标题配合槽内状态和悬停说明。
- **槽位**从 0 起算。行号为槽号除以 9 向下取整，列号为余数。18×18 外框左上角为 `(7 + 18 × 列, 17 + 18 × 行)`，16×16 图标左上角各加 1。进度表共用一条凹槽，三个图标仍各占一格。背景只到 `y=17 + 18 × 行数 − 1`，下方物品栏、背包、快捷栏、提示和鼠标由原界面绘制。
- **复用方式**为共用标题框、侧边铜扣、物流底栏、汇收托盘与列表格，再分别绘制机身与装饰。每页交付一张完整背景。沿用[工坊首版图标](neko-pilot-art.md#菜单状态)和[田间面板图](../../resourcepack/assets/teaneko/textures/item/crops/journal/)。动作缺失时清空对应物品即可，背景不含箭头、确认、开关、红叉或数量。

## 槽号速查

| 页面 | 对位依据 |
| --- | --- |
| 栽培盆 | 1 盆型，4 生产，7 出货。10 母种，12、13、14 进度，16 产品。19 取种，22 插件，25 用料或余料，31 设置，40 启停，43 关闭。另有停机定量四键，29 减 8、30 减 1、32 加 1、33 加 8，共留 18 格 |
| 六行物流共用 | 4 概况，45 返回，48 上一页，49 页码，50 下一页，53 关闭。按实际页面提供导航。联网收集器和中枢共用 28 待收、30 手动汇收、32 自动开关 |
| 收集器 | 10 方向或联网状态，12 负责的盆，14 网络。单机时不叠汇收操作 |
| 单品仓 | 20 存，22 取，24 改品，40 网络。仅在仓前取空后显示改品动作 |
| 中枢 | 10 收集器成员，12 单品仓成员，14 在线库存，16 收货去向。14 的实存与 28 的待收分开显示 |
| 出货详情 | 从盆 7 进入。9–44 的框与内区合计 162×72 像素，整片纯底。仅 9–35 排候选收集器或受影响对象，空时 22，40 预览解除，39 确认、41 取消，45 返回 |
| 田间观察 | 0–2、9–11、18–20 上北下南，10 为本田。3、12、21 保留原木栏。4–6、13–15、22–24 对齐三列读数。7 是进度或接粉、变草状态，8 只在确认时显示。16、25 留空，17 本株操作，26 田或架操作 |
| 盆选物与确认 | 储物索引 0–35 原位选物，38 按需查配方或取余料，40 提示，43 返回。确认页 13 母种、21 确认、23 取消、43 返回 |
| 工坊列表与确认 | 4 概况。三机子页 9–44 放列表或选物，储物索引 0–35 对应 9–44。改品时 20 旧品、24 新品。影响明细用 9–35，39 确认、41 取消。末行留给返回、翻页和关闭 |
| 玩家主菜单 | 4 教程，11 家、13 随机传送、15 玩家传送，21 选育、23 配方，49 关闭。名单用 0–44，45 上一页、47 返回、49 页名与页码、53 下一页按需显示。空名单仅 22 提示、47 返回。随机传送确认仅 21 确认、23 返回 |
| 配方浏览与加工 | 0–44 分类别、列物品或列备选，45、47、49、53 按需导航。空结果只用 4、22、47。加工用 1、4、7、22 和两侧材料与产品区，36、44 切组 |
| 工作台详情与用途 | 0 所查物品，4 工作台，5 无序说明，19–21、28–30、37–39 原料，34 产物，50 返回、51 上一条、52 查询方向与条数、53 下一条。框内空位保留 |

**切页时**，盆选物和确认切入 `planter_options`，三机列表和确认切入 `workshop_list`。从盆打开的出货和后续确认沿用 `delivery`。工作台专框生效时撤下原白玻璃框，其他加工页使用 `recipe_browser`。若整条路径必须沿用同一底图，按[版面与刷新约定](gui-layouts.md)使用可容纳全部子页的净底或普通箱子。标题、说明和权限仍由实际页面决定。

## 校样与验证范围

槽号图在可用位置标出零基编号，暖黄色标出条件动作、提示或导航，白色也包含可变列表格、只读位与原木栏。编号不代表该格总有内容或允许点击。

庭院版首页叠图采用项目实机画面中的标题和七个物品前景。切页校样中的头像、染料、导航和悬停为离线示意。其他叠图使用项目 16×16 素材、手绘物品和模拟字形。满页混排、堆叠数量和悬停用于检查轮廓与留白。实际标题、数字、提示与动作以开发接入为准。

核对了 11 张原图的尺寸、透明边界、最右列和标题净空。逐格检查了 336 处 16×16 内区，其中 295 处为单色（庭院版 13 处，其他十张图合计 282 处）。余下 41 处均在庭院版，分为 36 处淡景和 5 处底栏装饰。

按 1 至 6 倍离线合成 11 张主画面，并对照 12 组状态的前后画面。90 次合成中，标题和物品均落在预留范围，模拟背包区域逐像素不变。状态对照中只有被替换图标所在的内区发生变化。

负责人已在原版客户端核对庭院版首页、指定角色的 46 个家（首屏 45 个、次页 1 个）、翻页、槽 39 悬停和撤项保位，并通过可选 Mod 验证。集成与实机验收见 [GUI 计划](../plan/old/gui-refresh.md)。本页校样为离线合成。

![工坊与田间六张菜单叠图](sketches/menu-skins/previews/overview.png)

![玩家主菜单、配方浏览和工作台同格对照](sketches/menu-skins/previews/menu_trays.png)

![定量、选物与确认同格对照](sketches/menu-skins/previews/workshop_trays.png)
