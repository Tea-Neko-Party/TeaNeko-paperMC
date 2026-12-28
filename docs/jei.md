# 用 JEI 查看 TeaNeko MC 配方

MC-1.11.0 开发版 · [原有配方图鉴](menu.md#物品浏览器) · [客户端](../client-mod/README.md) · [开发接入](#新增配方)

## 玩家怎么用

进服后打开背包，把鼠标放在物品上。默认按 **R** 看做法，按 **U** 看用途。改过键位时，以游戏控制设置中 Just Enough Items 的绑定为准。

- **想做暮铃手杖**，在 JEI 列表中找到手杖，按 R。合成页保留空格和斜向摆法。标有「需用工作台」的配方要在工作台上做。
- **捡到一枚橡木芯**，指向它按 U。手工能换 1 根橡木原木，放进提取机可得到 3 根。机器图标说明加工地点，制作时不会消耗机器。
- **同一格轮流出现不同物品**，任选其中一种即可。杂交架需要一个栅栏门和一份硝磷基肥，画面中轮换的门不需要全部收集。

JEI 提供查阅。实际合成、投料和取货仍在游戏中的工作台或机器上进行。自然杂交请在田间查看，回收点数以回收机面板的预估为准。

可以收藏物品，稍后再用 R 或 U 查当前服务器的配方。整张 TeaNeko 配方页不提供固定书签。服务器撤销查阅权限、切换存档或物品定义已变化时，旧物品记录可能显示为占位。

## 安装范围

服务端沿用 Folia 和配套独立引导。客户端请使用匹配的 Fabric Loader、Fabric API、TeaNeko Render 与 JEI。下表为本批开发使用的版本，旧版 Render 1.4.0 不含配方接入。此页没有为开发版创建公开下载。

| Minecraft | TeaNeko Render | JEI Fabric | 配置依赖 |
| --- | --- | --- | --- |
| 26.3 | 1.5.0 | [31.25.0.136](https://modrinth.com/mod/jei/version/31.25.0.136) | 单独安装 [MezzConfig 0.7.1](https://www.curseforge.com/minecraft/mc-mods/mezzconfig/files/9527944) |
| 26.2 | 1.5.0-beta.1 | [30.48.0.244](https://modrinth.com/mod/jei/version/30.48.0.244) | 本版 JEI 已内置 MezzConfig 0.6.6 |

未安装 JEI 或适配版 Render 时，仍可输入 `/recipes` 查看公开图鉴。只装 JEI 及其前置时，可查看[普通配方](#普通配方与数据包)。同时安装适配版 Render、取得本服查阅权限并收到目录后，才能看到 TeaNeko 配方页。缺少目录时，JEI 可能按原版载体查询。例如除草剂可能打开纸的配方。26.2 缺少杨木原木、杨木栅栏门和杨木告示牌。对应格子提示缺失物品的标识，保留实际数量，也能继续查看同格的其他候选。

## 新增配方

沿用[统一配方声明](extension-foundations.md#配方声明与原料保护)。下面三种现成写法都只在服务端登记一次。

| 要表达的规则 | 从哪里开始 |
| --- | --- |
| 有序图案、重复格、工作台限制 | [暮铃手杖](../src/main/java/org/zexnocs/teaneko/mc/feature/wand/WandContent.java) 使用 `shaped` 和 `workbenchOnly()` |
| 一个格子可换多种材料 | [杂交架](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/NekoCrops.java) 用 `anyOf` 合并多种栅栏门 |
| 同一原料的手工和加工两条路线 | [工坊加工](../src/main/java/org/zexnocs/teaneko/mc/feature/workshop/processing/ProcessingContent.java) 分别声明工作站和加工配方，两条路线使用不同的配方 ID |

1. 通过现有内容模块的 `recipes(items)` 或 [IFoliaRecipeProvider](../src/main/java/org/zexnocs/teaneko/mc/core/recipe/api/IFoliaRecipeProvider.java) 返回声明。需要公开展示的自定义物品使用原有图鉴分类。用稳定、全局唯一的配方 ID，同一个提供器只接入一次。
2. 原料和产物按实际槽位填写。自定义匹配器提供 `examples(items)`，以便系统生成候选和反查索引。加工配方的 `scope` 采用公开机器的登记键，机器会作为加工地点参与用途查询。即使输入和输出全是原版材料，玩家仍能查到这台机器的加工方法。
3. 服务端在配方编译通过后发布目录。变更工作站配方时按常规更新插件并重启，重新入服核对做法、用途、格子数量和真实制作结果。新增同类配方无需再向客户端逐条登记。新物品若使用了新贴图，仍须同步资源。

[服务端配方服务](../src/main/java/org/zexnocs/teaneko/mc/core/recipe/FoliaRecipeService.java)同时编译游戏用的规则与[只读目录](../src/renderProtocol/java/org/zexnocs/teaneko/view/RecipeCatalog.java)。物品键、定义版和载体用于识别背包实物，名称与模型只管显示。原版纸与纸做底材的收成各自检索。不下发玩家背包、机器实存、私有组件或作物血统。未公开物品不进入专属物品列表。

## 普通配方与数据包

服务端安装同批插件和独立引导后，默认同步当前生效、来源可核对的原版配方。客户端的 Fabric Recipe API 负责接收。只装 JEI 及其前置也能接收这份普通配方。TeaNeko 物品身份、工作台限制及机器加工页由 Render 的专属目录补充。

额外数据包需要选择公开的配方命名空间。假设公开配方的 ID 为 `garden:rose_dye` 和 `mill:flour`，在服务端启动命令的 `-jar` 之前加入下面的参数，再按正常维护流程启动。

```text
-Dteaneko.recipeSync.publicNamespaces=garden,mill
```

- 填配方 ID 冒号左边的名字。多个名字用英文逗号隔开。之后同一命名空间里的新配方随服务端规则生效自动纳入，无需再填写每条 ID。
- 该设置允许所有能接收此协议的玩家查阅这些普通配方。仅填写可整体公开的命名空间。运行时添加或替换的配方、被移除的配方以及 TeaNeko 专属声明不会通过这条通道发送。
- 如需停用普通配方同步，在同一位置加 `-Dteaneko.recipeSync=false`。这不影响 `/recipes` 或专属目录。客户端可能回到 JEI 自带的默认配方，定制服规则以实际服务器为准。

[插件入口](../src/main/java/org/zexnocs/teaneko/mc/core/recipe/sync/FoliaRecipeSyncService.java)与[独立引导](../src/foliaBootstrap/java/org/zexnocs/folia/recipe/FoliaRecipeRuntime.java)在规则发布时生成快照。发包时先匹配当前连接协商的协议、序列器和这次原版更新。在同服安装 ViaVersion 时按实际客户端版本选择内容。启用 BungeeCord、Velocity 或 Proxy Protocol 转发时，本服无法核对最终客户端版本，会停用普通配方同步。无法确认目标版本或缺少所需能力时，保留原有更新流程。

### 经 ViaBackwards 使用 26.2

本批按 ViaVersion 与 ViaBackwards 5.13.2 核对。服务端逐格取出当代生效的候选，只保留两版中标识一致的物品。结果缺失或任意必需格没有可用候选时，跳过这条普通配方。26.3 的酿造规则、动态地图以及尚不能在旧版还原的结果组件也会被排除。专属目录里的缺物提示仍由 Render 负责。

升级游戏或转换组件时，先按两版物品注册表的完整键确认编号双向一致，再复核[26.2 编号映射](../src/foliaBootstrap/java/org/zexnocs/folia/recipe/FoliaRecipe262Registry.java)和[配方字段](../src/foliaBootstrap/java/org/zexnocs/folia/recipe/FoliaRecipe262.java)。用仅在服务端存在的配方核对初次登录、重连及原料、数量、用途，再分别检索本服物品和它的原版载体。

## 专属目录的同步与权限

- `teaneko.recipe.browse` 控制公开查阅，沿用 `/recipes` 的权限。浏览不授予管理员领物权限。
- 只有安装兼容 JEI 且支持本服通道的连接会请求目录。客户端每 5 秒报告当前修订号，目录未变时只续期。收到完整且校验通过的目录后，客户端一次切换查询结果。部分到达的目录不会参与检索。
- 撤销权限后，下次复核清空专属查询。若失联，15 秒未取得有效响应也会清空。恢复权限后可再次接收。退出、换服或 JEI 运行时结束都会释放本次连接的数据。
- TeaNeko 专属物品在 JEI 历史和书签里只记录登记键、定义版本与载体。缺少的原版物品或未公开的槽位只存一个空标记。新连接收到授权目录后再解析可用物品。JEI 自带的原版查询按其自身设置保留历史。撤销本服查阅权限不会删除玩家已有的本地记录。
- 服务端负责最终匹配、扣料、权限及交付。客户端只能订阅目录，不能通过此通道要求发物、填格或执行配方。

接入方式可参阅 [JEI Fabric 开发指南](https://github.com/mezz/JustEnoughItems/wiki/Getting-Started-%5BMinecraft-26.1.2-and-26.2%5D#fabric)和[运行时接口说明](https://github.com/mezz/JustEnoughItems/wiki/Runtime-JEI-Integration-%5BMinecraft-1.21.11-to-26.2%5D)。
