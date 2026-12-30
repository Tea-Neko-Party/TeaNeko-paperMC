# TeaNeko MC 业务扩展模块

`org.zexnocs.teaneko.mc.feature` 按业务模块组织代码。同一业务的服务、指令、补全和辅助逻辑归属同一模块，平台基础通过 `mc.core` 的契约提供支持。

## 模块导航

| 模块 | 主要职责 | 阅读入口 |
|---|---|---|
| `mainmenu` | 按注解区分玩家与管理员菜单，按权限展示操作与教程。 | [入口声明](mainmenu/api/FoliaMainMenuEntry.java)、[目录服务](mainmenu/FoliaMainMenuService.java)、[扩展示例](../../../../../../../../docs/menu.md#注册主菜单入口) |
| `breeding` | 硝磷基肥、育种田、架上接粉、潜力与特性、杂草、留种和双尾麦。 | [玩法和扩展说明](../../../../../../../../docs/crop-breeding.md)、[作物 ESC](../../../../../../../../docs/crop-esc.md)、[物种声明](breeding/NekoCrops.java)、[遗传规则](breeding/genetics/CropBreeding.java)、[田间交互](breeding/BreedingField.java)、[旧架迁移](breeding/LegacyCropRacks.java) |
| `workshop` | 猫尾栽培盆、收集器、单品仓、工坊中枢与实物交付。 | [开发指南](../../../../../../../../docs/workshop-development.md)、[操作入口](workshop/api/IWorkshop.java)、[生产](workshop/planter/PlanterCycle.java)、[物流](workshop/logistics/DeliveryRound.java) |
| `menueditor` | 维护模板草稿、管理员窗口、指令与 ID 补全。 | [模板编辑器](menueditor/README.md) |
| `itembrowser` | 共用分类和分页，玩家只读查询合成方式与用途，管理员可在模型预览中领取物品。 | [物品浏览器](itembrowser/FoliaItemBrowser.java)、[图鉴指令](itembrowser/command/FoliaRecipeBrowserCommand.java)、[预览指令](itembrowser/command/FoliaItemBrowserCommand.java) |
| `modeltest` | 用猫猫抹茶检查资源包、分类和物品展示。 | [样品定义](modeltest/MatchaKittenItem.java)、[验证步骤](../../../../../../../../resourcepack/README.md#猫猫抹茶) |
| `status` | 查询插件运行状态。 | [状态指令](status/command/TeaNekoStatusCommand.java) |
| `performance` | 展示全局区域的 MSPT 和 TPS，随玩家存档保存显示选择。 | [性能条](performance/FoliaPerformanceBar.java)、[`/tpsbar`](performance/command/FoliaTpsBarCommand.java)、[统计口径与接入](../../../../../../../../docs/extension-foundations.md#全局性能与-bossbar) |
| `home` | 维护已有 Home 位置、数量上限、指令与名称补全。 | [Home 模块](home/README.md) |
| `rtp` | 在玩家周围的方形区域内依次检查落点，管理搜索次数和传送冷却。 | [搜索范围](rtp/RtpArea.java)、[随机传送服务](rtp/RtpService.java)、[指令](rtp/command/RtpCommand.java) |
| `tpa` | 管理在线玩家之间的传送请求，点击聊天按钮接受或拒绝指定请求。 | [传送请求服务](tpa/TpaService.java)、[指令](tpa/command/TpaCommand.java) |

## 组织方式

业务服务位于模块根包；指令入口放入模块的 `command`，业务补全放入 `command/completion`，纯数据辅助逻辑放入模块的 `utils`。内容定义与参数由所属业务模块管理，通过平台扩展契约接入。

新增模块时按实际职责建立目录。作物家族通过 `breeding.api.ICropFamily` 接入，具体物种与性状规则留在扩展内。

依赖边界见 [项目结构与扩展边界](../../../../../../../../docs/architecture.md)，接入契约见 [扩展基础 API](../../../../../../../../docs/extension-foundations.md)。平台能力索引见 [平台核心模块](../core/README.md)，返回 [MC 总览](../README.md)。
