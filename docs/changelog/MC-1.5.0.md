# TeaNeko MC 1.5.0

2026/12/24，使用 Java 25、Folia 26.3 稳定版 #31。**原版玩家接受配套资源包即可游玩。** 本次更新改变展示和传输方式，沿用 [MC-1.4.0](MC-1.4.0.md) 的实物、交互、收获与存档格式。

## 玩家与服主

- 大面积育种田和植株支持按相邻位置动态合并、断开时自动拆分。实体和虚拟展示默认仍为固定 4×4。按需启用矩形或 8×8 上限。区块边缘正常收边，堆叠部件按高度分别更新。修复快速重载时旧展示回流的问题。
- 在[服务端 Mixin 引导](../block-rendering.md#独立引导)启动的虚拟模式中，玩家可选装 [TeaNeko Render 1.0.0](../../client-mod/README.md)。同服玩家可分别使用原版组合与本地网格。使用 `/teanekorender` 查看状态，`/teanekorender off` 切回原版，`/teanekorender on` 重新协商。未安装、未就绪或版本不匹配时保留原版路径。
- 未检测到 Mod 的玩家首次加载世界后会私下收到一条安装建议。点击[「安装指南」](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.0.0)可查看依赖和校验值，点击[「下载 Mod」](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.0.0/TeaNeko-Render-26.3-1.0.0.jar)可直接获取 JAR。使用原版可直接忽略。已安装后即使关掉本地绘制也不会被催装。
- 本地绘制按 8×8 分组，按格取光，支持上层单株摆动。万株静止场景的三次本机对照中，P95 帧时间中位数下降 33.3%，首次同步随机实例和本地顶点缓存有额外开销。详见[性能对照](../client-rendering-performance.md)。
- 扩展只需[一次声明](../examples/render/README.md)。在现有能力内增加模型或提供器后，重新构建插件与配套 ZIP 即可，已有客户端 JAR 无需更换。

## 构建产物

| 文件 | SHA-256 |
|---|---|
| `build/libs/TeaNeko-MC-1.5.0.jar` | `1f7b2573442104d6479303d644708d9c8e6d1e5057a4db3f21314d188e5b0f57` |
| `build/resourcepack/TeaNeko-MC-1.5.0.zip` | `2d2dd22773a2e6097d77bb4253d9515667b5e4614f4de91f4a28b9041d52a644` |
| `build/distributions/TeaNeko-FoliaBootstrap-26.3-31.zip` | `9de0e1df0ec17ef847e3a5de5fd992344c420a2e66be1226fce5a7d355c3c30d` |
| `client-mod/build/libs/TeaNeko-Render-26.3-1.0.0.jar` | `b5ee7db8480834bdb36ed3539177b2a92b67bed1bdaa6e9862d91651f84f8789` |

本次资源包为 133,457 字节，`server.properties` 使用的 SHA-1 为 `8931afbd2a51e91ed3e52a5f3ac977bc5ebb50b0`，另见 `TeaNeko-MC-1.5.0.zip.sha1`。客户端 Mod 仅供玩家选装，单独分发，不随资源包或服务端插件安装。

## 升级与回退

1. 为当前版本保留完整回退点。正常停服并确认世界写入完成，备份全部维度、玩家与容器、插件目录、数据库、启动脚本及参数、现用核心和引导、旧资源包与分发配置。核验备份可读性、完整性及可还原性后再替换。
2. 仅将本次 Shadow JAR 放入 `plugins/`。在[现有分发站点](../../deploy/folia/README.md#同机分发资源包)保留旧 ZIP，核验新地址下载内容和 SHA-1，更新 `resource-pack` 与 `resource-pack-sha1`，沿用原包 ID 和可选下载设置。核验[安装页、选装 JAR 和校验值](../../deploy/folia/README.md#选装下载页)可从公网访问。
3. 校验 Folia 26.3 Build 31，按[独立引导](../block-rendering.md#独立引导)将引导 ZIP 解压到服务端根目录。保留原有 JVM 参数、生产环境变量与启动管理方式。引导运行期间锁定构建，避免自动替换服务端。采用 `auto`、固定 4×4 和默认开启的可选通道。
4. 核对连接注入成功、虚拟组合 4×4、插件版本、Core 就绪与指令注册，验证资源包公网下载和旧田显示。玩家使用 Fabric 26.3 按[安装说明](../../client-mod/README.md#给玩家)安装。
5. 若只需停用 Mod 通道，在服务端增加 `-Dteaneko.render.client=false` 并正常重启。引导异常可恢复普通 Folia 入口和 `auto`，保持匹配的资源包。若要整体降级，停服并成套恢复同一回退点的配置、程序和数据。

## 验证

主测试 668 项、独立引导 3 项、客户端 9 项通过。插件描述、入口、生产配置隔离、83 张 16×16 贴图及 70 项共享外观均已核对。开发阶段的[动态合并与回退](../block-rendering-merge-validation.md)、[客户端联机与扩展示例](../client-rendering-validation.md)保留当时开发包的版本与摘要。本次交付使用上表文件。

隔离服使用上表中的插件原件、配套资源包和引导。普通 Folia 入口和独立引导均已验证 Core 就绪。原版与 Fabric 26.3 图形客户端同时连接 64 块旧田，原版玩家看到 4 个组合，收到 1 条安装建议、0 条 Mod 专用消息。已装玩家接管后看到 1 个本地网格、124 个部件，收到 0 条建议。该账号改用原版重登收到 1 条，改回 Mod 后拒绝资源包或在客户端关闭绘制均为 0 条。原版玩家在此期间一直只有 1 条。

[GitHub Release v1.0.0](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.0.0) 已公开。匿名访问安装页，通过页面下载地址和 GitHub API 分别下载 JAR 与校验文件，客户端共 82,985 字节，SHA-256 与上表一致。另用带传送夹具的副本验证往返下界不重复提醒。恢复插件原件并在服务端关闭通道后，原版客户端收到 0 条建议，仍看到 4 个组合。资源包外部下载、服内实际显示和其他客户端版本需分别验收。
