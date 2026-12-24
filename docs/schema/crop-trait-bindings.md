# 开发交接 · 用注解维护特性范围

> 2026/12/25。[已归档的注解范围、互斥、停用与旧种](old/traits/crop-trait-bindings.md)见[开发验收](../plan/old/breeding-traits.md)。本页保留后续物种的完整标识、目标与文案对照。

## 声明标识对照

下列为各物种扩展启用时使用的标识。第二列给 `include` 或 `exclude`，第四列专指调整突变率的 `targets`。标为横线的植物仍有各自效果，无须登记突变目标。未开放的物种和对应目标不提前注册。

| 物种 | 持有者标识 | 特性标识 | 定向加成目标 |
| --- | --- | --- | --- |
| 小麦 | `teaneko:wheat_seedling` | 分蘖 `tillers` | — |
| 蒲公英 | `teaneko:dandelion_seedling` | 绒长 `fluff` | — |
| 甜菜 | `teaneko:beetroot_seedling` | 积糖 `sugar` | — |
| 南瓜 | `teaneko:pumpkin_seedling` | 厚皮 `rind` | — |
| 西瓜 | `teaneko:melon_seedling` | 多汁 `juicy` | — |
| 胡萝卜 | `teaneko:carrot_seedling` | 双根 `fork` | — |
| 马铃薯 | `teaneko:potato_seedling` | 芽眼 `eyes` | — |
| 夜苔 | `teaneko:night_moss` | 凝露 `dew` | — |
| 双尾麦 | `teaneko:cat_tail` | 回弹 `spring` | `teaneko:spinning_flower` |
| 火绒麦 | `teaneko:fire_wheat` | 向阳 `sunny` | — |
| 骨绒菊 | `teaneko:bone_daisy` | 伴生 `companion` | — |
| 凝胶花 | `teaneko:gel_flower` | 黏粉 `sticky` | `teaneko:wood_grass` |
| 纺线花 | `teaneko:spinning_flower` | 捻度 `twist` | — |
| 木芯草 | `teaneko:wood_grass` | 木化 `woody` | `teaneko:oak_sapling`、`teaneko:willow_sapling` |
| 竹节草 | `teaneko:bamboo_grass` | 拔节 `jointing` | `teaneko:birch_sapling`、`teaneko:cherry_sapling` |
| 橡树苗 | `teaneko:oak_sapling` | 落果 `orchard` | — |
| 白桦树苗 | `teaneko:birch_sapling` | 纸皮 `bark` | — |
| 樱花树苗 | `teaneko:cherry_sapling` | 重瓣 `petals` | — |
| 柳树苗 | `teaneko:willow_sapling` | 扦插 `cutting` | — |

## 对照物种与文案

- 物种沿用 `species.teaneko.<物种标识>`，特性沿用 `trait.teaneko.<特性标识>` 和 `field.teaneko.trait.<特性标识>`。例如 `teaneko:cat_tail` 对应双尾麦，`spring` 对应回弹。用[起步种苗](i18n/zh_cn/neko-starter.json)、[育种物品](i18n/zh_cn/breeding.json)和[育种面板](i18n/zh_cn/breeding-panel.json)中的键核对，中文显示名不能当存档键。
- [手册文案](i18n/zh_cn/breeding-guide.json)是本轮新增和替换的键。沿用 `guide.teaneko.trait.<特性标识>.advice` 和 `.effect`。等级参数由特性声明提供，`change` 为变化量，`chance` 为百分数，`factor` 为倍率，`levels` 为保留的额外潜力。捻度用 `input` 表示线的数量，`output` 使用带数量和单位的本地化结果。尚未开放的目标不出现在手册中，回弹在纺线花开放前沿用已有卷尾说明。
- 各特性在[样式表](styles/breeding.json)中独立配色，旧标识和旧配色不改。阶位说明用 `guide.teaneko.trait.tier`，不展示隐藏血统。新物种特殊外观名用 `form.teaneko.<物种标识>.special`，普通形态可共用 `form.teaneko.normal`。
