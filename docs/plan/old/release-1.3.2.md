# MC-1.3.2 版本交付

2026/12/24 已完成版本更新和源码发布。接续[育种田菜单与土面换装](field-journal.md)。

## 构建与提交

1. 更新版本配置、生成的插件描述、相关类型的实现版本和[发布说明](../../changelog/MC-1.3.2.md)。保留旧版校验记录和已有类型的 `@since`。
2. 在 Java 25 和 Folia 26.3 稳定版 #31 下运行 `gradlew.bat --offline compileJava test processResources resourcePack shadowJar --rerun-tasks --console=plain`。对工作区和从 Git 索引导出的独立副本各执行一次，每次均有 73 个套件、555 项测试通过，零失败、零跳过。
3. 核对了索引中的 815 个文件。两次构建得到的 Shadow JAR、资源包 ZIP 和 `.zip.sha1` 分别逐字节相同。核验摘要见[构建产物](../../changelog/MC-1.3.2.md#构建产物)。本地开发配置、运行目录、打包产物和临时文件均未加入提交。
4. [版本提交 950f7a3](https://github.com/Tea-Neko-Party/TeaNeko-paperMC/commit/950f7a341b916676fc8e0daef5ee21dafb9b131f) 同步源码、构建脚本、测试、资源与项目文档。推送后回读 GitHub 的 `main` 和默认分支，二者均指向该提交。

## 部署与验收

[升级说明](../../changelog/MC-1.3.2.md#升级与验证)列出兼容范围和核验方法。[图形客户端实机检查](field-journal.md#图形客户端待验)单独保留。
