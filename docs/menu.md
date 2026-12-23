# 菜单与前端模板

菜单底层提供箱子和普通容器布局、铁砧输入、书本确认。箱子模板只保存界面外观：标题、行数、槽位和图标，不保存业务动作。默认六行九列，也可创建一至六行的模板。其他平台能力见 [扩展基础 API](extension-foundations.md)。

[菜单服务](../src/main/java/org/zexnocs/teaneko/mc/core/menu/README.md) 提供会话、交互和模板。独立的 [模板编辑器](../src/main/java/org/zexnocs/teaneko/mc/feature/menueditor/README.md) 维护权限、窗口和草稿。预览与注解菜单都从 `FoliaMenuTemplate.render()` 获得独立布局，代码定制只改动本次渲染结果。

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

`FoliaMenuTemplateService.onReload` 交付本次订阅专属的注销句柄。相同回调实例不能重复订阅。回调在文件异步域执行，可以安排刷新，禁止阻塞等待文件队列。当前通知期间新增的监听器从下批开始接收变更。经托管队列写回同一通知链已经变更过的模板会被拒绝，后续独立编辑仍可保存。

## 箱子与其他容器菜单

`FoliaMenu` 是箱子布局，省略行数时使用六行；`FoliaContainerMenu` 提供 `HOPPER`、`DISPENSER` 和 `DROPPER` 布局。它们实现 [IFoliaInventoryMenu](../src/main/java/org/zexnocs/teaneko/mc/core/menu/IFoliaInventoryMenu.java)，共用 `FoliaMenuService` 的会话、按钮、物品移动保护和关闭逻辑。新布局可实现该接口，在 `createInventory(holder)` 中创建独立库存，并保留传入的 Holder 和声明大小。

```java
var menu = new FoliaMenu(Component.text("操作"), Map.of(
        0, new FoliaMenuButton(icon, click -> actionService.execute(click.player()))));
return menus.open(playerRef, menu);
```

图标从当前 Entity 域拥有的物品捕获为独立序列化快照。按钮回调在后续 Entity 任务中执行，不能从库存事件中直接换窗口。其 `CompletionStage<Void>` 应覆盖全部业务副作用。同一会话的前一个动作未结束时不接收第二次动作。按钮闭包只持有服务和不可变业务信息，不缓存 `Player`、库存或世界活对象。

| 动作来源 | 窗口替换、关闭或离线时 |
|---|---|
| 按钮构造器、`withAction`、模板的 `action` | 只摘除窗口对共享工作的观察。原操作由扩展负责。 |
| `withOwnedAction`、模板的 `ownedAction` | 撤回本次点击独占的工作。动作内部关闭窗口后才返回的句柄也会被撤回。 |

修改图标保留动作的取消约定。外部操作可通过 [ScopedStage.external](../src/main/java/org/zexnocs/teaneko/core/actuator/README.md#取消与期限) 提供真实撤销方法与期限。

箱子、铁砧、书本和模板编辑器共用 [FoliaMenuListener](../src/main/java/org/zexnocs/teaneko/mc/core/menu/FoliaMenuListener.java)。注册完成后才接收新会话。停用先停止接收请求，再在锁外结束会话、撤销监听。注册期间关闭会回滚已经准备的资源。

`openSession(playerRef, menu)` 返回 `FoliaMenuSession`。句柄把操作绑定到打开时的玩家快照和会话标识。使用 `session.update(buttons)` 更新原窗口的完整按钮映射，省略的槽位会清空。标题或布局变化时，`session.replace(menu)` 返回新会话。使用 `session.close()` 关闭对应会话，可通过 `session.closed()` 观察关闭结果。

异步更新也可以使用点击快照中的 `sessionId` 调用 `menus.update(player, sessionId, buttons)`。旧请求无法改动后来打开的窗口。已排队但尚未执行的旧布局点击会取消。 窗口失效还会撤回排队的打开、更新、点击与结果反馈任务。实际关闭库存的调度单独保留。

`session.closed()` 可用于解除业务订阅。`session.close()` 只关闭自身，`menus.close(playerRef)` 关闭本服务拥有的该玩家窗口。运行期间停用组件须先组合 `closeAll()` 等待 Entity 清理，再调用同步 `close()`；完整停服期间只能尽力安排窗口关闭。关闭失败时窗口继续保有物品移动保护，允许恢复条件后显式再关闭。

## 注解模板与代码定制

扩展位于 Spring 根扫描包内，实现 [IFoliaTemplatedMenu](../src/main/java/org/zexnocs/teaneko/mc/core/menu/api/IFoliaTemplatedMenu.java) 并标注 `@FoliaMenuTemplateBinding(template = "ID")`。注解包含 Spring 组件声明，不需要再次添加 `@Component`。同一个模板可供多个菜单类复用。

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

示例要求 `settings.json` 的第零槽存在图标。缺失图标时 `action`、`ownedAction` 和 `icon` 明确失败，便于发现模板与代码不一致；`button(slot, button)` 可新增或完整覆盖按钮，`remove(slot)` 可移除，`rows(int)` 可改变行数。调用 `templatedMenus.open(playerRef, SettingsMenu.class)` 打开模板菜单；运行期只读取初始化时编译的类型映射，不再次扫描 Bean 或注解。

文件热更新后，同布局窗口更新按钮；标题或行数变化会更换窗口并产生新会话。代码定制重新应用，因此代码覆盖的文字优先于模板外观。删除文件会关闭该模板的活动窗口。渲染失败时记录原因，图标渲染失败不会改写现有显示。`customize` 会重复调用，只用于构建外观和绑定行为，不在其中发物品、扣款或执行其他业务副作用。

定制器不能沿同一渲染分支再次打开或刷新同一玩家、同一声明类型的菜单。将后续操作放进按钮回调。重扫声明时打开菜单仍读取旧快照，新快照校验成功后才切换。

首次文件加载尚未完成时，业务菜单打开会明确失败，可在模板就绪后重试。若服务端或其他插件取消新布局的窗口打开，旧窗口仍保有物品移动保护，但其按钮已停用，应关闭后重新打开。 模板服务停止时撤回排队的文件调度和实体渲染。已进入文件写入的操作自行完成资源清理，迟到的窗口交给原会话关闭。

业务内存状态发生变化时，可调用 `templatedMenus.refresh(session)` 重新渲染原会话；标题或行数被热更新替换后，原会话句柄会结束。按钮里也可用 `menus.update(click.player(), click.sessionId(), buttons)` 更新当前布局。模板热更新不会覆盖管理员尚未保存的编辑草稿。 刷新进行中再次收到独立请求时共用本轮完成阶段，并把等待中的更新合并成一次后续渲染。

## 铁砧输入

`FoliaAnvilMenuService` 使用 Folia 提供的原生 `MenuType.ANVIL`，无需 NMS、反射或包协议库。图标只用于显示，全部物品移动取消；经验和材料费用为零。

```java
var input = new FoliaAnvilMenu(Component.text("输入名称"), inputIcon, "默认名称", confirmIcon);
return anvils.open(playerRef, input).thenCompose(submitted ->
        nameService.rename(submitted.player(), submitted.text()));
```

返回阶段在右侧结果槽确认后完成，包含玩家身份、会话标识和文本。关闭、离线、替换、取消和打开失败以异常结束。初始文本遵循原生铁砧五十字符限制。业务须自行校验确认文本。玩家不能取得输入或确认图标，窗口关闭前会清理虚拟槽。 会话结束会撤回排队的打开和确认任务，实体域的虚拟物品清理继续执行。

`cancel(playerRef)` 精确清理服务拥有的该玩家铁砧窗口；运行期停用前必须组合 `cancelAll()` 完成 Entity 清理，再调用 `close()`。完整服务器关闭阶段是否还能执行 Entity 任务取决于 Folia，不能使用插件热卸载代替正常停服流程。原生铁砧物品归还路径须纳入实机验收。

## 书本确认

```java
var book = new FoliaBookMenu(Component.text("说明"), Component.text("TeaNeko MC"),
        List.of(Component.text("这里填写说明文字。")), Component.text("[确认]"));
return books.open(playerRef, book).thenCompose(submitted ->
        actionService.execute(submitted.player()));
```

正文可提供一至九十九页，服务另加独立的最后确认页，避免正文截断遮住按钮。正文排版仍遵循原生书本限制。定义还可传入 `Duration` 设置有效期，默认两分钟，从请求提交起计时。每次请求只确认一次，回调验证所属玩家并进入其 Entity 域。替换、离线、取消、过期和服务关闭都会结束结果阶段。会话结束时也会撤销尚未运行的打开和确认任务。单个调用方取消结果视图不会取消会话。 平台可保留原生按钮直到有效期结束。回调只弱引用菜单服务，先核对会话身份，过期或重启前的按钮不会访问新会话的玩家。

原生客户端关闭书本没有对应的可观察事件，关闭书本不代表确认权立即失效。调用方可用 `books.cancel(playerRef)` 主动取消，或等待有限有效期；不能把确认当成客户端仍显示原书本的证据。服务不会为了关闭书本去关闭玩家其他窗口。

## 验证边界

自动化验证覆盖受控实体调度下的复制、权限、保存冲突和窗口关闭。真实 Folia 多区域、客户端库存交互及其他插件的事件配合仍需独立实机验收。

本轮范围及构建证据见 [菜单底层实施记录](plan/old/menu-foundations.md)。
