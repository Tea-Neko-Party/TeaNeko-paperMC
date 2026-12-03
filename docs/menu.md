# 菜单与前端模板

菜单底层提供箱子和普通容器布局、铁砧输入、书本确认。箱子模板只保存界面外观：标题、行数、槽位和图标，不保存业务动作。默认六行九列，也可创建一至六行的模板。其他平台能力见 [扩展基础 API](extension-foundations.md)。

## 管理权限与指令

使用游戏内玩家执行 `/menutemplate`。权限为 `teaneko.menu.admin`，默认授予 OP；编辑器在实际打开、点击修改和保存时重新检查权限，撤销权限后不能继续变更草稿或保存。

| 指令 | 行为 |
|---|---|
| `/menutemplate create <ID> [行数]` | 新建空草稿并打开编辑器，默认六行，不覆盖已有模板。 |
| `/menutemplate edit <ID>` | 从已保存模板开始编辑，替换此前草稿。 |
| `/menutemplate edit` | 重新打开当前未保存的草稿。 |
| `/menutemplate view <ID>` | 只读预览已保存模板。 |
| `/menutemplate save` | 保存当前草稿，并检查磁盘模板是否仍为开始编辑时的版本。 |
| `/menutemplate name [名称...]` | 覆盖选中图标的名称；省略文字恢复捕获时的原名称。 |
| `/menutemplate lore [第一行 \| 第二行...]` | 覆盖选中图标的描述，用 `|` 分行；省略文字清空描述。 |
| `/menutemplate title <标题...>` | 修改草稿标题。 |
| `/menutemplate clear` | 清除选中槽位的图标。 |
| `/menutemplate reload` | 显式重新读取模板文件，首次加载失败后也可用于恢复。 |
| `/menutemplate list` | 列出已保存模板。 |

ID 使用一至六十四位小写字母、数字、下划线或短横线，以字母或数字开头，不使用系统保留文件名。标题、名称和描述支持 MiniMessage 展示样式，例如 `<gold>菜单标题`；命令、链接、悬浮和插入等交互标签不会作为模板交互执行。

## 编辑图标

1. 空手左键点击顶部箱子格，选中目标槽位。初始选中第一个格。
2. 左键点击下方背包物品，将其完整图标副本复制到选中槽位；也可把物品放在光标上，再左键点击顶部格复制。
3. 右键点击顶部格清除图标。Shift、数字键、丢弃键、双击、交换副手和拖拽均不会移动物品。
4. 关闭界面后，用 `name`、`lore`、`title` 等指令调整文字，使用 `/menutemplate edit` 重新查看草稿，最后执行 `save`。

所有库存移动都会被取消，原背包物品和光标物品保持原样；模板中的副本只能展示，不能取回背包。复制保留物品数量及完整组件，不要求额外客户端或资源包。

关闭编辑窗口或打开预览会保留当前纯数据草稿。退出服务器、插件停用或执行新的 `create` / `edit <ID>` 会丢弃未保存草稿。保存中的草稿暂不接受修改或替换，等待文件任务完成后可继续编辑。

## 模板文件与冲突

文件位于插件数据目录的 `menus/<ID>.json`。模板格式如下，`data` 必须使用编辑器生成的非空 Base64 物品数据，下面的占位文字不能直接使用：

```json
{
  "version": 1,
  "id": "example",
  "title": "<gold>示例菜单",
  "rows": 6,
  "slots": {
    "0": {
      "data": "由编辑器生成的 Base64 物品数据",
      "name": "<green>图标名称",
      "lore": ["第一行描述", "第二行描述"]
    }
  }
}
```

槽位从 `0` 开始，六行模板的范围为 `0` 至 `53`。`name: null` 保留捕获时名称；`lore: null` 保留原描述，`lore: []` 清空描述。文字覆盖单独保存，原始物品数据仍然保留。

保存会比较编辑开始时的原模板和当前磁盘内容。其他管理员或外部编辑器已经修改模板时，本次保存明确失败并保留草稿，不覆盖外部改动；执行 `edit <ID>` 可重新读取当前版本，但会放弃旧草稿。新建草稿的同名文件若已经存在，也会拒绝覆盖。

模板目录变化由文件服务监听并发布新的完整快照，也可以手动执行 `reload`。重载失败保留此前可用快照；未保存草稿继续保留自己的原版本，后续保存仍检查冲突。文件变更通知与业务菜单如何刷新由平台菜单绑定负责。

## 箱子与其他容器菜单

`FoliaMenu` 是箱子布局，省略行数时使用六行；`FoliaContainerMenu` 提供 `HOPPER`、`DISPENSER` 和 `DROPPER` 布局。它们实现 `IFoliaInventoryMenu`，共用 `FoliaMenuService` 的会话、按钮、物品移动保护和关闭逻辑。新布局可实现该接口，在 `createInventory(holder)` 中创建独立库存，并保留传入的 Holder 和声明大小。

```java
var menu = new FoliaMenu(Component.text("操作"), Map.of(
        0, new FoliaMenuButton(icon, click -> actionService.execute(click.player()))));
return menus.open(playerRef, menu);
```

图标从当前 Entity 域拥有的物品捕获为独立序列化快照。按钮回调在后续 Entity 任务中执行，不能从库存事件中直接换窗口；其 `CompletionStage<Void>` 应覆盖全部业务副作用。同一会话的前一个动作未结束时不接收第二次动作。按钮闭包只持有服务和不可变业务信息，不缓存 `Player`、库存或世界活对象。

`openSession(playerRef, menu)` 返回 `FoliaMenuSession`。`session.update(buttons)` 在原窗口更新完整按钮映射，省略的槽位清空；`session.replace(menu)` 在标题或布局改变时返回新会话。异步状态变化应使用该句柄，或使用点击快照中的 `sessionId` 调用 `menus.update(player, sessionId, buttons)`；旧请求无法改动后来打开的窗口。已排队但尚未执行的旧布局点击会取消。

`session.closed()` 可用于解除业务订阅。`session.close()` 只关闭自身，`menus.close(playerRef)` 关闭本服务拥有的该玩家窗口。运行期间停用组件须先组合 `closeAll()` 等待 Entity 清理，再调用同步 `close()`；完整停服期间只能尽力安排窗口关闭。关闭失败时窗口继续保有物品移动保护，允许恢复条件后显式再关闭。

## 注解模板与代码定制

扩展位于 Spring 根扫描包内，实现 `IFoliaTemplatedMenu` 并标注 `@FoliaMenuTemplateBinding(template = "ID")`。注解包含 Spring 组件声明，不需要再次添加 `@Component`。同一个模板可供多个菜单类复用。

```java
@FoliaMenuTemplateBinding(template = "settings")
public final class SettingsMenu implements IFoliaTemplatedMenu {
    private final FoliaExecutionService execution;

    public SettingsMenu(FoliaExecutionService execution) {
        this.execution = execution;
    }

    @Override
    public void customize(FoliaOnlinePlayerRef player, FoliaMenuBuilder menu) {
        menu.title(Component.text("玩家设置"));
        menu.icon(0, icon -> {
            icon.editMeta(meta -> meta.displayName(Component.text("点击确认")));
            return icon;
        });
        menu.action(0, click -> execution.runForPlayer(click.player(),
                borrowed -> borrowed.sendMessage("已确认。")));
    }
}
```

示例要求 `settings.json` 的第零槽存在图标。缺失图标时 `action` 和 `icon` 明确失败，便于发现模板与代码不一致；`button(slot, button)` 可新增或完整覆盖按钮，`remove(slot)` 可移除，`rows(int)` 可改变行数。调用 `templatedMenus.open(playerRef, SettingsMenu.class)` 打开模板菜单；运行期只读取初始化时编译的类型映射，不再次扫描 Bean 或注解。

文件热更新后，同布局窗口更新按钮；标题或行数变化会更换窗口并产生新会话。代码定制重新应用，因此代码覆盖的文字优先于模板外观。删除文件会关闭该模板的活动窗口。渲染失败时记录原因，图标渲染失败不会改写现有显示。`customize` 会重复调用，只用于构建外观和绑定行为，不在其中发物品、扣款或执行其他业务副作用。

首次文件加载尚未完成时，业务菜单打开会明确失败，可在模板就绪后重试。若服务端或其他插件取消新布局的窗口打开，旧窗口仍保有物品移动保护，但其按钮已停用，应关闭后重新打开。

业务内存状态发生变化时，可调用 `templatedMenus.refresh(session)` 重新渲染原会话；标题或行数被热更新替换后，原会话句柄会结束。按钮里也可用 `menus.update(click.player(), click.sessionId(), buttons)` 更新当前布局。模板热更新不会覆盖管理员尚未保存的编辑草稿。

## 铁砧输入

`FoliaAnvilMenuService` 使用 Folia 提供的原生 `MenuType.ANVIL`，无需 NMS、反射或包协议库。图标只用于显示，全部物品移动取消；经验和材料费用为零。

```java
var input = new FoliaAnvilMenu(Component.text("输入名称"), inputIcon, "默认名称", confirmIcon);
return anvils.open(playerRef, input).thenCompose(submitted ->
        nameService.rename(submitted.player(), submitted.text()));
```

返回阶段在右侧结果槽确认后完成，包含玩家身份、会话标识和文本。关闭、离线、替换、取消和打开失败以异常结束。初始文本遵循原生铁砧五十字符限制；业务须自行校验确认文本。玩家不能取得输入或确认图标，窗口关闭前会清理虚拟槽。

`cancel(playerRef)` 精确清理服务拥有的该玩家铁砧窗口；运行期停用前必须组合 `cancelAll()` 完成 Entity 清理，再调用 `close()`。完整服务器关闭阶段是否还能执行 Entity 任务取决于 Folia，不能使用插件热卸载代替正常停服流程。原生铁砧物品归还路径须纳入实机验收。

## 书本确认

```java
var book = new FoliaBookMenu(Component.text("说明"), Component.text("TeaNeko MC"),
        List.of(Component.text("这里填写说明文字。")), Component.text("[确认]"));
return books.open(playerRef, book).thenCompose(submitted ->
        actionService.execute(submitted.player()));
```

正文可提供一至九十九页，服务另加独立的最后确认页，避免正文截断遮住按钮。正文排版仍遵循原生书本限制。定义还可传入 `Duration` 设置有效期，默认两分钟，从请求提交起计时。每次请求只确认一次，回调验证所属玩家并进入其 Entity 域；替换、离线、取消、过期和服务关闭都会结束结果阶段。

原生客户端关闭书本没有对应的可观察事件，关闭书本不代表确认权立即失效。调用方可用 `books.cancel(playerRef)` 主动取消，或等待有限有效期；不能把确认当成客户端仍显示原书本的证据。服务不会为了关闭书本去关闭玩家其他窗口。

## 验证边界

自动化验证覆盖受控实体调度下的复制、权限、保存冲突和窗口关闭。真实 Folia 多区域、客户端库存交互及其他插件的事件配合仍需独立实机验收。

本轮范围及构建证据见 [菜单底层实施记录](plan/old/menu-foundations.md)。
