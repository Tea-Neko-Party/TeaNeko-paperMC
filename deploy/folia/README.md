# Folia 稳定版启动与更新

> 受保护世界的停服、升级和重启流程见[启动保护与开服前核账](guarded/README.md)。启用保护后只使用该入口，以下通用自动更新脚本不可覆盖它。

项目按 [version.properties](../../version.properties) 中的 Folia 26.3 稳定版 #31 编译和测试。运行目录使用 [start.sh](start.sh) 启动，核心更新逻辑在 [update_folia.py](update_folia.py)。启动时查询 [PaperMC 下载服务](https://docs.papermc.io/misc/downloads-service/)，不会安排定时任务或重启运行中的服务端。

这里的脚本使用普通 Folia 启动。配置同版资源包后，默认启用实体组合。工坊的存储保护与建筑手杖的玩家放置均需要[配套独立引导](../../docs/block-rendering.md#独立引导)。检测到服务器目录内的 `teaneko-storage`、插件数据目录的工坊初始化或绑定凭据，或同级保护目录内的 `state.json` 时，通用脚本在检查更新、替换核心或启动前退出。此时使用[受保护入口](guarded/README.md)，包括离线启动和升级。不得删除保护记录来运行旧程序。

## 安装

在已接受 Minecraft EULA 的 Linux 服务器目录中，保留现有 `eula.txt`、`server.properties`、`jvm_args.txt`、插件配置及世界。以运行服务端的普通用户安装两个脚本，准备 Java 25、Bash、Python 3.11 或更高版本、curl 和 flock。Java 内存参数从 `jvm_args.txt` 读取。

```bash
chmod 700 start.sh
chmod 600 update_folia.py
./start.sh --check
./start.sh --update-only
./start.sh
```

安装前按[发布前核对](../../docs/development.md#发布前核对)验明插件、引导、资源包与客户端版本。把已验证的 [Shadow JAR](../../README.md#构建与部署) 放到 `plugins/`，每个插件只保留一个可加载版本。`deployPlugin` 只复制新文件。从 r3 升级须先停服、备份并核验，再将 `plugins/` 和 `plugins/update/` 下的旧版及待替换包移到加载目录之外。不得同时留下 `TeaNeko-MC-1.8.0.jar` 和 `TeaNeko-MC-1.9.0.jar`。需要跨版本连接时可参考 [ViaVersion 5.13.2](https://github.com/ViaVersion/ViaVersion/releases/tag/5.13.2) 和 [ViaBackwards 5.13.2](https://github.com/ViaVersion/ViaBackwards/releases/tag/5.13.2)。

TeaNekoMC 默认使用 `prod`。在插件数据目录配置数据库，或在启动前将 `TEANEKO_ENV_FILE` 指向受信任的私有 Bash 文件，在其中用 `export` 设置下列环境变量。私有目录和文件权限分别设为 `0700`、`0600`。不要把实例配置放入仓库。

- `TEANEKO_MC_DATABASE_URL`
- `TEANEKO_MC_DATABASE_USERNAME`
- `TEANEKO_MC_DATABASE_PASSWORD`

## 日常操作

| 命令 | 行为 |
|---|---|
| `./start.sh` | 启动前检查稳定版，必要时更新，再用原 JVM 参数启动 Folia。 |
| `./start.sh --check` | 查询可用版本，不下载核心、不启动服务端。 |
| `./start.sh --update-only` | 安装或校验核心和对应的 Mojang 缓存，然后退出。 |
| `./start.sh --offline` | 跳过在线版本查询，验证本地稳定版记录并启动。游戏认证和插件仍可使用网络。 |

运行期间由 `flock` 保护同一目录，维护操作前请从控制台正常执行 `stop` 并等待进程退出。不要绕过 `start.sh` 在运行中的目录单独执行更新程序。

- 只在 26.3 和 26.4 系列中按数字顺序选取最高的正式游戏版本及最高 `STABLE` 构建号。忽略预览版和其他版本线，拒绝自动降级。26.4 系列发布稳定版后，下次正常启动即可更新。构建项目的 API 目标仍需在开发环境单独升级和验证。
- 更新前核对 Folia 文件名、大小、SHA-256、内嵌游戏版本、Java 要求，以及 Mojang 核心的来源和 SHA-256。文件先下载至同一文件系统的临时目录，校验成功后替换。已验证的版本记录位于 `.folia-stable.json`。
- 查询或下载失败时，正常启动仅允许继续使用与本地校验记录匹配的核心。检查和仅更新模式会返回非零退出码。没有可信本地版本时，先恢复网络或备份。
- 每次替换核心前保留上一版 `folia.jar.bak`，原有校验记录匹配时一并保留 `.folia-stable.json.bak`。跨版本更新前另行备份世界、数据库、插件及配置。回退前先停服，使用同一版本的核心、校验记录和数据备份，再用离线模式启动。避免用旧核心直接打开已被新版写入的世界。
- 脚本不更新插件，不更改种子，不移动或删除世界。更新插件时按目标版本单独核对兼容性并停服替换。

## r3 的育种配置

配套规则为 [`MC-1.9.0-diversity-35`](../../docs/breeding-rules.md)，共 35 种作物。停服前核对已有 `plugins/TeaNekoMC/breeding/hybrid.json`，将定制项与新文件逐项比较。完成同点备份及恢复核验后，再把最终规则与插件、完整引导和资源包一起安装。外置文件只放在插件数据目录。旧版 29 种规则与本版物品登记不匹配。

启动后执行 `/hybrid status` 和 `/hybrid check`，核对数据版本、代次及[发布摘要](../../docs/changelog/MC-1.9.0.md#升级与核验)。定制规则应与本次核验过的本地输入比对。原版玩家可选下载同版资源包，客户端 Mod 由独立仓库分发。

## 同机分发资源包

> 虚拟展示仍锁定 Folia 26.3 Build 31。本批构建的独立引导为 `TeaNeko-FoliaBootstrap-26.3-31-MC-1.14.0.zip`。停服后按同批校验值更新引导、插件和资源包，保留 `bootstrap/TeaNeko-FoliaBootstrap.jar` 和 `bootstrap/lib/` 的路径。启用工坊时只能使用[受保护入口](guarded/README.md)。不得自动更新核心或用普通入口启动受保护的存档。客户端可选装 [Fabric Mod](../../client-mod/README.md)。
>
> [MC-1.4.0](../../docs/changelog/MC-1.4.0.md#升级与回退) 会更新田块与种子存档。正常停服后，先备份并验证全部世界、玩家与容器、插件目录、数据库、旧插件和分发配置。备份未通过校验时保留旧版。重新开启旧程序前须恢复同一时间点的完整数据。

> 从 MC-1.2.0 升级到 [MC-1.3.0](../../docs/changelog/MC-1.3.0.md#升级与回退) 会迁移旧田。下列停服备份和回退步骤还须包括全部世界和 `plugins/TeaNekoMC/` 数据目录。

可用独立的静态站点分发[客户端资源包](../../resourcepack/README.md#客户端验证与发布)。只提供指定 ZIP 的下载，避免暴露服务器目录、日志或配置。

1. 正常停服，完成同一停写点的备份、隔离还原和核账。使用同一批 Shadow JAR、完整独立引导、育种规则、资源包 ZIP 和 `.zip.sha1`。只把资源包 ZIP 放入下载目录，每个版本使用独立地址。
2. 保留旧地址供回退。更新站点后从外部实际下载新文件，比对 ZIP 内容和 SHA-1，通过后再切换游戏配置。
3. 保持停服。按[启动保护手册](guarded/README.md)核准升级，同步更换插件、引导和依赖。将完整下载地址和 SHA-1 写入 `resource-pack` 和 `resource-pack-sha1`，保留 `resource-pack-id` 和 `require-resource-pack=false`。
4. 从受保护入口启动，核对本轮 `ready`、`/teaneko`、Core、工坊、[方块渲染](../../docs/block-rendering.md#部署和回退)与资源包。分别验证原版接包和配套 Mod 免收可选包。遇到异常先隔离并保全现场，按手册核账后成套恢复。

### 选装下载页

客户端由[独立公开仓库](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render)的 GitHub Releases 分发。每个发布页都有中文安装说明、JAR 和 SHA-256。[玩家安装表](../../client-mod/README.md#给玩家)列出配套 Fabric API。资源包按上节独立分发。客户端仓库只分发选装 Mod、校验文件和安装说明。

下表对应 [MC-1.14.0](../../docs/changelog/MC-1.14.0.md)。插件内置的 [config.yml](../../src/main/resources/config.yml) 仍指向 1.6.0 和 1.6.0-beta.1。请在外置配置中分别设置 `render.clients.777` 和 `render.clients.776` 的 `install-url` 与 `download-url`，分别使用下表的安装页和 JAR 直链。保留其余设置，重启后生效。

| 客户端 | 协议号 | 安装指南 | 下载文件 |
| --- | --- | --- | --- |
| 26.3 | 777 | [1.8.0 稳定版](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.8.0) | [JAR](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.8.0/TeaNeko-Render-26.3-1.8.0.jar) · [SHA-256](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.8.0/TeaNeko-Render-26.3-1.8.0.jar.sha256) |
| 26.2 | 776 | [1.8.0-beta.1 预发布](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.8.0-beta.1) | [JAR](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.8.0-beta.1/TeaNeko-Render-26.2-1.8.0-beta.1.jar) · [SHA-256](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.8.0-beta.1/TeaNeko-Render-26.2-1.8.0-beta.1.jar.sha256) |

虚拟展示和可选通道开启时，客户端首次加载世界后收到一次私聊推荐。已登记绘制通道的客户端或没有匹配版本的连接不收到提示。跨版本连接可通过 [ViaVersion API](https://github.com/ViaVersion/ViaVersion/wiki/Basic-API-usage) 读取原始协议，未装时读取 Folia 看到的协议。如果只有前置代理进行协议转换，后端可能只看到转换后的版本。

在 `plugins/TeaNekoMC/config.yml` 里按[内置配置](../../src/main/resources/config.yml)的 `render.clients.<协议号>` 覆盖需要调整的字段，正常重启后生效。

- `version` 用于显示游戏版本，`preview: true` 标注测试版。`install-url` 留空关闭该版本的提示，`download-url` 留空仅显示指南。地址须为不带登录信息的公开 HTTP 或 HTTPS 链接。无效地址只停用对应版本。
- 缺少新字段的旧配置继承内置值，无需替换整个文件。旧的 `render.install-url` 和 `render.download-url` 只覆盖 26.3 未单独配置的链接。旧安装页显式留空仍关闭全服推荐，旧直链显式留空仍对全服隐藏下载按钮。
- 开服前用未登录的浏览器打开两个发布页，核对 JAR 与校验文件。再用两版原版客户端分别检查指南、文件名和悬停说明，换世界不应重复提示。

## 后台控制台与日志

在服务端目录运行 `tail -F logs/latest.log` 可跟踪最新日志。若使用终端复用器，请以运行服务端的用户连接已有会话。停止服务时在原控制台输入 `stop` 并等待进程退出。启用[启动保护](guarded/README.md)时还要先登记本轮计划，重启前核账。

## 脚本测试

在项目根目录运行以下命令。测试使用临时目录和模拟发布信息，不连接服务器。

```bash
python3 -B -m unittest discover -s deploy/folia -p 'test_*.py' -v
```
