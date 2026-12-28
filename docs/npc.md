# NPC 使用与接入

MC-1.10.0 · [模块地图](architecture.md)

## 放置第一位角色

在游戏里找一块平整、干燥、上方无遮挡的地面。准星指向脚前方块的顶面，执行 `/tnnpc create cha teaneko:chachamao`。保存成功后，用 `/tnnpc info cha` 看茶茶猫是否到场。普通玩家可以走到近处，空手右键打开简介。当前简介只有一页，不取物、不发奖。

管理命令需要 `teaneko.npc.admin`，默认授予 OP。短名可用 1 至 32 个英文字母、数字、下划线或短横线，大小写不区分。同一个角色切换模型后仍沿用原短名。

| 目的 | 游戏内示例 | 结果 |
| --- | --- | --- |
| 查看帮助 | `/tnnpc` | 列出管理操作 |
| 查看角色 | `/tnnpc list 1`、`/tnnpc info cha` | 每页 8 项。详情把当前坐标和重启恢复点分开列出 |
| 换外观 | `/tnnpc look cha player`、`/tnnpc look cha model` | 选原生玩家外观或角色模型。没有匹配资源的观察者仍看到原生人形 |
| 跟随玩家 | `/tnnpc follow cha Alex` | 把 Alex 换成当前可见的在线玩家名 |
| 原地停留 | `/tnnpc stay cha` | 在可安全站立的位置停下，保存成功后此处成为重启恢复点 |
| 删除 | `/tnnpc remove cha` | 核实对象后点击确认。也可按提示输入本次确认码 |

删除确认与操作人的本次登录、角色实例和当前记录绑定。切换外观、重登或删除再同名重建后，先重新查询详情，再发起新的删除。收到保存结果未确认的提示时，保留现场并核对持久记录，避免重复操作。

## 跟随的边界

[短程跟随](../src/main/java/org/zexnocs/teaneko/mc/core/npc/movement/FoliaNpcMovement.java)适用于同一世界、同一高度、已经加载的可通行地面。从静止开始，水平距离超过 4 格才起步，靠近到 2 格以内停下。距离超过 32 格、主人离线或前方地面不安全时停止移动。跟随不会把沿途每一步写入存档。想把它留在新地方，等它走到后再用 `stay`。

## 展示与交互

每个活动实例只有一个服务端 `Mannequin` 负责位置、碰撞和交互。原版资源包和 Render 共用同一份[小头版茶茶猫](schema/sketches/npc/chachamao-small/chachamao.png)转换结果，按每个观察者的资源状态选外观。模型的辅助展示没有独立点击目标。模型键与角色类型可以分开复用。

使用配套独立引导。引导提供原生交互适配和正常停服时的排空入口。缺少角色交互适配时，请先清空双手再右键。持物点击可能触发原版用物，此时不打开简介。正常更新需先备份、停服，插件与引导同批替换，核对[停服记录](../deploy/folia/guarded/README.md)后再恢复入场。

## 接入角色

1. 参考[茶茶猫](../src/main/java/org/zexnocs/teaneko/mc/feature/npc/Chachamao.java)，按业务注册一个实现 [IFoliaNpcRole](../src/main/java/org/zexnocs/teaneko/mc/core/npc/api/IFoliaNpcRole.java) 的 Spring 组件。提供稳定的类型键、声明版本、语言表、名称键、可选模型键和跟随能力。原生外观可使用本地玩家档案。新增共用模型的角色无需重复导入模型。
2. 把名字和简介放入独立语言文件，沿用[现有语言表](../src/main/resources/i18n/zh_cn/npc.json)的写法。用当次交互提供的语言内容生成只读 [FoliaMenu](menu.md)。如果需要新的模型，先登记源文件并生成同源姿势，核对插件、资源包和两版 Render 的目录及资源。
3. 角色只描述自身和本次简介。[角色管理](../src/main/java/org/zexnocs/teaneko/mc/core/npc/FoliaNpcService.java)维护认领、权限、展示和连接生命周期。[存储](../src/main/java/org/zexnocs/teaneko/mc/core/npc/FoliaNpcStore.java)按短名串行处理。修改已经发布的类型键或声明版本前先处理已有存档兼容。
4. 复核普通玩家与管理员权限、重复创建、同一实例切换外观、混合观察、原版用物、地面跟随和重启恢复。
