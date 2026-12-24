# 首批作物选育验收记录

2026/12/24，本机隔离验证。本页保留升版前的选育开发包测量值和摘要。正式产物请核对 [MC-1.4.0 发布说明](changelog/MC-1.4.0.md#构建产物)。已发布的 MC-1.3.2 不含本次选育改动。功能范围见[开发计划](plan/old/crop-selection.md)、[策划归档](schema/old/selection/README.md)与[玩家手册](crop-breeding.md)。

## 已验证的玩法

| 场景 | 本批结果 | 回归入口 |
| --- | --- | --- |
| 原版小麦与蒲公英 | 同高八邻中仅有这两株成熟亲本。每轮 10 秒，50% 出苗，出苗后两种亲本各 40%，双尾麦 20%。双尾麦从潜力 0 级开始，当次不能突破。单次检测得到双尾麦的概率是 10%。 | [配对与预测](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropGenesTest.java) |
| 同族、回交与特性 | 两株起始小麦出苗后，首破概率 24.4%，卷叶概率 12.784%。0 级与 9 级回交，沿用亲本物种时抽到起始 8 级的概率为 0.00005%。检查锁变、传承、同名升级和三档突破变化。 | [品系测试](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropGenesTest.java)、[配种测试](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropBreedingTest.java) |
| 收获与种子 | 检查种子和产物独立结算，满包不改原株，拔草、挖田和重试不重抽。只拆架保留植株，清掉未成熟自然苗不发放收获。 | [田间操作](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/BreedingFieldTest.java) |
| 生长与减速 | 100 点生长的小麦原需 84 秒。第 20 秒出现普通草，第 40 秒出现棘草，第 60 秒一起移除。中间 40 秒只长了 20 秒，第 104 秒成熟。另查同刻变草、先后次序反转、离田结算、邻架先加载与拔除时重新计时。 | [生长曲线](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropGrowthTest.java)、[田间时间线](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/BreedingFieldTest.java) |
| 兼容和扩展 | 旧种保留历史组件，原有植株本轮时长不变。架下已有新田时不覆盖。验证外加属性、概率系统、两种遗传入口和组件保护。[ESC 指南](crop-esc.md)的 `MarkFamily` 示例另用本次 JAR 和 Folia 依赖独立编译。 | [旧架迁移](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/LegacyCropRacksTest.java)、[组件系统](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropSystemsTest.java) |
| 渲染 | 田面、架与植株能按实物状态重新生成。用同一静态几何模板注册三级杂草，切换后端保留品系与生长记录。 | [展示测试](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropVisualsTest.java)、[组合压力记录](block-rendering-validation.md) |

另用独立校验程序读取本次 JAR 的计算结果，按策划表的显示精度逐项比对，共 397 个数值相符。包括 0～21 级的出苗与突破表 130 项、平均等待时间 64 项、三项收益 68 项、单项补正 80 项、小麦时长与变草等 39 项和四组同点数示例 16 项。时长允许毫秒取整。这组比对未计入 Gradle 测试数，也未复算后期道具模拟。

## 26.3 客户端与隔离服

环境为 Java 25、Folia 26.3 构建 31、独立 H2 与本机回环地址。试验田使用临时插件副本布置指定状态。操作植株时，夹具在对应执行域调用生产交互入口，核对真实玩家背包、区块数据和界面。客户端通过容器点击进入预测并返回，服务端分别观察到一次左键事件。未将夹具或客户端工具放入交付包。

| 实景或界面 | 核对结果 |
| --- | --- |
| [三级草](images/crop-selection-weeds.png) · [棘草手册](images/crop-selection-weed-menu.png) | 草级可由高度和颜色区分。棘草页提示退化与预留用量，未开放药剂。另拔二级蔓草，返还一粒潜力 7 级、三项 60 / 60 / 60 的种子，原格清空。 |
| [架上成熟子代](images/crop-selection-rack.png) | 木架保留猫耳和铜箍，牌子上移，中央留空。点击架子收获后下方植株消失，架保留，背包收到种子，下一轮等待 10 秒。 |
| [空架占比](images/crop-selection-rack-menu.png) · [双尾麦入口](images/crop-selection-packet.png) · [卷尾预测](images/crop-selection-prediction.png) | 左键双尾麦种子袋查看详情。卷尾在新双尾麦中占 4%，在所有成功出苗中占 0.8%。点击返回后再次读到物种占比。 |

用实体组合模式写入三级草、带子代的架和一格第 2 版小麦数据，正常停服后换虚拟组合读取，再换回实体组合。两次读出植株、田块与架身份以及品系和返种摘要一致。旧小麦转到第 4 版后仍保留原身份、产量 6、本轮 126 秒和历史组件。清理试验田后，分别用未加夹具的交付 JAR 以普通方式和独立引导启动。两次均启用 21 个初始化器，注册并释放 10 个指令，完成正常停服。自动模式分别选择边长 4 的实体组合和虚拟组合。

## 构建与文件核对

用 Java 25 和离线依赖执行 `compileJava test processResources resourcePack shadowJar --rerun-tasks foliaBootstrap`，为独立引导指定本机隔离服目录及对应依赖。调整单架遮挡后再次执行测试、资源生成、打包和独立引导验证。

- 主测试 78 个套件、637 项，含作物模块 118 项。独立引导 3 项。失败、错误、跳过均为 0。
- Shadow JAR 核对入口、生成的 `plugin.yml`、版本、Folia 支持、10 条指令和项目类。未打入开发配置、旧类型、夹具或独立引导。
- 资源包内 83 张物品 PNG 均为 16×16。与原发布包逐文件比较，原有资源中只调整了[单架模型](../resourcepack/assets/teaneko/models/item/crops/rack_single.json)。新增地面、边框变体、三级草和三个组合入口。
- 插件内的 70 条映射及摘要与资源包匹配。用原版 26.3 的 `ClientItem.CODEC` 读取 1×1、2×2、4×4 三个组合入口，分支分别为 72、288、1,152，含 42 个空位分支。核对选择器序号、互斥模型、朝向、高度和格内偏移。
- 先前渲染批次的[不规则田形、堆叠和帧时间测试](block-rendering-validation.md)保留当时的包和测量条件。本轮只复核新增资源、玩法和切换，未重测全部性能窗口。

| 本轮产物 | 校验值 |
| --- | --- |
| `build/libs/TeaNeko-MC-1.3.2.jar` | SHA-256 `98756b675a641aceea7ec12ee5878ca48fbaebafccac9446cfca26beca3a494c` |
| `build/resourcepack/TeaNeko-MC-1.3.2.zip` | SHA-1 `24a04c227fb6ba4826f949059c773b28bc30d84e` |
| `build/distributions/TeaNeko-FoliaBootstrap-26.3-31.zip`，仅虚拟展示需要 | SHA-256 `9de0e1df0ec17ef847e3a5de5fd992344c420a2e66be1226fce5a7d355c3c30d` |

## 杂交架和三册手册

2026/12/24 在本地隔离服验证 [MC-1.4.0](changelog/MC-1.4.0.md) 新增的[杂交架配方](schema/old/selection/rack-recipe.md)和[三册手册](crop-breeding.md#杂交选育三册手册)。下列验证独立于上面的升版前数据。

- 对 Folia 26.3 稳定构建 #31 上已注册的配方，遍历物品标签中的 13 种栅栏门。两种尺寸的合成矩阵分别覆盖 4×3 和 9×8 种有序槽位对，共 1,092 次。逐次校验产物为同一份可堆叠的杂交架。另查改名的原版门、普通糖、普通栅栏、成品架、额外材料和四根木棍。校验基肥产量、旧名物品身份、图鉴产出与用途索引。见[田间测试](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/BreedingFieldTest.java)。
- 使用中文客户端从教程目录选择三本书，逐页检查实际换行，点击章节、上下目录页与页脚返回。中文界面按客户端实际书页宽度 114 像素排版，所有页面连同导航均在 14 行以内。基础教程手册共 9 页、属性图鉴 18 页、植物图鉴 4 页，均含目录。在 `/recipes` 从「猫猫科技」左键杂交架查看无序合成，点开 13 种备选门后返回，再右键基肥查到杂交架。见[菜单测试](../src/test/java/org/zexnocs/teaneko/mc/feature/mainmenu/FoliaMainMenuTest.java)。

## 仍需单独验收

- 本次仅验证隔离服，升级说明见[版本记录](changelog/MC-1.4.0.md)。上线前按[旧田迁移](crop-breeding.md#旧田迁移)成套备份玩家、容器、世界和插件数据。旧程序不能读新版的种子和田块，回退需同步还原存档。确认实际下发资源包的地址和 SHA-1，尤其注意同名旧包缓存。
- 真实玩家应在目标服核对保护插件权限、普通方块放置、手动点击和拾取、多人同田操作，以及邻区块分属独立执行域、分别卸载重载时的效果。隔离服没有使用生产数据库、外网分发或正式世界。
- 背包与箱子中的旧架可直接用，新架已开放合成。纺线花、穗刷、栽培盆、救草和育种道具、高级作物留在[后续策划](schema/README.md)。

## 杂草贴图生成

使用内置 imagegen 的透明背景模式分别生成原始植株。按不透明部分的范围取格心颜色，以 12×10、13×13、16×16 三种高度和宽度在 16×16 画布底部居中。下列链接为资源包源文件。实机截图独立保存于 `docs/images`。

<details>
<summary>一级普通杂草的原始提示词</summary>

[最终贴图 weed.png](../resourcepack/assets/teaneko/textures/item/crops/weed.png)

```text
Original 2D pixel art, single plant sprite texture for a voxel farming game. a low, asymmetrical tuft of five squat, sharply kinked yellow-green wild grass blades, one rusty ochre foxtail seedhead near the left, chartreuse tips and dark olive base. Humble and small. Silhouette is a fan. Square canvas, isolated on actual transparent background. Straight-on side elevation cutout, upright, centered on a single root point toward bottom center; no ground, no dirt, no pot, no roots hanging down. Fill the square with a simple legible blocky plant. This is an enlarged actual 16 by 16 pixel sprite, made entirely of large, grid-aligned solid-color squares each 1/16 of canvas width, no fine detail, chunky silhouettes, crisp hard steps, limited palette of five flat opaque colors, no smoothing, no shading gradients, no glow, no text, no grid lines, no frame, no items or UI. No micro pixels.
```

</details>

<details>
<summary>二级蔓草的原始提示词</summary>

[最终贴图 vine.png](../resourcepack/assets/teaneko/textures/item/crops/vine.png)

```text
Original 2D pixel art, single plant sprite texture for a voxel farming game. a middle-height invasive vine weed, a thick green-teal hooked stalk curling on the right and three broad drooping serrated blue-green leaves. Bright light jade tops, deep petrol shadows. Distinct lopsided spiral silhouette. Square canvas, isolated on actual transparent background. Straight-on side elevation cutout, upright, centered on a single root point toward bottom center; no ground, no dirt, no pot, no roots hanging down. Fill the square with a simple legible blocky plant. This is an enlarged actual 16 by 16 pixel sprite, made entirely of large, grid-aligned solid-color squares each 1/16 of canvas width, no fine detail, chunky silhouettes, crisp hard steps, limited palette of five flat opaque colors, no smoothing, no shading gradients, no glow, no text, no grid lines, no frame, no items or UI. No micro pixels.
```

</details>

<details>
<summary>三级棘草的原始提示词</summary>

[最终贴图 bramble.png](../resourcepack/assets/teaneko/textures/item/crops/bramble.png)

```text
Original 2D pixel art, single plant sprite texture for a voxel farming game. a menacing tall tangle of thorny dark burgundy brambles, with two thorn-studded thick crooked stems forking apart, angular purple leaves with a few coral spikes. Deep plum shadows and faded crimson tips. Silhouette is a prickly Y. No flowers. Square canvas, isolated on actual transparent background. Straight-on side elevation cutout, upright, centered on a single root point toward bottom center; no ground, no dirt, no pot, no roots hanging down. Fill the square with a simple legible blocky plant. This is an enlarged actual 16 by 16 pixel sprite, made entirely of large, grid-aligned solid-color squares each 1/16 of canvas width, no fine detail, chunky silhouettes, crisp hard steps, limited palette of five flat opaque colors, no smoothing, no shading gradients, no glow, no text, no grid lines, no frame, no items or UI. No micro pixels.
```

</details>
