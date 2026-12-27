# 玩家文案入口与 i18n 核查

2026/12/27 · MC-1.9.0 本地工作区。插件、资源包和客户端 Mod 目前提供简体中文。下表列出每种文字实际使用的源文件。修改时遵守[文案交付规范](../schema/README.md#玩家可见文案)，需要讨论文风时查阅[七条原文与试稿](player-copy.md)。

## 文案师从哪里改

| 玩家看到的内容 | 正式来源 | 查找提示 |
| --- | --- | --- |
| 育种手册、图鉴、田间操作 | [图鉴与手册](../../src/main/resources/i18n/zh_cn/breeding-guide.json)、[面板](../../src/main/resources/i18n/zh_cn/breeding-panel.json)、[物品和收成](../../src/main/resources/i18n/zh_cn/breeding.json) | 教程找 `guide.`，物品找 `item.`。共用模板改一次会影响多种作物 |
| 工坊、栽培盆和物流 | [物品与芯片](../../src/main/resources/i18n/zh_cn/workshop-items.json)、[栽培盆](../../src/main/resources/i18n/zh_cn/workshop-planter.json)、[物流](../../src/main/resources/i18n/zh_cn/workshop-logistics.json)、[通用错误](../../src/main/resources/i18n/zh_cn/workshop.json) | 同一件物品的名称、故事、用法分开维护。机器状态须与本轮、下一轮的结算时点一致 |
| 新机身、碾磨与提取 | [机器名称、故事与暂未开放提示](../../src/main/resources/i18n/zh_cn/workshop-machines.json)、[投料、加工和取货](../../src/main/resources/i18n/zh_cn/workshop-processing.json) | 投料时 `{count}` 是原格数量，`{space}` 是空余容量，`{amount}` 是本次能存入的数量。`recipe` 的 `{amount}` 是每份产量，`preview` 的 `{amount}` 是整批产量。进度的 `{seconds}` 是单份时长，预计用时和剩余时间按批计算 |
| 回收机与芽珀 | [物品、投料、预览与清空](../../src/main/resources/i18n/zh_cn/workshop-recycler.json) | 区分原格数量、实际消耗、积累点数和芽珀枚数。原格是唯一的扣料位置，交付在确认后进行。放弃进度单独确认 |
| 工具、配方和物品浏览 | [暮铃手杖](../../src/main/resources/i18n/zh_cn/wand.json)、[浏览和配方教程](../../src/main/resources/i18n/zh_cn/item-browser.json) | 保留 `{limit}`、`{placed}` 等参数，数量由玩法提供 |
| 菜单、教程目录和翻页 | [菜单框架](../../src/main/resources/i18n/zh_cn/menu.json)、[主菜单导航](../../src/main/resources/i18n/zh_cn/menu-navigation.json) | 两表都有 `menu.teaneko.denied` 和 `menu.teaneko.revoked`。先确认提示来自哪个界面 |
| 家与传送的菜单和教程 | [家](../../src/main/resources/i18n/zh_cn/menu-home.json)、[随机传送](../../src/main/resources/i18n/zh_cn/menu-rtp.json)、[玩家传送](../../src/main/resources/i18n/zh_cn/menu-tpa.json) | 菜单入口、按钮和教程在这三张表中维护 |
| 家与传送的操作结果 | [家](../../src/main/resources/i18n/zh_cn/home.json)、[随机传送](../../src/main/resources/i18n/zh_cn/rtp.json)、[玩家传送](../../src/main/resources/i18n/zh_cn/tpa.json) | `tpa.request` 表示自己去对方身边，`tpa.here` 表示邀请对方来。接受、拒绝和悬停文字可修改，执行动作和请求编号由程序绑定 |
| 指令帮助、权限和状态 | [指令与插件简介](../../src/main/resources/i18n/zh_cn/commands.json) | `command.<指令名>` 下有简介、用法和权限说明。保留指令拼写、子命令、参数含义及 `{usage}` 等占位符 |
| 通用方块和编辑操作 | [方块](../../src/main/resources/i18n/zh_cn/block.json)、[模板编辑器](../../src/main/resources/i18n/zh_cn/menu-editor.json) | 放置、识别、交互和破坏失败在方块表。编辑器入口、教程、冲突和操作提示在编辑器表 |
| 管理员界面、性能与客户端提醒 | [育种重载](../../src/main/resources/i18n/zh_cn/hybrid.json)、[状态与性能栏](../../src/main/resources/i18n/zh_cn/performance.json)、[模型与测试物品](../../src/main/resources/i18n/zh_cn/item-browser.json)、[Mod 提醒和资源包简介](../../src/main/resources/i18n/zh_cn/render.json) | 重载失败时 `{reason}` 由分类提示生成，能定位时只显示相关字段、行列或首个变化标识 |
| Mod 阅读界面、菜单和本地反馈 | [翻页、字号、图注](../../client-mod/src/main/resources/assets/teaneko/i18n/zh_cn/reader.properties)、[巨型箱子的搜索、滚动和分页](../../client-mod/src/main/resources/assets/teaneko/i18n/zh_cn/large-menu.properties)、[渲染命令、状态和 Mod 简介](../../client-mod/src/main/resources/assets/teaneko/i18n/zh_cn/render.properties) | 教程正文和物品名由服务端提供。菜单范围保留 `{first}`、`{last}`、`{total}` 三个参数 |
| 物种名和收成名 | [共享育种配置](../../src/main/resources/breeding/hybrid.json) 的 `labels.zh_cn` | 29 个物种名、7 个收成名。由[生成器](../../src/cropGenerator/java/GenerateCropItems.java)写入插件语言表。改名需与开发同步重建、重启并更新计算器，不能靠规则热加载换名 |

[策划语言稿](../schema/i18n/zh_cn/)供核对设定。正式修改从上表的源文件开始，避免误改策划样例、生成目录或成品包。独立杂交计算器在 `affiliated/hybridization_calculator/src/zh-cn.ts` 维护界面文字，`tools/page.mjs` 据此生成网页标题、品牌和禁用脚本时的提示。计算器单独管理版本。

## 如何让修改生效

- **服务器上的操作提示和界面**。在插件数据目录 `plugins/TeaNekoMC/i18n/zh_cn/` 新建同名 UTF-8 JSON 文件，只写要覆盖的条目。重启插件所在的服务器后生效。没有覆盖的条目继续用包内原文。一个表里的文案只能在该表覆盖，保留原有具名参数集合，换行用 `\n`。未知键、重复键或参数不符会使该表校验失败。
- **插件和资源包的介绍**。[插件描述生成器](../../src/main/java/org/zexnocs/teaneko/mc/build/TeaNekoPluginDescriptorGenerator.java)使用包内 `commands.json` 的 `plugin.description`、指令用法和权限说明生成 `plugin.yml`。[资源包生成器](../../src/main/java/org/zexnocs/teaneko/mc/build/TeaNekoResourcePackGenerator.java)使用 `render.json` 的 `render.teaneko.pack.description` 生成 `pack.mcmeta`。改这类打包内容须重建相应成品。
- **客户端本地文字**。修改 Mod 语言表后重建对应游戏版本的 Mod。`render.mod.description` 在构建时写入 [Fabric 元数据](../../client-mod/src/main/resources/fabric.mod.json)。服务端发来的教程正文仍按服务端文案显示。
- **物种与收成**。作物名称从育种配置生成，使用同版配置和素材同步插件与计算器。育种规则的热加载不会刷新语言表。

例如，单独调整 `/teaneko` 的反馈时，在外置 `commands.json` 写入以下内容。版本由服务器提供。

```json
{
  "command.teaneko.ready": "TeaNeko MC 已就绪，当前版本为 {version}。"
}
```

## 升级时检查旧零件说明

拨轮和簧片的用途统一显示为“材料”。具体用法由配方页提供。若服务器从未在 `plugins/TeaNekoMC/i18n/zh_cn/workshop-logistics.json` 覆盖下表的两项，无需处理。

| 可选覆盖 | MC-1.9.0 不再使用的参数 |
| --- | --- |
| `item.teaneko.paddle_wheel.use` | `{hopper}`、`{barrel}`、`{collector}` |
| `item.teaneko.reed.use` | `{hub}`、`{planter}` |

若保留旧覆盖，先备份该文件。只移除这两个键即可继承内置说明，也可把覆盖值改为无参数的文本。保留其余自定义条目并检查 JSON 逗号。含旧参数的覆盖会在工坊载入时被拒绝。配方的用料、产量和物品标识均不依赖这两条文字。

可选覆盖 `workshop.json` 的 `workshop.teaneko.error.remove` 仍无参数。若服务器自定义过这条提示，请一并说明回收机余额须在面板处理。空仓仍有余点时不能直接拆机。

## 核对方法与边界

- [还田阶段](../review/MC-1.9.0/restore-i18n.md)有 [23 份源表](../../src/main/resources/i18n/zh_cn/)，合计 1,417 项。构建时补齐小麦、蒲公英的两个名称空位，写入另外 34 项，成品共 1,451 条。跨表有两对同名键，按表区分。客户端两份表共 40 项。
- 还田阶段和[手杖阶段](../review/MC-1.9.0/README.md)相比，原有 1,256 条文案的键和参数集合全部保留。只更新了手册田间观察页的用词。新增指令说明及权限说明不改变授权，TPA 的点击目标与请求编号也不由文案决定。[核对结果](../review/MC-1.9.0/restore-i18n.md)。
- 本轮工坊增加 34 条机身文案、31 条加工文案和 44 条回收机文案。35 种候选共 26 份源表、1,545 项，生成后 1,591 项。巨型箱子的 14 个 Mod 文字键另计。育种手册的 `guide.teaneko.improve.legacy.body` 供仍使用第一版配置的服务器显示原有育种规则。可外置覆盖对应键，替换规则前先核对外置教程里是否保留旧说明。
- 确认自己改的是玩家看到的那一处。用法、按钮和操作结果可能分别出自不同的表。运行时由 [FoliaMessages](../../src/main/java/org/zexnocs/teaneko/mc/core/i18n/FoliaMessages.java) 读取语言文件和参数，已载入的内容在内存中使用。
- 本项目只管理自身发出的固定文案。原版和服务端平台的命令提示、玩家输入、内部标识、开发日志及未回传的异常保留各自来源。包内文字数量不能代表游戏中实际走过的分支。
