# Folia 稳定版启动与更新

项目按 [version.properties](../../version.properties) 中的 Folia 26.3 稳定版 #31 编译和测试。运行目录使用 [start.sh](start.sh) 启动，核心更新逻辑在 [update_folia.py](update_folia.py)。启动时查询 [PaperMC 下载服务](https://docs.papermc.io/misc/downloads-service/)，不会安排定时任务或重启运行中的服务端。

这里的脚本使用普通 Folia 启动。配置同版资源包后，默认启用实体组合。要让世界中不再常驻这些展示实体，按[独立引导说明](../../docs/block-rendering.md#独立引导)使用锁定构建的启动入口，保留原脚本用于回退。切换前正常停服，不要让自动更新替换引导所需的构建。

## 安装

在已接受 Minecraft EULA 的 Linux 服务器目录中，保留现有 `eula.txt`、`server.properties`、`jvm_args.txt`、插件配置及世界。以运行服务端的普通用户安装两个脚本，准备 Java 25、Bash、Python 3.11 或更高版本、curl 和 flock。Java 内存参数从 `jvm_args.txt` 读取。

```bash
chmod 700 start.sh
chmod 600 update_folia.py
./start.sh --check
./start.sh --update-only
./start.sh
```

把已验证的 [Shadow JAR](../../README.md#构建与部署) 放到 `plugins/`，每个插件只保留一个可加载版本。需要支持 26.4 客户端时，本次验证使用 [ViaVersion 5.13.2](https://github.com/ViaVersion/ViaVersion/releases/tag/5.13.2) 和 [ViaBackwards 5.13.2](https://github.com/ViaVersion/ViaBackwards/releases/tag/5.13.2)。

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

## 同机分发资源包

> [MC-1.6.0](../../docs/changelog/MC-1.6.0.md#升级与回退) 的虚拟展示沿用锁定 Folia 26.3 Build 31 的独立引导。需停用原脚本的自动更新并保留普通入口供回退。只有客户端需要安装可选的 [Fabric Mod](../../client-mod/README.md)。
>
> [MC-1.4.0](../../docs/changelog/MC-1.4.0.md#升级与回退) 会更新田块与种子存档。正常停服后，先备份并验证全部世界、玩家与容器、插件目录、数据库、旧插件和分发配置。备份未通过校验时保留旧版。重新开启旧程序前须恢复同一时间点的完整数据。

> 从 MC-1.2.0 升级到 [MC-1.3.0](../../docs/changelog/MC-1.3.0.md#升级与回退) 会迁移旧田。下列停服备份和回退步骤还须包括全部世界和 `plugins/TeaNekoMC/` 数据目录。

可用独立的静态站点分发[客户端资源包](../../resourcepack/README.md#客户端验证与发布)。只提供指定 ZIP 的下载，避免暴露服务器目录、日志或配置。

1. 先验证停服备份，再从同一次构建取出 Shadow JAR、ZIP 和 `.zip.sha1`。只把资源包 ZIP 放入下载目录，每个版本使用独立地址。
2. 保留旧地址供回退。更新站点后从外部实际下载新文件，比对 ZIP 内容和 SHA-1，通过后再切换游戏配置。
3. 确认已备份旧 JAR 和 `server.properties`，保持停服。替换插件，将完整下载地址和 SHA-1 写入 `resource-pack`、`resource-pack-sha1`，同一资源包沿用 `resource-pack-id`。保持 `require-resource-pack=false`，玩家可以拒绝下载。
4. 启动后用 `/teaneko` 核对版本和 Core 就绪状态，检查日志中已启用预期的[方块渲染模式](../../docs/block-rendering.md#部署和回退)。客户端将服务器资源包设为「提示」或「启用」后重新连接，按[猫猫抹茶的验证步骤](../../resourcepack/README.md#猫猫抹茶)查看图标。回退时正常停服，成套恢复数据备份、旧插件和下载配置。

### 选装下载页

客户端由[独立公开仓库](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render)的 [GitHub Releases](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/tag/v1.0.0) 分发。发布页包含简体中文安装步骤，Assets 中有[客户端 JAR](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.0.0/TeaNeko-Render-26.3-1.0.0.jar) 和 [SHA-256](https://github.com/Tea-Neko-Party/TeaNeko-MC-Render/releases/download/v1.0.0/TeaNeko-Render-26.3-1.0.0.jar.sha256)。游戏服务器只沿用原来的资源包分发配置。不要将服务端插件、引导或私有代码复制到公开仓库。

安装建议使用 `plugins/TeaNekoMC/config.yml` 中的 `render.install-url` 和 `render.download-url`，分别用于打开指南和下载 JAR。未填写此项的旧配置继承内置地址，已有配置无需整体覆盖。安装页留空关闭推荐，直链留空仅显示指南。更换地址后正常重启即可。地址会发给玩家，必须是公开的 HTTP 或 HTTPS 网页，不能包含凭据。无效地址会停用提示并记录原因。可选通道关闭时也不发送提示。

开服前用未登录的浏览器访问安装页，确认 JAR 与校验文件可下载，内容和[发布记录](../../docs/changelog/MC-1.5.0.md#构建产物)一致。首次登录后，原版玩家应只收到一次可点击的推荐，已装玩家不收到提示。

## 后台控制台与日志

在服务端目录运行 `tail -F logs/latest.log` 可跟踪最新日志。若使用终端复用器，请以运行服务端的用户连接已有会话。停止服务时在原控制台输入 `stop` 并等待进程退出。启用[启动保护](guarded/README.md)时还要先登记本轮计划，重启前核账。

## 脚本测试

在项目根目录运行以下命令。测试使用临时目录和模拟发布信息，不连接服务器。

```bash
python3 -B -m unittest discover -s deploy/folia -p 'test_*.py' -v
```
