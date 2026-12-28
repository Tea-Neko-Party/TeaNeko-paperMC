# 物品模型与资源包

美术资源放在此目录的 `assets` 下。`textures/item/` 中每张 16×16 PNG 生成一个物品入口，默认使用平面图标。设置[手持姿势](#手持姿势)可调整握持方向。提供[同名立体模型](#立体物品模型)即可使用自定义几何。扩展通过 [`@FoliaItemModel`](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaItemModel.java) 引用模型，服务器启动和物品创建都不读取图片。

## 猫猫抹茶

随包提供一个[独立物品定义](../src/main/java/org/zexnocs/teaneko/mc/feature/modeltest/MatchaKittenItem.java)，标识为 `teaneko:matcha_kitten`。物品和「模型测试」分类共用模型 `teaneko:icons/matcha_kitten` 和 [16×16 透明贴图](assets/teaneko/textures/item/icons/matcha_kitten.png)。载体是纸，无配方或饮用效果。

1. 在服务端安装 `build/libs/TeaNeko-MC-1.11.0.jar`，客户端启用同一次构建的 `build/resourcepack/TeaNeko-MC-1.11.0.zip`。只在自己的客户端测试时，直接把 ZIP 放入游戏的 `resourcepacks` 目录并启用即可。
2. 以 OP 身份执行 `/itembrowser`。选择「模型测试」或「全部物品」，把鼠标移到猫咪茶杯上，应能看到名称「猫猫抹茶」、描述「请勿搅拌，奶泡正在打呼噜。」和物品标识。
3. 左键点击猫咪茶杯领取一件带插件身份的「猫猫抹茶」，手持查看贴图。需要 `teaneko.item.give`，默认授予 OP。用它替代普通纸合成书时应看不到结果，换回普通纸后应可正常合成。
4. 在 `/recipes` 中找到同一物品，左右键分别查看合成方式和用途。样品尚未登记玩法配方，两个页面都会提示暂无记录，并可用指南针返回。

以下指令只用于对照外观。获得的是带同款模型的普通纸，没有插件身份，仍然可以参加普通纸的合成。

```text
/minecraft:give @s minecraft:paper[minecraft:item_model="teaneko:icons/matcha_kitten"] 1
```

若菜单里能读到物品名却看不到猫咪图案，先确认客户端已启用这次构建的 ZIP，再核对服务端下发的资源包地址和摘要。发布方式见[客户端验证与发布](#客户端验证与发布)。

## 作物与形态

[田间杂交扩种版](../docs/crop-breeding.md)的[作物原图目录](assets/teaneko/textures/item/crops)有 613 个 16×16 PNG 文件。29 种作物各备两种形态和八个阶段，共 464 个阶段位、58 枚种袋印记。另有 12 张插件产物图、3 张杂草图、70 张田间面板图（含 40 张特性图标），以及 6 张基肥、土面和架子原图。文件数包含复用同一图稿的路径。本批新增部分见[原图与成袋核对](../docs/review/MC-1.8.0/r3.md#资源与渲染)。

构建任务根据原图派生土面、架子和[菜单数字图标](#菜单数字图标)。1×1、2×2、4×4、8×4、4×8、8×8 共用同一份外观声明和[尺寸与槽位规则](../docs/block-rendering.md#运行边界)，新增外观无需按尺寸另写模型。

![育种田连片时的连续土面、水池与外沿，原版 26.3 客户端实拍](../docs/images/render-field-soil.png)

- 硝磷基肥使用 [`teaneko:crops/nitrophosphate`](assets/teaneko/textures/item/crops/nitrophosphate.png)。[单格土面](assets/teaneko/models/item/crops/breeding_field.json)与连片土面都不放猫爪牌。[连片土面](assets/teaneko/models/item/crops/breeding_rows.json)使用一张[16×16 碎土贴图](assets/teaneko/textures/item/crops/breeding_rows.png)，外沿木条和铜扣复用[单格图集](assets/teaneko/textures/item/crops/breeding_field.png)。相邻格隐藏共享边，斜角相接保留四边。普通耕地沿用原版贴图。
- [观察面板图标](assets/teaneko/textures/item/crops/journal) 使用 `teaneko:crops/journal/<小写图标名>`。[CropJournal](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropJournal.java) 同时指定原版替代材料。特性图标沿用 `trait_<标识>.png`。新增 28 张均使用绘画师交付的原图，图鉴和面板只显示当前物种开放的特性。构建时按 PNG 路径生成物品与模型 JSON。这些按钮不注册为可领取的物品，邻株复用未熟或成熟的阶段原图，接粉预测复用已有种子袋。查看[面板布局和点击说明](../docs/crop-breeding.md#看苗和留种)。
- 杂交架的背包图标仍为 `teaneko:crops/rack`。搭在空育种田上时使用[青釉矮架](assets/teaneko/models/item/crops/rack_single.json) `teaneko:crops/rack_single`。旧版[青耳双层架](assets/teaneko/models/item/crops/rack_double.json) `teaneko:crops/rack_double` 保留在包内，当前不再叠架。可查看[育种田与杂交架实拍](../docs/images/field-panel-irregular.png)。

物品栏显示袋装种子，田里按实际品系使用阶段模型。小麦、火绒麦和浮囊麦使用四排双面麦苗，其余作物使用两片交叉的双面枝叶。全部植株以土面为起点，外观从 0 到 7 变化，不随玩家视角转动。

下表保留 r2 的形态键。扩种版新增形态由[育种配置](../src/main/resources/breeding/hybrid.json)的 `model`、`binding.specialModel` 和 `binding.shape` 声明，按物种的模型路径在[作物原图目录](assets/teaneko/textures/item/crops/)查图。本批新株的特殊外观仅备图，未开放专属特性。

| 种子 | 初始样品模型 | 另一种外观 |
| --- | --- | --- |
| 育种小麦种子 | 展叶 `crops/wheat_seedling` | 卷叶 `crops/wheat_curled` |
| 蒲公英种子 | 散绒 `crops/dandelion_seedling` | 抱绒 `crops/dandelion_tuft` |
| 双尾麦种子 | 直尾 `crops/cat_tail` | 卷尾 `crops/cat_tail_curled` |
| 育种甜菜种子 | 普通 `crops/beetroot_seedling` | 红心 `crops/beetroot_heart` |
| 育种南瓜种子 | 普通 `crops/pumpkin_seedling` | 厚壳 `crops/pumpkin_thick` |
| 育种西瓜种子 | 普通 `crops/melon_seedling` | 红瓤 `crops/melon_red` |
| 育种胡萝卜种子 | 普通 `crops/carrot_seedling` | 分叉 `crops/carrot_forked` |
| 育种马铃薯种子 | 普通 `crops/potato_seedling` | 多芽 `crops/potato_sprouted` |
| 夜苔种子 | 普通 `crops/night_moss` | 挂露 `crops/night_moss_dewy` |
| 火绒麦种子 | 普通 `crops/fire_wheat` | 金穗 `crops/fire_wheat_golden` |
| 骨绒菊种子 | 普通 `crops/bone_daisy` | 双花 `crops/bone_daisy_twin` |
| 凝胶花种子 | 普通 `crops/gel_flower` | 黏蕊 `crops/gel_flower_sticky` |

`@FoliaItemModel` 的 `value` 指定默认模型，`variants` 声明需要额外检查的模型路径。两者都使用完整命名空间。注册表只登记一个物品身份，扩展在独立物品副本上切换模型。实际声明见 [NekoCrops](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/NekoCrops.java)。

同一物种的两种外观收获相同的主产物。r2 沿用[猫尾穗](assets/teaneko/textures/item/crops/cat_tail_ear.png)、[夜露](assets/teaneko/textures/item/crops/night_dew.png)、[火绒穗](assets/teaneko/textures/item/crops/fire_ear.png)、[骨绒球](assets/teaneko/textures/item/crops/bone_tuft.png)和[胶珠](assets/teaneko/textures/item/crops/gel_bead.png)。[扩种版七种新产物](../src/main/resources/breeding/hybrid.json)按配置的 `binding.product.model` 取图。其余 17 种主产物沿用客户端原版图标，南瓜收整瓜，西瓜收西瓜片。

## 工坊外观

[猫猫工坊](../docs/workshop-development.md)使用[交付清单](../docs/schema/neko-pilot-art.md)对应的 16×16 原图。机身和菜单图见 [machines](assets/teaneko/textures/item/machines)，除草剂见 [supplies](assets/teaneko/textures/item/supplies)。四款一级插件与除草剂由模板套印，成品预览图不打包。

栽培盆复用田间形态的八个阶段。扩种构建派生 464 组盆内物品入口和模型，引用原贴图，按声明缩放和抬高。单品仓的空白牌随仓体展示，授权连接另收品样和四位数字。数字引用原版字形，深色仓牌使用浅色数字，菜单的数字阴影保持独立。检查方法见[工坊实施记录](../docs/plan/old/neko-pilot-implementation.md)。

### 八机主窗

MC-1.11.0 开发版沿用原版九列箱子，机器区最多六行。下表对应 [菜单底图](assets/teaneko/textures/gui/menu) 下同名 PNG，键用 `teaneko` 命名空间。格号和操作以[服务端投料与取货契约](../docs/workshop-development.md#同窗投料)为准。旧管理清单和出货详情仍可使用各自的六行底图。

| 机器 | 底图名 | 行数与像素 | 动态内容 |
| --- | --- | --- | --- |
| 碾磨机、提取机 | `grinder_live`、`extractor_live` | 3 行，176×71 | 主料、当份进度、堵塞、产物和未锁余料 |
| 回收机 | `recycler_live` | 3 行，176×71 | 选料预览、已存余点、实存芽珀 |
| 单品仓 | `silo_live` | 4 行，176×89 | 品样、存入、实存、取出和留量 |
| 栽培盆 | `planter_live` | 5 行，176×107 | 插件、母种、补给、进度和收成 |
| 收集器、转运器 | `collector_live`、`transporter_live` | 5 行，176×107 | 来源、去向、工艺或线路与实送回执 |
| 工坊中枢 | `hub_live` | 6 行，176×125 | 九仓、所选仓的存取与同品合计 |

底纹、连线和装饰随底图绘制。空位剪影、按钮、阻塞和分段读数取自 [16×16 图标](assets/teaneko/textures/item/machines/panel/live)。空位用图标，选料或已有实物时按状态替换，勿把灰影烘进底图。复核、选仓和翻页共用机身时，也要检查背景不会压住变化后的图标和角标。

[WorkshopIcons](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/api/WorkshopIcons.java) 用 `@FoliaMenuIcons` 声明一次。短名取资源路径末段，须在该类整份声明里唯一。加工、栽培和回收用各自的 `_0` 至 `_8` 图标，帧号只供显示。按当前连接调用 `WorkshopIcons.icon(name, fallback, textured)` 创建独立副本。配套资源可用时使用平面模型，否则显示指定原版材料。两种外观共用槽号、点击权限和库存核验。

## 共用种子袋

![上排是六种独立印记，下排是共用袋底生成的六种图标](../docs/images/seed-packet-print.png)

只维护一张[透明空袋底图](assets/teaneko/textures/templates/crops/seed_packet.png)和一份[同名印刷区域声明](assets/teaneko/textures/templates/crops/seed_packet.json)。每个形态的原图仍放在 `textures/item/` 下。按下例声明后，Gradle 将每个图案分别印到同一张底图上。修改模板后运行 `gradlew resourcePack` 即可批量更新图标。

```java
@FoliaItemModel(
        value = "teaneko:crops/wheat_curled",
        variants = "teaneko:crops/wheat_seedling",
        category = "neko_tech",
        iconTemplate = "teaneko:crops/seed_packet",
        stages = 8,
        stageTemplate = "teaneko:crops/rows"
)
```

- `iconTemplate` 指向 `assets/<命名空间>/textures/templates/<路径>.png` 和同名 JSON。两者只在构建时使用，不注册物品，也不进入 ZIP。
- `{"print":[4,6,12,13]}` 以左上角为原点，依次指定左、上、右、下边界，不含右边界和下边界。在 16×16 袋面内留出 8×7 像素的区域。使用最近邻采样和透明叠加，只对主图与变体生效。
- [构建器](../src/main/java/org/zexnocs/teaneko/mc/build/ItemIconTemplate.java) 将成品写到 `build/generated/resourcepack/assets/<命名空间>/textures/item/<路径>.png`。原图不会被覆盖，服务器运行时只设置模型标识。未指定 `iconTemplate` 的贴图原样打包。
- 图标模板与生长阶段可以独立使用。只需要共用袋底时，省略 `stages` 和 `stageTemplate`。同一物品模型不能同时使用独立立体几何和图标模板。

## 生长阶段模型

每种形态在同名子目录中提供 0 到 7 的八张 16×16 PNG，例如 [卷叶麦](assets/teaneko/textures/item/crops/wheat_curled)。对应的模型标识为 `teaneko:crops/wheat_curled/0` 到 `teaneko:crops/wheat_curled/7`。阶段图直接绘制整株，不印袋底。

`stageTemplate` 引用 `models/templates/` 下的几何。用[成排麦苗](assets/teaneko/models/templates/crops/rows.json)或[交叉枝叶](assets/teaneko/models/templates/crops/cross.json)描述双面平面，保留 `textures` 对象，把 `layer0` 留给构建器逐阶段填入。漏图、模板缺失、坐标越界和重复几何来源都会中止构建。

下图由上到下依次为展叶麦、卷叶麦、散绒蒲公英、抱绒蒲公英、直尾双尾麦和卷尾双尾麦。图为放大预览。

![六种形态从左至右依次经过八个生长阶段](../docs/images/planted-stages.png)

## 给物品指定外观

以模型 `teaneko:icons/example` 为例。

1. 在项目中添加 `resourcepack/assets/teaneko/textures/item/icons/example.png`。使用 16×16 PNG，建议背景透明。构建会拒绝其他尺寸。
2. 在现有 [`IFoliaItemDefinition`](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/IFoliaItemDefinition.java) 具体实现类上标注 `@FoliaItemModel("teaneko:icons/example")`。
3. 保持原来的[注册和创建方式](../docs/extension-foundations.md#注册和创建自定义物品)。可以注册独立 Spring Bean，也可以由内容模块的 `items()` 提供定义。注解只指定外观。

下面的示例由内容模块提供，物品标识由调用方传入。示例只用于说明接口。

```java
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

/** 不同物品标识可共用同一个图标。 */
@FoliaItemModel("teaneko:icons/example")
record ExampleItem(NamespacedKey key) implements IFoliaItemDefinition {
    @Override
    public ItemStack createStack() {
        return ItemStack.of(Material.PAPER);
    }
}
```

通过 `IFoliaItemRegistry.create(key, amount)` 创建物品。注册表在工厂副本上设置声明的模型，再写入身份和版本。名称、描述等仍由工厂设置。若希望由工厂动态选择模型，省略该注解即可。直接调用 `createStack()` 只得到工厂的返回值。

模型标识由命名空间和路径组成，分别使用小写英文字母、数字、下划线、短横线或点。路径可用 `/` 分层，不能出现空段、`.` 或 `..` 目录段。省略文件扩展名和 `textures/item/` 前缀。建议使用扩展自己的命名空间，避免覆盖原版资源。

## 手持姿势

[暮铃手杖的原图](assets/teaneko/textures/item/tools/dusk_bell_wand.png)左下是握柄，右上是垂着暮铃的柳枝。背包、配方和快捷栏都沿用这张图。只需调整握持方向时，在 [同名物品模型](assets/teaneko/models/item/tools/dusk_bell_wand.json)里仅写 `display`。构建器自动补齐 `minecraft:item/generated` 和同名 `layer0`，资源包与两版渲染 Mod 共用构建结果。

- 第一人称使用 `firstperson_righthand` 和 `firstperson_lefthand`，第三人称使用 `thirdperson_righthand` 和 `thirdperson_lefthand`。
- 每个手持视角可设置 `rotation`、`translation`、`scale`，各含 X、Y、Z 三个数。角度用度，位移用像素，缩放 1 表示原尺寸。
- 核对左右手时，先看第一人称的杖头能否完整看见，再从侧面观察第三人称的握点和杖头朝向。不要为了调整手持姿势旋转原图。

## 立体物品模型

以杂交架为例，在同一命名空间下提供一对文件。

- [`textures/item/crops/rack_single.png`](assets/teaneko/textures/item/crops/rack_single.png) 是 16×16 像素图集，包含木纹、铜件、内耳和猫爪纹样。
- [`models/item/crops/rack_single.json`](assets/teaneko/models/item/crops/rack_single.json) 的 `textures.layer0` 指向 `teaneko:item/crops/rack_single`。每个元素用 `from` 和 `to` 定义长方体，按面选用主图 `#layer0` 或浅垄 `#soil`，用 `uv` 选取图集上的区域。

构建会检查同名贴图、非空 `elements`、起止坐标及每个面的方向和纹理引用。三维坐标各分量在 `-16` 到 `32` 之间，起点不能超过终点。UV 的四个分量在 `0` 到 `16` 之间。通过校验后，构建器保留几何并生成对应的 `items/crops/rack_single.json`。仅删除模型源文件并重新构建会恢复平面图标。

## 世界展示模型

在具体类型上用 `@FoliaViewModel` 绑定基础模型或上层部件，多个模型写进同一个 `@FoliaViewModels({...})`。静态部件可指定 `template` 共用几何，例如普通杂草、蔓草和棘草共用 `teaneko:crops/cross`，每个模型只提供同名 16×16 PNG。

同一份声明会生成原版模型、组合选择器及 [可选 Mod](../client-mod/README.md) 读取的 `assets/teaneko/render/catalog.json`。目录保存稳定外观键、模型、层次、阶段、旋转、抬升、邻接与所需能力。资源包不含执行代码。新增内置能力支持的外观只需发布新插件和对应 ZIP，详见[两个最小示例](../docs/examples/render/README.md)。

设置 `connected` 后，同名立体模型的元素可用 `"teaneko:edge": "north"` 标记只在北侧未连接时保留。还可使用 `east`、`south`、`west`。方向以未旋转的世界外观为准，模型空间的水平坐标要考虑原版物品展示的半圈旋转。构建器移除这些标记，按四边组合生成模型。没有标记的元素始终显示。

`textures.layer0` 使用同名主图，其他面还可用 `#rim` 等别名指向包内已有的 `命名空间:item/路径` 贴图。缺图、错误方向、主体被完全裁掉或生成路径冲突会中止构建。详见[分层和组合示例](../docs/block-rendering.md#扩展接入)。

### 八邻框架

[杂交架的单份模板](assets/teaneko/models/item/crops/rack_single.json)在根节点声明 `"teaneko:frame": {"inset": 2}`，`@FoliaViewModel` 的 `value` 和 `connected` 均指向同一模型。柱心到孤立格边的距离由 `inset` 指定，须大于 0、小于 8。

- 元素的 `teaneko:part` 用 `post` 表示以 X、Z 中心为原点的常规角柱，`tip` 表示只有对角邻居时的独立矮桩。未标记的浅垄在每格保留一份。
- `rail` 沿 Z 轴布置，可绕 X 轴倾斜。构建器按实际柱距伸长中段，保持绳头的宽度和下垂角度。南北共边归北格，东西共边归西格，交点归在场格中最北一行的最西格。
- 256 个邻接编号共用 151 份静态几何。重复几何写入同一索引的 `aliases`。客户端目录按生成后的静态模型登记，原版和已发布的选装 Mod 使用同一批几何，无需为绳和柱各生成展示实体。

### 箱子菜单背景

将不同页面的上半部 PNG 分别放入 [`textures/gui/menu`](assets/teaneko/textures/gui/menu)。构建按原图生成对应的独立字体。普通箱子、物品栏及悬停提示保留原版显示。画布尺寸、槽位留白和服务端调用见[给不同的箱子菜单配图](../docs/menu.md#给不同的箱子菜单配图)。

### 菜单平面图标

在已有声明上加 [`@FoliaMenuIcons`](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaMenuIcons.java)。`stages = {5, 7}` 同时展开主模型和全部变体。静态来源可直接写 `value`，或复用同类的静态世界展示。指定 `focus` 后，构建器以同一张前景图额外生成带定位标记的模型。菜单通过 `FoliaItemModelUtils.menuIcon` 选用，不另存贴图或登记背包物品。

### 菜单数字图标

用 `@FoliaMenuIcons(numbered = {...})` 声明原图标识，不必再填写 `value`。构建时只给这些贴图生成 `menu/<原路径>/number`，与原图、`flat` 和 `focus` 独立。沙漏的入口是 `assets/teaneko/items/menu/crops/journal/hourglass/number.json`。业务接入见[数字按钮示例](../docs/menu.md#数字图标)。

所有图标共用 30 个字形模型。`assets/minecraft/atlases/items.json` 把客户端自带的 `minecraft:font/ascii` 引入物品图集，`assets/teaneko/models/item/menu/digits/` 下的模型取出十个数字，分别放在个位、十位或百位。无需制作数字 PNG 或为每个数值保存一张图。替换原版 ASCII 字体贴图的第三方资源包可能影响字形。

原版客户端将底图与三位数字组合。`minecraft:custom_model_data` 的前三个浮点数依次为个位、十位、百位。`-1` 隐藏空位，`0` 是有效数字。例如 1 使用 `[1, -1, -1]`，101 使用 `[1, 0, 1]`。最后一条数字声明移除后，构建不再生成共享字形和图集条目。

## 分类与图标

在物品实现类上使用 `@FoliaItemModel(value = "teaneko:icons/example", recipeCategory = "materials")`，管理员预览和玩家图鉴都会在「材料」里显示这个物品。省略 `recipeCategory` 或使用空字符串时，物品只进入管理员预览，按 `category` 分类。例如，尚未开放配方的机器声明 `category = "machines"`，管理员可以在「机器」里找到它，玩家图鉴的分类和「全部物品」均不收录。两个分类都省略时，管理员可在「其他」里找到该物品。分类标识按原文精确匹配，不能带首尾空白。物品注册方式和持久标识不变。

用 [`@FoliaItemCategory`](../src/main/java/org/zexnocs/teaneko/mc/core/item/api/FoliaItemCategory.java) 在 `org.zexnocs` 扫描范围内的具体类上声明图标。可以标在内容模块、物品定义或独立类上。每个分类标识只登记一次。图标声明无需创建 Bean，嵌套声明类应为静态类。

```java
import org.bukkit.Material;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;

/** 使用原版铁锭作为材料分类图标。 */
@FoliaItemCategory(value = "materials", name = "i18n:item-browser:browser.teaneko.category.materials",
        icon = Material.IRON_INGOT)
final class MaterialCategory {}

/** 在纸上应用资源包模型。 */
@FoliaItemCategory(value = "machines", name = "i18n:item-browser:browser.teaneko.category.machines",
        icon = Material.PAPER, model = "teaneko:icons/machine")
final class MachineCategory {}
```

第二个声明需要 `resourcepack/assets/teaneko/textures/item/icons/machine.png`，也可以复用已有物品的模型标识。未注册图标的分类显示石头，名称使用分类标识。已注册的自定义模型缺少 PNG 时构建会报告错误。仅有图标声明的空分类不占用菜单格子。

游戏内查看方法见[物品浏览器](../docs/menu.md#物品浏览器)。

## NPC 姿势构建

在[根构建](../build.gradle.kts)的 `npcProjects` 登记一条不带扩展名的工程路径。同一目录提供同名 `.bbmodel`、`.png`、`.geo.json` 和 `.animation.json`。茶茶猫只取[小头版](../docs/schema/sketches/npc/chachamao-small/chachamao.png)，保留工程内的比例。构建按大纲读取骨架，逐项核对导出几何、面 UV、线性关键帧与内嵌图集。独立方形图集不改变普通物品的 16×16 要求。缺件、重复模型键、错配导出及无法用 Java 元素表示的变换会使构建失败。

工程的 `model_identifier` 决定模型键。以 `teaneko:chachamao` 为例，静态姿势为 `teaneko:npc/chachamao/still`，动作按 `assets/teaneko/npc/catalog.json` 选取 Java 物品定义。待机每 250 毫秒采样，招手和行走每 100 毫秒采样。茶茶猫共用一张 64×64 图集，生成静态 1 个、待机 16 个、招手 24 个、行走 12 个姿势。招手播放一次，其余两段循环。新增同类角色沿用相同的三个动作名，业务类型与互动另由服务端声明。

脚底为根，模型正面朝 −Z，物品显示上下文为 `NONE`。服务端只应用一次目录里的 `scale`。裁剪宽度取旋转后的水平直径，高度从脚底起算，单位均为格。点击和移动使用真实人形。原版 ZIP 和两版 Render 自带相同的目录、物品定义、模型及图集，全部参与 `teaneko-assets.index` 校验。插件 JAR 内置同一目录和索引。用 `verifyRelease` 核对所选成品和 ZIP 的目录字节。资源未匹配时，客户端保留正常收包流程。

## 构建与检查

在项目根目录使用 Java 25 执行以下命令。

```powershell
.\gradlew.bat resourcePack
```

| Gradle 任务 | 结果 |
|---|---|
| `generateResourcePack` | 编译生产类，校验模型绑定、图标底图、阶段模板、16×16 PNG 和立体几何，生成 `pack.mcmeta`、物品入口、几何、组合选择器、最终 PNG、服务端模型表和共享外观目录。 |
| `resourcePackZip` | 只从生成目录取成品，生成 `build/resourcepack/TeaNeko-MC-1.11.0.zip`。 |
| `verifyHybridRules` | [核对育种登记](../docs/breeding-rules.md#构建和验收)，将原版播种材料写入 `build/resourcepack/TeaNeko-MC-1.11.0.zip.starters`。 |
| `resourcePack` | 同时生成 ZIP 和播种材料清单，计算最终 ZIP 的 SHA-1，写入同目录的 `TeaNeko-MC-1.11.0.zip.sha1`。 |

`.zip.starters` 随 ZIP 和 `.zip.sha1` 一起交给 [Render 构建](../client-mod/README.md#独立构建)。这份文件仅供构建和验包，不并入 ZIP、共享素材索引或插件，也不单独发布。

`processResources` 将服务端模型表 `teaneko-render.json` 和本次 ZIP 的摘要 `teaneko-render.sha1` 写入插件，这两个文件不会进入客户端 ZIP。共享外观目录同时写入 ZIP 与插件 JAR，供连接双方核对。`check` 包含模型校验，`shadowJar`、`assemble` 和 `build` 都会生成独立资源包和校验文件。没有任何贴图或模型声明时，只会打包 `pack.mcmeta`。

构建会扫描生产源集根包 `org.zexnocs` 中的具体声明，包括模块内的嵌套类。未被引用的贴图也可以先打包。缺图时按错误中的类名与预期路径修正，删除或改名后重新构建即可清理旧模型。`assets` 接收物品 PNG、可选的同名手持或立体模型 JSON 和构建模板。`items/` 入口与 `pack.mcmeta` 由构建器生成。 资源包选择界面的介绍取自[渲染文案](../src/main/resources/i18n/zh_cn/render.json)的 `render.teaneko.pack.description`。改动这条介绍后重新构建资源包和同批插件。

示例贴图打包后的完整路径如下。

```text
pack.mcmeta
assets/teaneko/items/icons/example.json
assets/teaneko/models/item/icons/example.json
assets/teaneko/textures/item/icons/example.png
```

## 客户端验证与发布

资源包格式来自 [version.properties](../version.properties) 的 `resourcePackFormat`。当前按 [Minecraft Java 26.3](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-3) 的 `97.1` 生成。跨版本客户端需要另行验证资源包兼容性。

本地验证可使用[猫猫抹茶](#猫猫抹茶)。测试其他贴图时，可在模型预览中领取已注册物品，或替换对照指令中的模型标识。物品身份与配方识别应使用注册表创建的物品验证。

八机开发版的插件与资源包版本由 [version.properties](../version.properties) 指定为 MC-1.11.0。[Render 构建](../client-mod/README.md#独立构建)对应 26.3 的 `1.5.0` 和 26.2 的 `1.5.0-beta.1`，两端复用同一批 ZIP。上述为开发版本，八机新布局尚待联机验收。公开下载仍见[已发布的选装版本](../client-mod/README.md#给玩家)。使用 26.2 客户端时，服务器还需支持跨版本连接。教程里的合成示例使用游戏内工作台、物品图和数量。缺少正式模型时，配套 Mod 使用同一物品的原图。复核硝磷基肥、杂交架和栽培盆时，分别对照材料、数量、摆放位置和成品。

验证田间面板时，先用原版客户端接受服务端下发的同版 ZIP。加载完成后重新潜行右键育种田。手动加载本地 ZIP 不会发送成功回执。拒收时检查原版替代图标，翻页选种和单株说明应保持可用。配套 Mod 的同版内置素材通过协商时可省去本服可选包，强制包仍按服务器要求下发。虚拟展示的其他启用条件见[运行模式](../docs/block-rendering.md#运行模式)。

正式发布时，服务器的 `plugins/` 目录只接收插件 JAR。将 ZIP 放到客户端可下载的地址，把地址和 `.sha1` 文件中的 40 位摘要分别填入 [server.properties](https://docs.papermc.io/paper/reference/server-properties/) 的 `resource-pack` 和 `resource-pack-sha1`。每次更新后同步更新摘要。菜单初始化时会与插件内的摘要比对，已知不一致时回退到原版图标并记录警告。未配置摘要时无法识别旧包。构建任务不会上传资源、改动服务器配置或通知在线玩家重新加载。
