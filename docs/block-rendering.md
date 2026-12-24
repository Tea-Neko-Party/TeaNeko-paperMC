# 方块展示与服务端引导

实物决定能否交互和产出，展示只呈现当前外观。原版 26.3 客户端使用同版资源包，无需安装 Mod。这里说明如何接入与切换。现场截图、采样条件和限制见[实机记录](block-rendering-validation.md)。

![原版客户端中的连片育种田与混种植株](images/render-field-mixed.png)

## 运行模式

在 Java 的 `-jar` 之前传入 `-Dteaneko.render=模式`。组合默认边长为 4，可用 `-Dteaneko.render.width=1`、`2` 或 `4` 指定。更改模式需要完整停服重启。

| 模式 | 启用条件与用途 |
|---|---|
| `auto`，默认 | 下发的资源包 SHA-1 与插件匹配时，有独立引导就用虚拟组合，无引导就用实体组合。服务端完全没有配置资源包时保留逐格展示，供手动装包使用。 |
| `virtual` | 要求独立引导和摘要匹配。只向已收到区块且确认加载对应包的玩家发送虚拟展示，服务端世界中没有这批展示实体。 |
| `grid` | 使用非持久的真实组合实体。适合普通启动或手动装包的本地测试。边长 1 也会把同格两个部件合到一个展示里。 |
| `single` | 逐格实体对照。基础层和上层各一个，便于排查取光、剔除或组合模型问题。 |
| `off` | 关闭方块展示。播种、计时、交互、收获、手册和区块存档沿用实物路径。 |

`auto` 在服务端声明了资源包但摘要错误时停止本次展示初始化。`virtual` 缺少引导时同样报告原因。方块展示是可选初始化器，检查启动日志中的「方块渲染」以及「已启用虚拟组合」或「已启用实体组合」，不要只看插件是否启用。

真实实体由原版追踪，无法按玩家过滤。未加载匹配资源包的客户端可能看到缺失模型。虚拟模式会在玩家拒绝、加载失败、移除资源包时撤下展示。仅在本地勾选 ZIP 不会提供对应的服务端回执，手动验证请选择 `grid`。两种路径都保留原版交互和观察手册的替代图标。

## 部署和回退

1. 按[构建与部署](../README.md#构建与部署)从同一次构建取得 Shadow JAR、资源包 ZIP 和 `.zip.sha1`。正常停服并备份世界、插件数据、旧包地址及摘要、启动命令和旧版产物。
2. 在 `plugins/` 中只安装一个 `TeaNeko-MC-1.4.0.jar`。将 `TeaNeko-MC-1.4.0.zip` 放到客户端可下载的位置，设置 `server.properties` 的 `resource-pack`、`resource-pack-sha1`，同一资源包沿用 `resource-pack-id`。见[同机分发资源包](../deploy/folia/README.md#同机分发资源包)。
3. 普通服沿用原来的 Folia 启动命令。要使用虚拟组合，按下节替换启动入口。两种启动方式共用世界和插件数据。
4. 进入服务器并接受资源包。检查一块孤立田、相邻田、原版耕地、栅栏门与不同朝向的架子。确认收获后仍有土面，离开视距或重新连接后显示最新状态。
5. 引导失败时先停服，恢复原 Folia 启动命令，去掉强制 `virtual` 的参数。`auto` 会在包匹配时回到实体组合。仅切换展示方式无需迁移存档。若需降级到旧版插件，按[升级与回退](changelog/MC-1.4.0.md#升级与回退)成套还原升级前的世界、玩家、容器、插件数据、数据库和旧版产物及配置。真实展示随区块和世界关闭释放。

## 独立引导

仅适用于 [Folia 26.3 Build 31](../version.properties) 和 Java 25。启动包、补丁版服务端、库依赖都要与[版本清单](../src/foliaBootstrap/resources/folia-bootstrap.properties)及启动包内的 Paperclip 清单一致。启动前确认当前目录是服务器目录，已按正常流程准备服务端并接受其许可。

首次在用于构建或启动的服务器目录运行一次解包。下面的 JAR 文件名可按实际文件名调整。

```sh
java -Dpaperclip.patchonly=true -jar folia-26.3-31.jar
```

在项目根目录构建独立 ZIP。`-PfoliaHome` 指向上一步生成 `versions/` 与 `libraries/` 的目录，默认是项目下的 `run/`。常规插件构建不要求本地存在服务端。

```powershell
.\gradlew.bat foliaBootstrap -PfoliaHome="<本地目录>"
```

打包会先执行 `testFoliaBootstrap`，用锁定版本的协议和 Netty 队列核对写入失败、换世界、解绑与资源包确认。可用相同的 `-PfoliaHome` 单独运行该任务，无需启动服务器。

产物为 `build/distributions/TeaNeko-FoliaBootstrap-26.3-31.zip`。将 ZIP 解压到服务器根目录，保持 `bootstrap/TeaNeko-FoliaBootstrap.jar` 和 `bootstrap/lib/` 的相对位置。它们不放入 `plugins/`。依赖为 `sponge-mixin-0.17.5+mixin.0.8.7`、`asm-analysis-9.11.1`、`asm-util-9.11.1`，离线构建可用 `-PrenderLibraries=本机目录` 提供这三个文件。[构建任务](../gradle/folia-bootstrap.gradle.kts)校验摘要。Mixin 原包附带许可，另在引导 JAR 中保留 [ASM 许可](https://asm.ow2.io/LICENSE.txt)。

保留原有 JVM 参数、生产环境变量、工作目录和进程管理方式。以下命令示意从服务器根目录启动。

```sh
java -Dteaneko.render=virtual -Dteaneko.render.width=4 -jar bootstrap/TeaNeko-FoliaBootstrap.jar folia-26.3-31.jar nogui
```

原有 [Linux 启动脚本](../deploy/folia/README.md)仍走普通启动和稳定版更新。锁定引导不得自动追随新的 Folia 构建。启动日志应在服务端主入口之前输出「已完成 Folia 26.3 Build 31 的连接注入」。摘要不符、缺库或注入未命中会在加载世界前失败。升级时需重新核对注入点、类加载顺序、元数据协议和联机回退。

## 扩展接入

[展示服务](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaRenderService.java)由 Spring 提供。扩展在所属 Region 提交业务状态后发布可见快照，恢复时根据实物重建。平台不保存业务状态，不根据展示是否存在决定掉落、交互或计时。

### 独立模型与垂直堆叠

以下示例只说明声明方式。可以在扩展已有的具体类型上集中声明模型，无需为每个部件创建可领取物品。模型和贴图仍由[资源包构建器](../resourcepack/README.md#世界展示模型)验证。

```java
@FoliaViewModels({
        @FoliaViewModel(value = "example:body", rotations = {
                FoliaViewRotation.NONE, FoliaViewRotation.LEFT,
                FoliaViewRotation.BACK, FoliaViewRotation.RIGHT
        }),
        @FoliaViewModel(value = "example:indicator", detail = true, lift = 0.25f)
})
```

在已有放置、状态提交、区块恢复和拆除回调中使用同一套 API。`body` 和 `indicator` 是声明对应的 `NamespacedKey`，`partId` 是上层部件本次安装的 UUID。相同部件刷新时继续使用原身份。

```java
var light = powered
        ? new FoliaBlockView.Detail(partId, indicator, null, FoliaViewRotation.NONE)
        : null;
var view = new FoliaBlockView(instance.instanceId(), body, rotation, light);
renderer.show(block, view, null);
```

- 每个真实坐标对应一个 `FoliaBlockView`。基础层可以带一个独立的可选上层，二者朝向可不同。移除上层时重新提交仅含基础层的快照。
- 整个实物拆除时调用 `renderer.remove(block, instance.instanceId())`。迟到的旧实例移除不会删除同位置的新实例，业务延迟提交前仍需按真实放置身份复核。
- 三层堆叠使用三个实际 Y 坐标与各自的放置身份，分别调用 `show`。上层实物也可以拥有自己的部件。拆换中层无需重建整列。可见性由原版载体、模型几何及遮挡共同决定。
- 同一高度的同类基础模型需要拼接时，指定 `connected`。主体和边框使用[连片模型声明](../resourcepack/README.md#世界展示模型)。仅连角时使用保留完整外沿的连片模型。没有声明连接的部件不参与邻接索引。

### 阶段与动画

静态部件可用 `template` 复用几何模板，不用注册背包物品。例如[三级杂草](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropVisuals.java)通过 `@FoliaViewModels` 成组声明，共用交叉枝叶的几何，贴图各自独立。

仅使用 `@FoliaViewModel(lift = 15f / 16)` 时，构建器从同类型的 `@FoliaItemModel` 读取全部形态和阶段。`Detail.form` 提供形态键，`stage` 传从零开始的阶段，静态部件传 `null`。未声明的模型、阶段或朝向会报告错误。空位只来源于没有部件或明确的移除。

[育种扩展](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropVisuals.java)只发布土面、架子方向、植株可见形态与阶段。双尾麦成熟时附带 `new FoliaViewSwing(0.22f, 4)`，每段插值 4 刻。组合路径暂时抽出这一株，摆动后按原实例和修订合回。边缘变动只改基础层，替换、收获和区块卸载会撤销旧动作。恢复时传空，授粉轨迹和音效由业务事件控制。栅栏门的关闭与靠墙修正归[杂交架实物回调](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropRack.java)。

## 运行边界

| 层次 | 数据与执行域 |
|---|---|
| [场景](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaRenderScene.java) | 区块内在所属 Region 按坐标、实例与修订发布。只保存不可变外观，卸载丢弃。 |
| [邻接](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaTileLinks.java) | 同世界同高度最多检查八邻格。跨区块且当前 Region 已持有目标时直接刷新，其他区域合并受影响的位置，通过执行服务返回目标 Region。 |
| [组合](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaGridBatch.java) | 网格不越区块，负坐标向下对齐。按 Y 与网格分组，同一区块的改动共用一次延时提交，最后一个格子移除时回收该组。局部摆动按区块、起始刻和时长共用回调。 |
| [虚拟输出](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaVirtualDisplays.java) | 按玩家连接、世界和已发送区块订阅。只把有变化的组发给当前观看者，在玩家 Entity 域创建物品参数、分配编号和提交发包。离开、解绑和关服释放订阅与临时编号。 |
| [真实输出](../src/main/java/org/zexnocs/teaneko/mc/core/render/FoliaWorldDisplays.java) | 保存本轮非持久展示的 UUID 和最后图像，校验归属后原位更新。不搜索附近实体。 |

[独立引导](../src/foliaBootstrap/java/org/zexnocs/folia/FoliaBootstrap.java)在 `org.bukkit.craftbukkit.Main` 之前加载 Mixin。唯一注入点为 [Connection.channelActive(Lio/netty/channel/ChannelHandlerContext;)V](../src/foliaBootstrap/java/org/zexnocs/folia/mixin/FoliaConnectionMixin.java) 的 `RETURN`，要求恰好命中一次。[连接观察器](../src/foliaBootstrap/java/org/zexnocs/folia/FoliaRenderChannel.java)在 Netty 的 `packet_handler` 前观察区块发送、移除、登录、重生和资源包推送或卸载。出站包写成功才发布变更，入站回执须对应本连接的包 ID 和已推送摘要。拒绝或失败会结束该次请求，必须重新推送才能确认。重生通知重绑当前世界，断线清除索引。网络回调不读 Bukkit 世界或存档。

插件通过 [ServiceLoader 接口](../src/main/java/org/zexnocs/teaneko/mc/core/render/bridge/IFoliaDisplayTransport.java)取得能力。[传输实现](../src/foliaBootstrap/java/org/zexnocs/folia/FoliaDisplayTransport.java)向服务器统一分配器申请实体编号，使用原版展示元数据包。启动组件不持有业务 Bean 或玩家目录，连接绑定在插件关闭前解除。展示编号、短码、网格位置和待播效果都不写入实物。

后续如需客户端 Mod，可沿用[场景输出边界](../src/main/java/org/zexnocs/teaneko/mc/core/render/IFoliaViewRenderer.java)中的位置、修订和稳定外观键，另行协商客户端能力。现有组合选择表只服务原版路径。本次没有引入客户端工程，也没有注册机器玩法。
