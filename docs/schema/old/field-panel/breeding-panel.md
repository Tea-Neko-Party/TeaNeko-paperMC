# 育种面板实拍

> 开发器于 2026/12/24 核对本地实现并归档。[实现与隔离服证据](../../../plan/old/breeding-interface.md)和[操作说明](../../../crop-breeding.md)单独维护。下文保留原设计及定稿时的状态，图中样例不代表生产服验收。

**2026/12/24 · Minecraft 26.3 简体中文 · [第四版单页育种面板](breeding-ui.md)**

每行是一种田况。先看「打开时」，再看同一页里鼠标指向不同图标的效果。左边九宫格的正中是本田，上北下南。右边只对本田操作。下方仍是玩家物品栏。

[空田和接粉](#空田和接粉) · [普通接粉的三维](#普通接粉的三维) · [跨级接粉精简版](#跨级接粉精简版) · [生长和预警](#生长和预警) · [成熟和收获](#成熟和收获) · [变草和返种](#变草和返种) · [缩放和无资源包](#缩放和无资源包)

![手种双尾麦生长到六成，左侧青角标出本株，中部从上到下是收成、三维、特性，右侧是剪刀](../../sketches/panel/growing.png)

在独立 Folia 26.3 构建 31 测试世界中，用临时取景工具把样例填入客户端原生三行箱子。图片由游戏直接截图，菜单里出现的名称、物品、文字和换行都由客户端渲染。有包组临时加载[策划图标](breeding-icons.md)，无包组只用原版物品。**本次核对显示，正式插件仍使用[现行检查页](../../../images/crop-selection-rack-menu.png)。**

## 空田和接粉

| 田况 | 打开时 | 指向图标 | 无资源包 |
| --- | --- | --- | --- |
| 无架空田 | [空育种田](../../sketches/panel/empty.png) | [本田](../../sketches/panel/empty-10.png) · [播种](../../sketches/panel/empty-13.png) · [搭架](../../sketches/panel/empty-14.png) · [还田](../../sketches/panel/empty-26.png) | [空田](../../sketches/panel/plain-empty.png) |
| 还田待确认 | [同窗确认](../../sketches/panel/restore.png) | [基肥不返还](../../sketches/panel/restore-8.png) · [原位取消](../../sketches/panel/restore-26.png) | [还田确认](../../sketches/panel/plain-restore.png) |
| 架旁没有亲本 | [缺两株](../../sketches/panel/missing.png) | [八格内补种](../../sketches/panel/missing-10.png) | [缺两株](../../sketches/panel/plain-missing.png) |
| 西北已熟，东侧未熟 | [缺一株](../../sketches/panel/waiting.png) | [已成熟的蒲公英](../../sketches/panel/waiting-10.png) · [还在长的小麦](../../sketches/panel/waiting-13.png) | [缺一株](../../sketches/panel/plain-waiting.png) |
| 小麦和蒲公英接粉 | [出苗 50%](../../sketches/panel/pollen.png) | [完整结果](../../sketches/panel/pollen-10.png) · [小麦](../../sketches/panel/pollen-13.png) · [双尾麦](../../sketches/panel/pollen-14.png) · [蒲公英](../../sketches/panel/pollen-15.png) · [三维遗传](#普通接粉的三维) | [接粉](../../sketches/panel/plain-pollen.png) |
| 0 级和 9 级小麦接粉 | [出苗 11.01%](../../sketches/panel/gap.png) | [小麦候选](../../sketches/panel/gap-14.png) · [潜力与三维](#跨级接粉精简版) | [跨级接粉](../../sketches/panel/plain-gap.png) |

![西北和东侧的两株亲本都已成熟，架内出现花粉，右侧一排三个候选种子袋](../../sketches/panel/pollen.png)

**第一次杂交看中心就够了。** 这一轮检测有 10% 的机会长出双尾麦。若只看已经出苗的结果，双尾麦占 20%。玩家指向对应种子袋才会同时看到两个比例。

![指向双尾麦的种子袋，分别显示每次检测和已经出苗时的概率，附起始潜力、突破限制和卷尾机会](../../sketches/panel/pollen-14.png)

## 普通接粉的三维

**起始小麦和蒲公英接粉，三项说明各从 [5 行](../../sketches/panel/pollen-22.png)缩到 3 行，含标题。** 指向原来的三个图标就能读到基准、适用的苗和封顶前的升平降概率。保留每个方向的合计，省去其中恰好加减 1 点的占比。[显示规则](breeding-ui.md#普通接粉的三维)已采用。

![沙漏提示三种苗的生长基准同为 5 点，封顶前上调 40.6%、持平 20.3%、下调 39.1%](../../sketches/panel/compact-pollen-22.png)

| 指向 | 基准 | 升 | 平 | 降 |
| --- | --- | --- | --- | --- |
| [沙漏 · 生长](../../sketches/panel/compact-pollen-22.png) | 5 点 | 40.6% | 20.3% | 39.1% |
| [篮子 · 产量](../../sketches/panel/compact-pollen-23.png) | 3 点 | 38.6% | 20.7% | 40.7% |
| [盾牌 · 抗性](../../sketches/panel/compact-pollen-24.png) | 3 点 | 39.5% | 20.5% | 40% |

**什么时候分开写。** [两株起始小麦](../../sketches/panel/compact-pollen-wheat.png)只能出小麦，第二行直接显示「小麦 · 封顶前」。换成[潜力均为 3 级的小麦和蒲公英](../../sketches/panel/compact-pollen-grouped.png)，亲本物种的生长基准同为 11 点，新物种双尾麦从 0 级起步，基准只有 5 点。同一次悬停分两组列出，各看各的升平降。

主图为 960×720、界面缩放 3。另看[1280×720、缩放 2](../../sketches/panel/compact-small-pollen-22.png)和[无资源包的原版时钟](../../sketches/panel/compact-plain-pollen-22.png)。三组亲本的点数见[田况样例](../../sketches/panel/samples.json)。

## 跨级接粉精简版

**同一对 0 级和 9 级小麦，潜力从 10 行缩到 4 行，三维各从 11 行缩到 4 行，均含标题。** 这组图片展示[已采用的精简版](breeding-ui.md#跨级接粉精简版)，鼠标指向原有图标即可查看。原来的逐级长表保留在图册中对照，见[潜力](../../sketches/panel/gap-5.png)、[生长](../../sketches/panel/gap-22.png)、[产量](../../sketches/panel/gap-23.png)和[抗性](../../sketches/panel/gap-24.png)。

![起始潜力提示，3 到 4 级占 98.88%，其下列出两档的概率和上限，最后一行给出最高 8 级的机会](../../sketches/panel/compact-gap-5.png)

**看潜力时先看最常见的等级。** 已经出苗的小麦中，4 级占 59.33%，单项上限 30 点。3 级占 39.55%，上限 20 点。其余等级合计约 1.12%，其中最高的 8 级占全部小麦的 0.00005%，写成二百万分之一。[种子袋](../../sketches/panel/gap-14.png)仍显示完整的 0～8 级范围和本轮不能突破的原因。

![沙漏提示，潜力 4 级的生长基准为 15 点，3 级为 11 点，下方写的是计入全部等级后的升平降概率](../../sketches/panel/compact-gap-22.png)

**看三维时先读箭头。** 4 级小麦的生长从 15 点起算，3 级从 11 点起算。最后一行合并全部九档的微调机会，升、平、降都相对该株自己的基准。分别指向[沙漏看生长](../../sketches/panel/compact-gap-22.png)、[篮子看产量](../../sketches/panel/compact-gap-23.png)、[盾牌看抗性](../../sketches/panel/compact-gap-24.png)。本例生长和产量的基准相同，上调机会分别为 32.3% 和 32.4%。

| 小麦双亲 | 实拍 | 为什么这样排 |
| --- | --- | --- |
| 0 级 × 10 级 | [潜力](../../sketches/panel/compact-single-5.png) · [生长](../../sketches/panel/compact-single-22.png) | 4 级独占 98.83%，只列这一档的基准，保留其余合计与最高 9 级的机会 |
| 0 级 × 9 级 | [潜力](../../sketches/panel/compact-gap-5.png) · [生长](../../sketches/panel/compact-gap-22.png) | 两档覆盖 98.88%，概率较高的 4 级排在 3 级前面，两张提示保持同序 |
| 7 级 × 9 级 | [潜力](../../sketches/panel/compact-near-5.png) · [生长](../../sketches/panel/compact-near-22.png) | 8、9 级只覆盖 83.83%，剩余 7 级占 16.17%，保留三档 |
| 0 级 × 21 级 | [潜力](../../sketches/panel/compact-far-5.png) · [生长](../../sketches/panel/compact-far-22.png) | 21 个可能等级仍以四行显示，最高 20 级的机会不会被舍入为零 |

原图为 960×720，界面缩放 3。另看 1280×720 下的[缩放 3 潜力](../../sketches/panel/compact-wide-5.png)、[缩放 2 生长](../../sketches/panel/compact-small-22.png)，以及无包时的[潜力](../../sketches/panel/compact-plain-5.png)和[生长](../../sketches/panel/compact-plain-22.png)。这四组样例复用[相同的词条](../../i18n/zh_cn/breeding-panel.json)与[实际遗传规则](../selection/crop-levels.md#潜力遗传函数)，只改变展示的取舍。

## 生长和预警

| 田况 | 打开时 | 指向图标 | 无资源包 |
| --- | --- | --- | --- |
| 手种，已有两项特性 | [生长 60%](../../sketches/panel/growing.png) | [本株](../../sketches/panel/growing-10.png) · [生长时间](../../sketches/panel/growing-13.png) · [回弹](../../sketches/panel/growing-22.png) · [保种](../../sketches/panel/growing-23.png) · [摧毁](../../sketches/panel/growing-17.png) | [手种](../../sketches/panel/plain-growing.png) |
| 手种苗待摧毁 | [同窗确认](../../sketches/panel/cut.png) | [只保留田](../../sketches/panel/cut-8.png) | [摧毁手种苗](../../sketches/panel/plain-cut.png) |
| 架上新生双尾麦 | [生长 10%](../../sketches/panel/sprout.png) | [潜力 0，无特性](../../sketches/panel/sprout-10.png) · [出生双亲](../../sketches/panel/sprout-24.png) | [新苗](../../sketches/panel/plain-sprout.png) |
| 高点数，尚未过半 | [生长 40%](../../sketches/panel/risk.png) | [本株](../../sketches/panel/risk-10.png) · [变草风险](../../sketches/panel/risk-4.png) · [正常成熟的结籽范围](../../sketches/panel/risk-6.png) | [有风险](../../sketches/panel/plain-risk.png) |
| 架苗待摧毁 | [同窗确认](../../sketches/panel/destroy.png) | [保留田和架](../../sketches/panel/destroy-8.png) · [原位取消](../../sketches/panel/destroy-17.png) | [摧毁架苗](../../sketches/panel/plain-destroy.png) |
| 同一株健康过半 | [生长 60%](../../sketches/panel/safe.png) | [风险提示消失](../../sketches/panel/safe-10.png) | [健康过半](../../sketches/panel/plain-safe.png) |
| 手种苗受南侧蔓草影响 | [邻草减速](../../sketches/panel/slow.png) | [剩余速度 50%，约 131 秒](../../sketches/panel/slow-4.png) | [受减速](../../sketches/panel/plain-slow.png) |
| 高点数架苗同时受减速 | [两种异常](../../sketches/panel/dual.png) | [本株摘要](../../sketches/panel/dual-10.png) · [合并警示](../../sketches/panel/dual-4.png) | [双重警示](../../sketches/panel/plain-dual.png) |
| 苗还在，架已拆 | [杂交苗留田](../../sketches/panel/detached.png) | [仍可查出生亲本](../../sketches/panel/detached-24.png) | [架已拆](../../sketches/panel/plain-detached.png) |

![同一袋双尾麦种下后，中心格在预计收成下面分两行显示金色保种和青色回弹 2](../../sketches/panel/growing-10.png)

**收成看上排，概率看下一排。** [猫尾穗](../../sketches/panel/growing-5.png)和[种子袋](../../sketches/panel/growing-6.png)分别显示预计支数、粒数。[篮子](../../sketches/panel/growing-14.png)解释多收一支的概率，[盾牌](../../sketches/panel/growing-15.png)解释每次结籽的概率。保种只改变最终下限。

![变草风险和减速共用一个黄色三角，说明中写出蔓草方位、剩余速度和预计时间](../../sketches/panel/dual-4.png)

三项各 120 的架苗生长到 40% 时，本轮变草风险为 17.56%。南侧若有蔓草，预计剩余时间从约 74 秒延长到约 147 秒。两种异常只用一格，变草结果不会提前揭晓。时间按打开时的情况估算。

## 成熟和收获

| 田况 | 打开时 | 指向图标 | 无资源包 |
| --- | --- | --- | --- |
| 手种苗成熟 | [镰刀替换剪刀](../../sketches/panel/harvest.png) | [收获留田](../../sketches/panel/harvest-17.png) | [手种成熟](../../sketches/panel/plain-harvest.png) |
| 架苗成熟 | [镰刀与拆架分开](../../sketches/panel/ripe.png) | [本株](../../sketches/panel/ripe-10.png) · [收获留田留架](../../sketches/panel/ripe-17.png) · [亲本增减](../../sketches/panel/ripe-24.png) · [只拆架](../../sketches/panel/ripe-26.png) | [架上成熟](../../sketches/panel/plain-ripe.png) |
| 同品系密植 | [七株围着本株](../../sketches/panel/dense.png) | [正中本株](../../sketches/panel/dense-10.png) · [北侧未熟](../../sketches/panel/dense-1.png) | [密植田](../../sketches/panel/plain-dense.png) |

![八株卷尾双尾麦，正中本株有青色四角，北面和西面还没成熟，西南空着](../../sketches/panel/dense.png)

北、西两株还是青苗，西南没有植株，其余五株邻株已经成熟。图中的双亲分支记录出生时的配对，和现在围在本株旁边的七株分开显示。

## 变草和返种

| 田况 | 打开时 | 指向图标 | 无资源包 |
| --- | --- | --- | --- |
| 无架，一级普通杂草 | [只有拔除](../../sketches/panel/wild.png) | [拔除留田](../../sketches/panel/wild-17.png) | [无架杂草](../../sketches/panel/plain-wild.png) |
| 有架，一级普通杂草 | [架上变草](../../sketches/panel/weed.png) | [原株与减速](../../sketches/panel/weed-10.png) · [返种保留一半](../../sketches/panel/weed-14.png) · [拆架留草](../../sketches/panel/weed-26.png) | [架上杂草](../../sketches/panel/plain-weed.png) |
| 有架，二级蔓草 | [蔓草](../../sketches/panel/vine.png) | [返种保留三分之一](../../sketches/panel/vine-14.png) · [每项特性丢失率](../../sketches/panel/vine-15.png) | [蔓草](../../sketches/panel/plain-vine.png) |
| 有架，三级棘草 | [棘草](../../sketches/panel/bramble.png) | [邻株剩余速度](../../sketches/panel/bramble-10.png) · [返种保留四分之一](../../sketches/panel/bramble-14.png) · [救株用量预告](../../sketches/panel/bramble-22.png) | [棘草](../../sketches/panel/plain-bramble.png) |

![三级棘草的退化种预览，按新潜力上限截断后显示 4 级和三项各 30 点](../../sketches/panel/bramble-14.png)

棘草示例的原株潜力 17 级，三项各 160。按[一般返种规则](../selection/crop-growth.md#一般处理)保留四分之一，潜力向下取整为 4 级。三项各 40 点超过新上限，最终各为 30 点。救株用量仅作预告，当前可用处理是徒手拔除。

## 缩放和无资源包

主图为 960×720，界面缩放 3。两套图标各拍了 22 种打开画面及 228 次有说明的悬停，表内保留代表性原图。另以 1280×720、缩放 2 和 3 复核长提示与按钮。

| 重点 | 原图与观察 |
| --- | --- |
| 三位数与长提示 | [三维各 120](../../sketches/panel/wide-risk.png)的标题实测宽 142 个界面像素。示例中最长单行宽 140。可比较缩放 2 时的[原长表](../../sketches/panel/small-gap-22.png)和[精简显示](../../sketches/panel/compact-small-22.png) |
| 还田与摧毁 | [右上角的确认印章](../../sketches/panel/wide-destroy-8.png)悬停时，说明向左展开。三种确认都在原箱子替换操作格，标题、九宫格和信息格保持不动 |
| 无包时认本株 | [无包手种苗](../../sketches/panel/plain-growing-10.png)与[无包密植田](../../sketches/panel/plain-dense-10.png)都在中心格名称前加「本田」。不显示自定义青角 |
| 无包时读结果 | [接粉](../../sketches/panel/plain-pollen-10.png) · [跨级潜力原长表](../../sketches/panel/plain-gap-5.png) · [两种异常](../../sketches/panel/plain-dual-4.png) · [退化种](../../sketches/panel/plain-weed-14.png)沿用相同文案和位置 |
| 无包时认工具 | [还田](../../sketches/panel/plain-empty-26.png)、[确认摧毁](../../sketches/panel/plain-destroy-8.png)与[收获](../../sketches/panel/plain-ripe-17.png)按动作名辨认。菜单锄头和铁剑隐藏原版装备属性 |

实拍读取[面板文案](../../i18n/zh_cn/breeding-panel.json)、[共用文案](../../i18n/zh_cn/breeding.json)、[颜色](../../styles/breeding.json)、[田况样例](../../sketches/panel/samples.json)和[种子样例](../../sketches/items/samples.json)。样例值用于复现画面。正式接入时由当前田块提供数据，参见[文案维护](breeding-ui.md#文案维护)。

**尚待正式接入后核对** 的部分包括从田里右键打开、随真实进度取数、点击确认与取消、收获交付和多人同时操作。样例取景不触发收获、拔草、还田或存档变更。
