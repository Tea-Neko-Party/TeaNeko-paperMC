# TeaNeko Render

Java 版的可选客户端 Mod。配套版本自带物品、字体、菜单和世界模型，可以直接绘制田地、作物与机器。原版和旧客户端仍能与新 Mod 同服，实物、权限、计时、掉落和存档都由服务端决定。

## 给玩家

请按游戏版本选一行。原版客户端仍可接受服务器资源包。

| 客户端 | 安装指南 | 下载与校验 | 配套 Fabric API |
| --- | --- | --- | --- |
| 26.3 | [1.8.0 稳定版](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.8.0) | [JAR](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.8.0/TeaNeko-Render-26.3-1.8.0.jar) · [SHA-256](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.8.0/TeaNeko-Render-26.3-1.8.0.jar.sha256) | [0.170.0+26.3](https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.170.0+26.3/fabric-api-0.170.0+26.3.jar) |
| 26.2 | [1.8.0-beta.1 预发布](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.8.0-beta.1) | [JAR](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.8.0-beta.1/TeaNeko-Render-26.2-1.8.0-beta.1.jar) · [SHA-256](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.8.0-beta.1/TeaNeko-Render-26.2-1.8.0-beta.1.jar.sha256) | [0.161.2+26.2](https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.161.2+26.2/fabric-api-0.161.2+26.2.jar) |

1. 在启动器里为对应版本建立 Java 25 和 [Fabric Loader](https://fabricmc.net/use/installer/) 实例。两版均已用 Loader 0.20.1 验证。
2. 把同一行的 Mod 与 Fabric API 放到该实例的 `mods/`，重启游戏。每个实例只保留一个匹配的 TeaNeko Render。不要把服务端插件或引导放进去。
3. 进服时，同一批素材已经生效且协商成功，会自动省去本服可选资源包。若仍收到提示，请照常接受。强制包、其他包、旧版本、资源被替换或协商失败都可能触发正常推包。
4. `/teanekorender` 显示当前状态。本地网格接管后可查看部件数和顶点缓冲。`/teanekorender off` 关闭本地网格，配套服仍保留模型选框。`/teanekorender on` 允许重新接管。希望默认关闭网格可给客户端 JVM 设置 `-Dteaneko.render.client=false`。

### 在配方图鉴里搜索

输入 `/recipes` 并选择「全部物品」或一个分类。大列表最多同时显示 84 项。用滚轮或拖动滚动条浏览，左键查做法，右键查用途。可以按中文名称或物品标识搜索，例如输入「猫尾穗」。清空后会重新列出当前分类的全部物品。

是否提供搜索由菜单决定。没有安装适配版本或连接未完成菜单协商时，沿用普通分页箱，没有搜索框。机器[同窗投料](../docs/menu.md#投料菜单)不依赖 Mod。

### 选装 JEI 查询配方

要在 JEI 里查本服配方，请在同一实例的 `mods/` 中放入上表对应的 Render、Fabric API 和下表的运行文件。两版 JEI 均为 Beta。

| 游戏 | Fabric 运行文件 | 配置库 |
| --- | --- | --- |
| 26.3 | [JEI 31.25.0.136](https://modrinth.com/mod/jei/version/31.25.0.136) | 另装 [MezzConfig 0.7.1](https://www.curseforge.com/minecraft/mc-mods/mezzconfig/files/9527944) |
| 26.2 | [JEI 30.48.0.244](https://modrinth.com/mod/jei/version/30.48.0.244) | 已内置 MezzConfig 0.6.6 |

进入配套服并获准浏览后，JEI 侧栏会自动加入公开物品。可用名称搜索，悬停侧栏物品或背包实物后按 JEI 的配方键或用途键（默认 `R` 和 `U`）。加工设备的用途会列出该机器的加工配方。格内轮换的物品任选一种，重复格按格数准备材料。旧版客户端缺少的原版物品会显示占位和原标识。配方页只供查阅，实际制作仍在原工作站或机器完成。

可以收藏单个公开物品。重登时，物品书签和查询历史先显示占位，当前服务器授权且物品键、定义版本和载体全部匹配后才显示当前信息。缺失物品和匿名条件只保存空占位，不能用于查询。撤权时停止查询并清除本服展示。为防止缓存预览在撤权后继续显示，本服动态配方不提供整页书签，仍可复制配方来源 ID。其他类别的收藏不受影响。

不装 JEI 仍能使用 Render 与 `/recipes`。单装 JEI 和必要前置可接收[服务器公开的普通配方](../docs/jei.md#普通配方与数据包)。TeaNeko 专属物品和机器配方还需要适配版 Render、服务器目录和查阅权限。相关提示见[配方语言文件](src/main/resources/assets/teaneko/i18n/zh_cn/jei.properties)。

### 预览暮铃手杖的放置位置

两版都支持 MC-1.10.0 的本地预览。连接 MC-1.9.0 时，仍能接收旧服提供的虚影。

旧服手杖与部分投影工具都使用木棍。MC-1.10.0 将手杖成品改为回响碎片，玩家保留投影工具原来的木棍绑定即可。升级旧手杖需要服务器更新插件和配套引导，配方仍为暮铃和两根木棍。

主手拿暮铃手杖，副手拿可由玩家正常放置的原版方块，例如石头、台阶、楼梯或火把。对准真实方块的一面，半透明模型会显示预计的位置和方向。箱子、旗帜等没有普通模型的方块会显示浅蓝色轮廓，缺少形状时只标出所在格。门和床可以一次显示两格，每批最多预览 128 个位置，对应最多 64 次放置。只有你能看见，其他玩家的碰撞和瞄准不受影响。移开准星或换手即可取消预览。右键时服务器会重新检查，实际放置可能随周围方块、权限或剩余材料而变化。

`/teanekorender off` 会隐藏虚影。未安装配套 Mod 时仍可使用手杖。技术细节见[方块虚影](../docs/block-rendering.md#本人可见的方块虚影)。

Render 1.4.0 系列连接 MC-1.10.0 后，在握手完成时改由本机计算预览。旧服仍按旧协议接收虚影。在新服，没安装 Mod 的玩家会看到只给自己发送的浅蓝粒子。主动执行 `/teanekorender off` 也会停掉这类标记。

### 开光影与查看教程

- 开启 Iris 光影时，Mod 把已烘焙的图层交给游戏的物品渲染流程。关闭光影时，直接绘制已上传的网格。开关共用同一份逐格数据和模型选框。单装 Sodium 继续使用网格。若无法识别光影状态或本地绘制失败，服务器恢复虚拟展示，有效的配套连接仍能订阅选框。
- F3 + T 会重新核对资源。若其他资源包覆盖了本批素材且没有可用的本服包，该连接会恢复实物及普通菜单。取消覆盖后重载，或重新进服接受本服包。切换显示方式不会重置作物或机器。
- 从 `/guide` 打开本服教程。合成示例使用游戏工作台和实际物品，普通书仍用原版界面。查作物时先选对象，单项说明只介绍当前对象。`/recipes` 内的可操作槽有悬停框，可点原料或用途中的产物继续查做法。详见[菜单说明](../docs/menu.md#物品浏览器)。

### 使用 26.2 测试版

26.2 连接 26.3 需要服主提供跨版本支持。本轮隔离服使用 ViaVersion 和 ViaBackwards 5.13.2。旧版自动收包和新版协商分开验证。手工加载 ZIP 时，26.2 可能提示版本不匹配。Mod 列表介绍和客户端命令文案在[简体中文语言文件](src/main/resources/assets/teaneko/i18n/zh_cn/render.properties)中。 `render.mod.description` 由构建器写入 `fabric.mod.json`，修改后重新构建两版 Mod。

## 给服主

- 从同一次构建取插件、独立引导、ZIP 和 SHA-1，按[服务端配置与引导](../docs/block-rendering.md#部署和回退)在 Folia 26.3 Build 31 上配置自动推包。使用 `auto` 或 `virtual`。保留原版玩家的下载地址，允许内置替代时使用 `require-resource-pack=false`。客户端 Mod 单独提供给玩家。
- 可选通道默认开启。未安装、未应答、协议或外观目录不匹配、缺少绘制能力时，该连接保留原版展示。资源包拒绝、撤销或摘要错误遵循[运行模式](../docs/block-rendering.md#运行模式)。手动选包用 `grid`，普通实体组合和逐格实体均由原版追踪。关闭展示时 Mod 也不会自行开启。
- 启用可选通道时，首次世界加载成功后只给有匹配发布版本且未登记 `teaneko:view` 的玩家发送一次安装建议。客户端主动停用本地绘制仍会登记通道，拒绝资源包也不会触发重复提醒。未安装与网络中间层拦截通道登记无法完全区分。安装状态仅用于提示，不参与握手授权。
- 按[选装下载页](../deploy/folia/README.md#选装下载页)核对独立仓库及配置地址后再开服。提示取自[简体中文文案](../src/main/resources/i18n/zh_cn/render.json)。要调整措辞，可把要覆盖的键单独写入 `plugins/TeaNekoMC/i18n/zh_cn/render.json`，保留对应的 `{mod}` 和 `{version}` 参数，正常重启生效。语言文件错误只会停用提示。
- 全服停用内置协商和本地绘制时，正常停服，在 **服务端** `-jar` 前增加 `-Dteaneko.render.client=false` 后重启。需要固定原版布局时，使用 `-Dteaneko.render.merge=fixed -Dteaneko.render.width=4`。仅切换渲染无需改存档，涉及工坊的整服恢复遵循[启动保护手册](../deploy/folia/guarded/README.md)。
- 先用两名玩家观察同一片田。甲用原版，乙开关本地绘制并重连。检查同一株的阶段、边界、收播和离场后的恢复。见[联机验收](../docs/client-rendering-validation.md)与[帧时间和流量](../docs/client-rendering-performance.md)。密集田地可改善帧时间，但首次发送实例、客户端缓存和显存均有成本。

## 独立构建

本版对应 [version.properties](../version.properties) 中的 `MC-1.14.0`。`renderVersion.26.3` 为 `1.8.0`，`renderVersion.26.2` 为 `1.8.0-beta.1`。两版使用同批资源包。服务器管理员可按[选装下载页](../deploy/folia/README.md#选装下载页)更新外置推荐。

根工程的 `test processResources resourcePack shadowJar` 不依赖客户端安装。Mod 独立使用[此工程](build.gradle.kts)和[共享的数据定义](../src/renderProtocol/java/org/zexnocs/teaneko/view)，不打包游戏、加载器、Fabric API 或服务端代码。用 JDK 25 从仓库根目录执行以下命令。

```powershell
.\gradlew.bat resourcePack
$game = "26.3"
$versions = ConvertFrom-StringData -StringData (Get-Content -Raw -Encoding UTF8 -LiteralPath .\version.properties)
$version = $versions["renderVersion.$game"]
.\gradlew.bat -p client-mod "-PclientGame=$game" "-PclientHome=$env:APPDATA\.minecraft" clean test jar
Get-FileHash -Algorithm SHA256 -LiteralPath "client-mod/build/$game/libs/TeaNeko-Render-$game-$version.jar"
```

`clientGame` 可选 `26.2` 或 `26.3`，省略时取根工程 `foliaVersion`，当前为 26.3。`clientHome` 指向本机已安装的游戏目录，推荐绝对路径。相对路径以 `client-mod/` 为基准。只需准备目标客户端的文件。

| 本机位置 | 用途 |
|---|---|
| `versions/<游戏版本>/<游戏版本>.jar` 和同目录的同名 `.json` | 原版游戏与依赖清单 |
| `libraries/` | 清单列出的 Java 依赖，另含 `net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar` |
| `mods/fabric-api-0.161.2+26.2.jar` 或 `mods/fabric-api-0.170.0+26.3.jar` | 从对应版本的总包读取嵌套的 API 模块 |
| `libraries/net/fabricmc/sponge-mixin/0.17.5+mixin.0.8.7/sponge-mixin-0.17.5+mixin.0.8.7.jar` | 可以用 `-PclientMixin` 指向同一文件 |
| `mods/iris-fabric-1.11.4+mc26.2.jar` 或 `mods/iris-fabric-1.12.3+mc26.3.jar` | 编译时引用 Iris 的公开查询接口。可用 `-PclientIris` 指定对应 JAR，不打入成品 |

编译和测试只取对应版本的 `mezz.jei:jei-<游戏版本>-common-api:<JEI 版本>`，从 [JEI 上游 Maven 仓库](https://maven.blamejared.com/mezz/jei/) 解析并核对 SHA-256。运行包和 API 都不随 Render 分发。离线构建时可在上述客户端命令附加 `--offline "-PjeiRepo=<本地 Maven 仓库绝对路径>"`。仓库下应保留 `mezz/jei/jei-<游戏版本>-common-api/<JEI 版本>/` 中原名的 POM 与 JAR。Gradle 和测试依赖也须已缓存。

默认使用主工程的 `build/resourcepack/TeaNeko-MC-1.14.0.zip`。也可传入 `"-PclientPack=<同批 ZIP 路径>"`，相对路径以 `client-mod/` 为基准。构建会在所选 ZIP 同目录读取两份文件，文件名分别在 ZIP 完整文件名后追加 `.sha1` 和 `.starters`。例如使用 `pack.zip` 时，一起提供 `pack.zip.sha1` 和 `pack.zip.starters`。三者均由根工程 `resourcePack` 生成。

原版播种材料清单让准星纠正能识别蒲公英等可以播种的方块物品。清单缺失、为空、标识非法、重复或未按升序排列时构建失败。两版 JAR 均按原始字节写入根目录的 `teaneko-starters.txt`。清单不含育种数值，玩家无需另装。

构建会比对 ZIP 的 SHA-1、逐项校验 `teaneko-assets.index`，复制正式资源和清单，不复制 `pack.mcmeta`。图文页的小图由 [plates.properties](src/main/resources/assets/teaneko/reader/plates.properties) 引用，从同名正式物品图自动生成。只保留明确登记的布局、收集器和联网宽图。两版使用独立输出目录，26.2 的产物为 `client-mod/build/26.2/libs/TeaNeko-Render-26.2-1.8.0-beta.1.jar`。

发布前先按[版本与成品核对](../docs/development.md#发布前核对)检查候选号。完成 JAR 构建后在根目录执行 `.\gradlew.bat --offline verifyRelease "-PreleaseTargets=$game"`，核对所选游戏线的文件名、`fabric.mod.json`、共享素材清单和同批原版播种材料。两条游戏线的标签分别按各自的 `v<版本>` 生成。

构建校验游戏、加载器和 API 的锁定摘要。首次运行还要能从 Maven Central 取得 JUnit 测试依赖。输出目录为 `client-mod/build/<游戏版本>/libs/`。两版共用目录格式 2 和 `teaneko:view` 协议 3。旧协议无法取得免包资格，服务器沿用原推包流程。旧端接包后保留原版虚拟展示。物品图层写入、材质管线、绘制通道和着色器分别放在 [26.2](src/26.2) 与 [26.3](src/26.3) 目录。模型声明、连接协商、世界状态、网格构建和显存释放共用[主源码](src/main/java/org/zexnocs/teaneko/client)。

### 同一株的分件显示

静态装饰由一个中件 `DECORATION` 和可选的 `EXTRA_A`、`EXTRA_B` 组成。三件共用上层身份与修订。全量和增量都完整指定两侧，缺省或空位会清除对应旧件。边框变化和重订阅保留两侧，同修订发生换件冲突时请求区块纠偏。普通上层仍用 `NORMAL`。

[网格取件](src/main/java/org/zexnocs/teaneko/client/MeshTile.java)按底座、中件、A、B 取同格光照，普通网格与 Iris 沿用同一份列表。装饰只参与绘制，不接收摆动，也不改变田面、杂交架的选取或交互距离。育成和传代见[田间指南](../docs/crop-breeding.md#在空架旁传代)。

## 一次声明接入两端

[静态标记与动态读数示例](../docs/examples/render/README.md)提供两份完整类。在已有能力内新增模型仍只需一份声明和资源。沿用旧 JAR 的玩家可以正常收取新服务器包。希望继续免收时，用同一份 ZIP 重打双版 JAR，无需另写客户端业务类或逐物品登记清单。

只有增加**新的绘制能力**才需要客户端扩展。新类实现 [IViewModelSource](src/main/java/org/zexnocs/teaneko/client/api/IViewModelSource.java)，在扩展自己的 `fabric.mod.json` 的 `entrypoints` 中用 `teaneko:geometry` 提供实现类。其 `capability()` 返回唯一命名空间键。服务端新模型注解声明相同的 `capability`，并保留可用于原版的模型资源。缺少任一能力时整条连接沿用原版。内置 `teaneko:item` 已支持现有物品几何、阶段、旋转、偏移与边框，无需为新贴图重复登记。

## 数据和绘制

1. [配置协商](src/main/java/org/zexnocs/teaneko/client/EarlyPackClient.java)只使用已完成校验的指纹。进入世界后，[游戏通道](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaClientChannel.java)另行核对连接、当前世界、目录、资源资格和已下发区块。只有后者同步逐格数据。
2. 服务器在所属 Region 提交不可变外观，按世界、区块和高度分层。玩家 Entity 域发出快照和带前置版本的变化，修订不符时只重发可见的对应区块。重新种植带新部件身份，重放快照不补播过去的动作。
3. [连接会话](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaViewSession.java)等待客户端首批网格上传完毕。期间变化先补齐，再确认。服务端先撤下该玩家的原版虚拟编号，再授权本地显示。离开世界、资源重载和断线时清理旧状态。
4. [世界网格](src/main/java/org/zexnocs/teaneko/client/WorldMeshes.java)按 8×8 和高度缓存。客户端线程读取光照，后台合并只读顶点，渲染线程上传、绘制、释放显存。普通植株的上层有独立的摆动范围，12 至 18 格逐渐减弱。远景保留几何，客户端分组独立于原版的布局参数。
5. [选框](src/main/java/org/zexnocs/teaneko/client/SelectionOutline.java)使用[绘制模型的可见面](src/main/java/org/zexnocs/teaneko/client/OutlineGeometry.java)。每台机器按机身和当前显示的状态部件画一个长方体，保留模型的尺寸、偏移和朝向，省去内部拼缝。栽培盆的盆口计入机身，盆内植株按生长阶段单独画框。选取普通植株、田面和杂交架时仍按实际可见面判断遮挡，透过空隙可以选到里面的植株。原版选取距离、放置和点击位置不变。
6. 安装 Iris 时，在 `COLLECT_SUBMITS` 读取一次本帧光影状态。光影开启时使用[原版物品提交](src/main/java/org/zexnocs/teaneko/client/WorldItemModel.java)，沿用同一批部件、姿态、光照和摆动。关闭时由稍后的网格回调消费这一帧。切换时不重订外观，不重复绘制私有仓牌。异常回退与复测范围见[光影切换核对](../docs/block-rendering.md#光影切换核对)。
