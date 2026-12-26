# 玩家文案试稿

2026/12/26 · 这是首轮选稿记录，表中的 `\n` 表示原有换行。2026/12/27 已按用户指导另行修订正式文案，现行文本和升级要求以[文案入口](player-copy-audit.md)为准。表内试稿不保证与现行版本逐字相同。

## 田边教程

[育种手册与图鉴](../../src/main/resources/i18n/zh_cn/breeding-guide.json)

| 键名 | 原文 | 试稿 |
| --- | --- | --- |
| `guide.standard.starter` | 在空育种田种下{starter}。\n收成再种只得起始品系。 | 在空育种田种下{starter}。\n拿收成再种，种出来的还是起始品系。 |
| `guide.teaneko.timing.body` | 两株都成熟才计时。\n同高周围八格都算。\n在杂交架查看配对机会。 | 两株都熟了才开始计时。\n架子四周同高的八格都算。\n想看配对机会，点杂交架。 |

## 物品说明与故事

[工坊物品](../../src/main/resources/i18n/zh_cn/workshop-items.json) · [暮铃手杖](../../src/main/resources/i18n/zh_cn/wand.json)

| 键名 | 原文 | 试稿 |
| --- | --- | --- |
| `item.teaneko.planter.use` | 右键放入育种种子，确认开始后连续收获。 | 右键放入一粒袋装育种种子，确认后就能连收好几茬。 |
| `item.teaneko.planter_gleaner.story` | 藏在叶背的那一支，也够得着了。 | 以为收完了？翻开那片大叶子瞧瞧。 |
| `item.teaneko.dusk_bell_wand.story` | 铃声唤醒暮铃血脉中的空间之力，远近皆在杖尖。 | 暮铃的血脉里藏着折叠空间的本事。铃一响，墙的两头都挨着杖尖。 |

## 操作提示

[栽培盆](../../src/main/resources/i18n/zh_cn/workshop-planter.json) · [暮铃手杖](../../src/main/resources/i18n/zh_cn/wand.json)

| 键名 | 原文 | 试稿 |
| --- | --- | --- |
| `planter.teaneko.supply.next` | 本轮已开始，补肥从下一轮生效。 | 这茬已经种下了，现在添的肥留给下一茬。 |
| `wand.teaneko.partial` | 这批只放下了 {placed} 件。 | 放好了 {placed} 件，剩下的没放成。 |

## 首轮反馈与改进顺序

以下保留初稿时的判断与建议，供核对原意。

1. **先说清栽培盆收什么。** [猫尾栽培盆](../../src/main/resources/i18n/zh_cn/workshop-items.json)的 `item.teaneko.planter.use` 写着“右键放入育种种子”，容易让人拿着原版种子直接试。[盆内提示](../../src/main/resources/i18n/zh_cn/workshop-planter.json)要求袋装种子。建议改为“右键放入一粒袋装育种种子，确认后连续收获。”
2. **让新手分清收成和种子。** [植物图鉴](../../src/main/resources/i18n/zh_cn/breeding-guide.json)的 `guide.standard.starter` 写着“收成再种只得起始品系”，没说怎么保住选好的品系。按同一文件的 `guide.teaneko.harvest.body`，建议保留两行，写成“在空育种田种下{starter}。\n要保留品系，请种袋装种子。”
3. **把图鉴里的简称换成动作。** 同一文件的 `guide.breeding.spider_orchid.inherit` 写着“成熟可供粉，田收可留种。”其中“田收”不易懂。建议改为“成熟后能供粉，在田里收获可留种。”
