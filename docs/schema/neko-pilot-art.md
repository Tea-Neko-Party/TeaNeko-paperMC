# 猫猫工坊首版美术交接

[首版玩法](neko-pilot.md)与[无电力物流](neko-pilot-logistics.md)对应 **11 件成品、4 台机器的机身和 1 件联网部件**。四款一级插件共用原有芯片背板。另有 77 张菜单专用图，均可用原版资源包表现。方块、物品、图案与底图均为 16×16 像素。本文与[首版清单](sketches/machine-panels/pilot.json)是 MC-1.8.0 的美术交付范围。

![栽培盆、收集器、单品仓和工坊中枢的四个独立场景](sketches/machine-panels/previews/pilot/panels.png)

[机身、四向箭头与仓牌](sketches/machine-panels/previews/pilot/models.png) · [插件换装与救治](sketches/machine-panels/previews/pilot/garden.png) · [东西两片田分步汇收](sketches/machine-panels/previews/pilot/collection.png) · [按钮](sketches/machine-panels/previews/pilot/controls.png) · [状态灯与表管](sketches/machine-panels/previews/pilot/status.png)

## 取图与模型

清单中的 `root` 是仓库内的 [docs/schema/sketches/](sketches/)，`items`、`templateStems`、`models` 和 `menu` 内的源路径从这里算起。`currentAssetsFromProjectRoot` 从仓库根目录算起。键的命名空间统一为 `teaneko`。物品键为美术路径，实际注册身份由开发决定。只取清单内需要的素材，其他工坊设备和高等级插件留在画册。

| 成品 | 背包图标与资源键 | 机身 JSON 与全套贴图 |
| --- | --- | --- |
| 猫尾栽培盆 | [machines/planter](sketches/machines/assets/teaneko/textures/item/machines/planter.png) | [machines/planter/block](sketches/machines/assets/teaneko/models/item/machines/planter/block.json) · [贴图](sketches/machines/assets/teaneko/textures/item/machines/planter/) |
| 收集器 | [machines/collector](sketches/machines/assets/teaneko/textures/item/machines/collector.png) | [machines/collector/block](sketches/machines/assets/teaneko/models/item/machines/collector/block.json) · [贴图](sketches/machines/assets/teaneko/textures/item/machines/collector/) |
| 单品仓 | [machines/silo](sketches/machines/assets/teaneko/textures/item/machines/silo.png) | [machines/silo/block](sketches/machines/assets/teaneko/models/item/machines/silo/block.json) · [贴图](sketches/machines/assets/teaneko/textures/item/machines/silo/) |
| 工坊中枢 | [machines/workshop_hub](sketches/machines/assets/teaneko/textures/item/machines/workshop_hub.png) | [machines/workshop_hub/block](sketches/machines/assets/teaneko/models/item/machines/workshop_hub/block.json) · [联网部件](sketches/machines/assets/teaneko/models/item/machines/workshop_hub/online.json) · [贴图](sketches/machines/assets/teaneko/textures/item/machines/workshop_hub/) |
| 拨轮、簧片 | [machines/parts/paddle_wheel](sketches/machines/assets/teaneko/textures/item/machines/parts/paddle_wheel.png) · [machines/parts/reed](sketches/machines/assets/teaneko/textures/item/machines/parts/reed.png) | 两件平面零件，各取同名原图 |

每个机身的 `models/item/machines/<机器>/block.json` 与 `textures/item/machines/<机器>/block.png` 同名配对。保留该贴图目录下 `front`、`right`、`back`、`left`、`top`、`bottom` 六张 PNG，共用 `teaneko:item/machines/<机器>/` 前缀。机身图集 `block.png` 供部件按 UV 取样。中枢还需 [online.png](sketches/machines/assets/teaneko/textures/item/machines/workshop_hub/online.png)。

### 四款插件和除草剂

物品用下表的原图及 `iconTemplate` 生成一次，物品栏、配方图鉴与面板复用生成结果。清单里每个模板路径补上 `.png` 与 `.json` 即为完整的一对。套印校样可核对最终外观。不要给校样再印一层底图。

| 物品 | 原图，插件前缀为 `machines/panel/module/` | 套印校样 | 识别特征 |
| --- | --- | --- | --- |
| 施肥Ⅰ | [planter_fertilizer](sketches/machine-panels/assets/teaneko/textures/item/machines/panel/module/planter_fertilizer.png) | [成品](sketches/machine-panels/previews/finished/module/planter_fertilizer.png) | 扎口肥袋与绿芽 |
| 精收Ⅰ | [planter_gleaner](sketches/machine-panels/assets/teaneko/textures/item/machines/panel/module/planter_gleaner.png) | [成品](sketches/machine-panels/previews/finished/module/planter_gleaner.png) | 银刃、铜轴、红柄剪刀 |
| 除草Ⅰ | [planter_weeder](sketches/machine-panels/assets/teaneko/textures/item/machines/panel/module/planter_weeder.png) | [成品](sketches/machine-panels/previews/finished/module/planter_weeder.png) | 蓝瓶嵌在背板上，与单独的药瓶区分 |
| 定量Ⅰ | [planter_counter](sketches/machine-panels/assets/teaneko/textures/item/machines/panel/module/planter_counter.png) | [成品](sketches/machine-panels/previews/finished/module/planter_counter.png) | 斜划计数，轮数由菜单显示 |
| 除草剂 | [supplies/herbicide](sketches/supplies/assets/teaneko/textures/item/supplies/herbicide.png) | [成品](sketches/supplies/previews/finished/supplies/herbicide.png) | 蓝色瓶身、白色救治记号 |

- 插件取 [machines/chip.png](sketches/machines/assets/teaneko/textures/templates/machines/chip.png) 和 [chip.json](sketches/machines/assets/teaneko/textures/templates/machines/chip.json)，模板键 `teaneko:machines/chip`，印刷区 `[4,3,12,11]`。
- 除草剂取 [supplies/vial.png](sketches/supplies/assets/teaneko/textures/templates/supplies/vial.png) 和 [vial.json](sketches/supplies/assets/teaneko/textures/templates/supplies/vial.json)，模板键 `teaneko:supplies/vial`，印刷区 `[4,6,12,14]`。
- [穗刷](sketches/supplies/assets/teaneko/textures/item/details/ear_brush.png)是细节参考。刷头、铜钉和接穗屉已在盆模型里，穗刷不单发物品。母种沿用[既有种子袋](../../resourcepack/README.md#共用种子袋)和实际形态印记。用料、收成、关闭、返回沿用[基肥与猫尾穗](../../resourcepack/assets/teaneko/textures/item/crops/)、[田间面板](../../resourcepack/assets/teaneko/textures/item/crops/journal/)及原版物品。

## 摆放与切换

模型坐标为 0～16，中心在 `(8,8,8)`，正面朝南 `+Z`，向右为东 `+X`，向上为 `+Y`。俯视以北为上。出货铜箭头与指向板固定在收集器机身上，绕中心竖轴一起旋转。下表为模型局部旋转，正角将 `+Z` 转向 `+X`，不直接套用玩家视角的 yaw。

| 出货面 | 目标相对偏移 (X, Z) | 绕 +Y 的角度 | 面板图名 |
| --- | --- | ---: | --- |
| 南 | (0, 1) | 0° | `south` |
| 东 | (1, 0) | +90° | `east` |
| 北 | (0, −1) | 180° | `north` |
| 西 | (−1, 0) | −90° | `west` |

- **栽培盆**以 `(8,9,8)` 为土面中心。空盆只用机身，试种图以[双尾麦第 4 阶段](../../resourcepack/assets/teaneko/textures/item/crops/cat_tail/4.png)和[交叉片模板](../../resourcepack/assets/teaneko/models/templates/crops/cross.json)按 0.86 倍示意一株。实际形态和阶段由本轮状态确定。
- **收集器**只在单机模式按铜箭头表示实际出货面。联网时面板显示 `network` 和收货仓，停用相邻输出。暂时断网仍保留网络去向。
- **单品仓**的空牌净面为 X 2.23～13.77、Y 4.88～11.12、Z 15.75。初始留白。定品后左侧叠物品，右侧叠十进制实存，取空仍留物品和 0。试摆把图案中心放在 `(4.74,8,15.85)`，宽高 4.64，数字中心在 `(10.3,8,15.85)`，四位最多宽 6.03、高 2.01。牌面随仓一起转。四位库存用完整数字展示，菜单内可放在标题或悬停说明里。
- **工坊中枢**默认仅机身。联网时同原点、同尺寸、同朝向叠加 `machines/workshop_hub/online`，带亮屏和两盏灯。离线移走这件部件。是否自动汇收另看面板开关。

## 菜单状态

[清单](sketches/machine-panels/pilot.json)的 `menu` 每项给出名称、资源键与 `ready` 完整 PNG。将 `ready` 指定的文件按键放到 `textures/item/<键>.png`，供 [FoliaMenuIcons](../../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaMenuIcons.java) 复用。带模板的菜单图取 [finished](sketches/machine-panels/previews/finished/) 内 **16×16 校样**，独立图直接取原图。菜单不新增物品身份。其余总览、场景、说明和清单均不进资源包。放大图中的数字为实际数量示例，不写入 PNG 原图。

| 位置与状态 | 图名和操作 |
| --- | --- |
| [栽培盆五行九列](gui-layouts.md#猫尾栽培盆)上排 | 中间用 `idle`、`running`、`product_full`、`supply_low`、`untreated`、`withered`、`stopped`、`quota_done` 分别表示待启动、生长、满组、等肥、半程待药、退化、停机、定量完成。右上独立显示出货，仓满用 `sink_full`，盆可继续生长。 |
| 第二行中部进度 | `gauge_0`～`gauge_4` 每格四段。完成刻度取已完成比例乘 12 向下取整，再从左到右分给三格。75% 对应 4、4、1，50% 对应 4、2、0。精确进度及剩余时间另显。 |
| 第三至五行 | 取种 `return_seed`、空插件槽 `socket`、用料 `feed`、设置 `gear`、开始 `start`、预约 `stop_later`、停机 `stop`。紧急取种和放弃救治分别用 `end_take`、`give_up`，须看清损失再确认。按 1、8 调整轮数时复用 `minus`、`plus` 加数字。 |
| 仓与出货 | `untyped` 待定品，`typed_empty` 取空留品，`mismatch` 异品，`no_container` 无相邻目标，`no_silo` 缺仓，`revoked` 授权失效。未获查看权限的盆不展示品种或库存。 |
| 中枢与收集器 | `stock` 显示在线实存，`pending` 显示盆中待收，`collect_all` 单次入仓。开关 `enabled`、`disabled` 只表示自动汇收。主动退出用 `detached`，暂时卸载用 `unloaded`，网络断开用 `offline`。 |

主面板按栽培盆槽位表绘制。其余槽位与确认画面供美术试排。文案以[首版语言文件](i18n/zh_cn/neko-planter.json)和[物流文案](neko-pilot-logistics.md#简中文案接入)为准，显示物品名、状态原因、数量和恢复操作，便于未加载资源包的玩家识别。

## 已核对范围

按清单在临时目录用项目现有物品生成器核对首版 117 张物品与模型贴图，包括 4 款插件和除草剂的套印结果。5 份模型共 203 个部件、1,028 个面，已核对引用、边界、四向偏移和离线试摆。该数目包含菜单和模型辅助贴图，新增成品仍为 11 件。未修改正式资源包或玩法。开发接入后还需原版客户端检查世界朝向、仓牌文字、联网部件、槽位和无资源包时的文案。
