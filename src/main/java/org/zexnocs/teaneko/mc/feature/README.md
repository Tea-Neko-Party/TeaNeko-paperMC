# TeaNeko MC 业务扩展模块

`org.zexnocs.teaneko.mc.feature` 按业务模块组织代码。同一业务的服务、指令、补全和辅助逻辑归属同一模块，平台基础通过 `mc.core` 的契约提供支持。

## 模块导航

| 模块 | 主要职责 | 阅读入口 |
|---|---|---|
| `menueditor` | 维护模板草稿、管理员窗口、指令与 ID 补全。 | [模板编辑器](menueditor/README.md) |
| `status` | 查询插件运行状态。 | [状态指令](status/command/TeaNekoStatusCommand.java) |
| `home` | 维护已有 Home 位置、数量上限、指令与名称补全。 | [Home 模块](home/README.md) |

## 组织方式

业务服务位于模块根包；指令入口放入模块的 `command`，业务补全放入 `command/completion`，纯数据辅助逻辑放入模块的 `utils`。内容定义与参数由所属业务模块管理，通过平台扩展契约接入。

当前阶段继续完善底层能力和扩展契约，不新增具体机器、作物或配方。新增模块时按实际职责建立目录，不预先创建尚无实现的玩法目录。

依赖边界见 [项目结构与扩展边界](../../../../../../../../docs/architecture.md)，接入契约见 [扩展基础 API](../../../../../../../../docs/extension-foundations.md)。平台能力索引见 [平台核心模块](../core/README.md)，返回 [MC 总览](../README.md)。
