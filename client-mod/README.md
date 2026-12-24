# TeaNeko Render

Java 版 26.3 的可选客户端 Mod。密集田地可在本机绘制方块、架子和植株。原版玩家照常接受服务器下发的同一份 ZIP，双方可以在同一块田上操作。物品栏、菜单、手册和物品图标仍用原版资源包。实物、权限、计时、掉落及存档完全由服务端决定。

## 给玩家

1. 只用原版时，进入服务器并接受资源包即可。首次加载世界后，若在聊天中看到建议安装的提示，可点击「安装指南」打开[GitHub Release](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.0.0)，也可以直接点击「下载 Mod」[获取客户端 JAR](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.0.0/TeaNeko-Render-26.3-1.0.0.jar)。可随时忽略，无需 GitHub 账号。
2. 要尝试本地绘制，使用 Java 25、Minecraft **26.3** 和 [Fabric Loader 0.20.1](https://meta.fabricmc.net/v2/versions/loader/26.3/0.20.1)。把 [Fabric API 0.170.0+26.3](https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.170.0+26.3/) 和 `TeaNeko-Render-26.3-1.0.0.jar` 放到该客户端实例的 `mods/`，重启游戏。不要把服务端插件或引导 JAR 放进去。
3. 进服并接受资源包。用 `/teanekorender` 查看当前路径。显示本地外观时可查看可见部件、常驻网格和顶点缓冲。准备过程中继续显示原版组合。
4. `/teanekorender off` 立即释放本地缓存并请求恢复原版，`/teanekorender on` 重新协商。命令只影响本次客户端进程，其他玩家不变。希望默认关闭可给客户端 JVM 设置 `-Dteaneko.render.client=false`。彻底移除时，关闭游戏，从该实例移出 TeaNeko Render 后以原版再进服。

以上为实测版本。此 JAR 只声明支持 26.3。服务端允许其他版本连接时，仍需根据该客户端版本核对资源包兼容性。命令文案在[简体中文语言文件](src/main/resources/assets/teaneko/i18n/zh_cn/render.properties)中，资源包可按相同路径覆盖指定键。

## 给服主

- 从同一次构建取插件、ZIP 和 SHA-1。参考[服务端配置与引导](../docs/block-rendering.md#部署和回退)，在 Folia 26.3 Build 31 上使用独立引导和匹配的自动资源包，选择 `auto` 或 `virtual`。只有虚拟展示支持逐连接切换。客户端 Mod 无需放入服务端。
- 可选通道默认开启。未安装、未应答、协议或外观目录不匹配、缺少绘制能力时，该连接保留原版展示。资源包拒绝、撤销或摘要错误遵循[运行模式](../docs/block-rendering.md#运行模式)。手动选包用 `grid`，普通实体组合和逐格实体均由原版追踪。关闭展示时 Mod 也不会自行开启。
- 启用可选通道时，首次世界加载成功后只给未登记 `teaneko:view` 的玩家发送一次安装建议。客户端主动停用本地绘制仍会登记通道，拒绝资源包也不会触发重复提醒。未安装与网络中间层拦截通道登记无法完全区分。安装状态仅用于提示，不参与握手授权。
- 按[选装下载页](../deploy/folia/README.md#选装下载页)核对独立仓库及配置地址后再开服。提示取自[简体中文文案](../src/main/resources/i18n/zh_cn/render.json)。要调整措辞，可把要覆盖的键单独写入 `plugins/TeaNekoMC/i18n/zh_cn/render.json`，保留对应的 `{mod}` 和 `{version}` 参数，正常重启生效。语言文件错误只会停用提示。
- 全服停用本地绘制时，正常停服，在 **服务端** `-jar` 前增加 `-Dteaneko.render.client=false` 后重启。需要同时固定原版布局时，使用 `-Dteaneko.render.merge=fixed -Dteaneko.render.width=4`。单独切换渲染无需改动存档。插件整体降级仍按[备份与回退](../docs/changelog/MC-1.5.0.md#升级与回退)处理。
- 先用两名玩家观察同一片田。甲用原版，乙开关本地绘制并重连。检查同一株的阶段、边界、收播和离场后的恢复。见[联机验收](../docs/client-rendering-validation.md)与[帧时间和流量](../docs/client-rendering-performance.md)。密集田地可改善帧时间，但首次发送实例、客户端缓存和显存均有成本。

## 独立构建

根工程的 `test processResources resourcePack shadowJar` 不依赖客户端安装。Mod 独立使用[此工程](build.gradle.kts)和[共享的数据定义](../src/renderProtocol/java/org/zexnocs/teaneko/view)，不打包游戏、加载器、Fabric API 或服务端代码。用 JDK 25 从仓库根目录执行以下命令。

```powershell
.\gradlew.bat -p client-mod "-PclientHome=$env:APPDATA\.minecraft" test jar
Get-FileHash -Algorithm SHA256 -LiteralPath client-mod/build/libs/TeaNeko-Render-26.3-1.0.0.jar
```

`clientHome` 指向本机已安装的游戏目录，推荐绝对路径。相对路径以 `client-mod/` 为基准。准备以下文件，使用分实例启动器时需要把对应版本的文件放在同一个构建目录下。

| 本机位置 | 用途 |
|---|---|
| `versions/26.3/26.3.jar` 和 `26.3.json` | 原版游戏与依赖清单 |
| `libraries/` | 清单列出的 Java 依赖，另含 `net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar` |
| `mods/fabric-api-0.170.0+26.3.jar` | 从总包读取嵌套的 API 模块 |

构建校验游戏、加载器和 API 的锁定摘要。首次运行还要能从 Maven Central 取得 JUnit 测试依赖。输出为 `client-mod/build/libs/TeaNeko-Render-26.3-1.0.0.jar`。该版本的目录格式为 1，传输协议为 2。

## 一次声明接入两端

[静态标记与动态读数示例](../docs/examples/render/README.md)提供两份在隔离构建中用过的完整类。新增现有能力覆盖的模型只更新插件和资源包。没有客户端业务类或逐物品的第二份登记清单。

只有增加**新的绘制能力**才需要客户端扩展。新类实现 [IViewModelSource](src/main/java/org/zexnocs/teaneko/client/api/IViewModelSource.java)，在扩展自己的 `fabric.mod.json` 的 `entrypoints` 中用 `teaneko:geometry` 提供实现类。其 `capability()` 返回唯一命名空间键。服务端新模型注解声明相同的 `capability`，并保留可用于原版的模型资源。缺少任一能力时整条连接沿用原版。内置 `teaneko:item` 已支持现有物品几何、阶段、旋转、偏移与边框，无需为新贴图重复登记。

## 数据和绘制

1. [通道](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaClientChannel.java)只接受控制消息。客户端从当前资源栈加载目录，准备完所有几何后携带摘要发起请求。服务端核对该玩家的登录代次、世界、资源包成功回执和已下发区块。
2. 服务器在所属 Region 提交不可变外观，按世界、区块和高度分层。玩家 Entity 域发出快照和带前置版本的变化，修订不符时只重发可见的对应区块。重新种植带新部件身份，重放快照不补播过去的动作。
3. [连接会话](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaViewSession.java)等待客户端首批网格上传完毕。期间变化先补齐，再确认。服务端先撤下该玩家的原版虚拟编号，再授权本地显示。离开世界、资源重载和断线时清理旧状态。
4. [世界网格](src/main/java/org/zexnocs/teaneko/client/WorldMeshes.java)按 8×8 和高度缓存。客户端线程读取光照，后台合并只读顶点，渲染线程上传、绘制、释放显存。每株上层有独立的摆动范围，12 至 18 格逐渐减弱。远景保留几何，客户端分组独立于原版的布局参数。
