# 菜单模板编辑器

本模块通过 [平台菜单](../../core/menu/README.md) 编辑图标副本，保存外观文件。扩展自己的点击行为由模板绑定代码提供。

| 入口 | 职责 |
|---|---|
| [FoliaMenuEditorService](FoliaMenuEditorService.java) | 在玩家的实体执行域管理窗口，处理权限、点击、拖动和退出。 |
| [FoliaMenuDraft](FoliaMenuDraft.java) | 维护当前模板、选中槽位、预期文件版本和保存进度，保存结束前阻止并发修改。 |
| [FoliaMenuTemplateCommand](command/FoliaMenuTemplateCommand.java) | 处理创建、查看、反复编辑、保存和显式重载。 |
| [FoliaMenuTemplateCompletionProvider](command/completion/FoliaMenuTemplateCompletionProvider.java) | 从已发布的模板 ID 列表补全，无需访问文件系统。 |

文件格式、冲突处理和绑定示例见 [菜单与前端模板](../../../../../../../../../docs/menu.md)。
