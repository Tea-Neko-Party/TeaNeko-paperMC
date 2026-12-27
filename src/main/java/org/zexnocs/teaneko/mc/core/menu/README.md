# 菜单模块

| 目录 | 职责 |
|---|---|
| 当前目录 | [监听生命周期](FoliaMenuListener.java)、[库存布局契约](IFoliaInventoryMenu.java)、箱子、普通容器、按钮、响应式会话和构建器 |
| [数字按钮](FoliaMenuButton.java) | 在图标上显示 0 至 999，按连接回退到原版材料，见[接入示例](../../../../../../../../../docs/menu.md#数字图标) |
| [分页布局](FoliaPagedMenu.java) | 按页创建条目，提供翻页按钮、页码和返回上级的入口 |
| [投料菜单](FoliaDepositMenu.java) | 从玩家背包选料，在同一窗口的指定格确认，实际扣料交给业务事务 |
| [巨型箱子菜单](FoliaLargeChestMenu.java) | 普通客户端按页浏览，配套 Render 可滚动，按菜单决定是否允许搜索 |
| [主菜单与教程](../../feature/mainmenu/FoliaMainMenuService.java) | 业务模块声明入口，库存服务按当前玩家权限生成界面并保护子页面 |
| [api](api/) | 模板绑定注解与代码定制契约 |
| [anvil](anvil/) | 原生铁砧输入及一次确认结果 |
| [book](book/) | 书本文字及有期限的确认结果 |
| [template](template/) | JSON 快照、异步文件操作、热重载及代码绑定 |
| [模板编辑器](../../feature/menueditor/README.md) | 独立扩展负责管理员窗口、草稿、管理指令与补全 |

界面、图标和玩家只在 Entity 执行域内访问；文件操作在 Async，目录监听与书本期限使用受管理线程。菜单结果使用可组合的完成阶段，异步刷新必须绑定当前会话身份。

详细接口、命令、示例及运行边界统一维护在 [菜单与前端模板](../../../../../../../../../docs/menu.md)。
