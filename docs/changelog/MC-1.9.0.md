# TeaNeko MC 1.9.0

[服务端与资源包](https://github.com/Tea-Neko-Party/TeaNeko-paperMC/releases/tag/MC-1.9.0) · [可选客户端](../../client-mod/README.md) · [本地验收记录](../review/MC-1.9.0/README.md)

## 玩法

- 新增六种木类作物，支持多目标杂交和快速还田。详见[田间杂交](../crop-breeding.md)。
- 新增建造手杖、碾磨机、提取机和回收机。回收种袋和收成可换取芽珀。详见[工坊入门](../workshop-quickstart.md)。
- 配套 Render 支持巨型箱子菜单、物品检索和同窗选择原料。原版客户端可继续使用服务器资源包。

## 升级与核验

1. 保持 Java 25、Folia 26.3 Build 31 和受保护入口。比对发布附件的 `SHA256SUMS.txt`，检查外置育种规则有无定制。
2. 按[启动保护手册](../../deploy/folia/guarded/README.md)登记计划、正常排空并停服。同点备份全部世界、玩家、容器、数据库、插件数据、守卫状态、运行件、配置和分发文件。隔离还原、核账通过后再切换。
3. 仅将 `TeaNeko-MC-1.9.0.jar` 放入插件加载目录，移出旧件，成套更新独立引导和资源包。验证新地址可下载并核对 SHA-1 `106427caf99a06b7e1cd59d39c397cc571ee73cf`，保留原包 ID 和可选设置。
4. 将标准 29 种外置规则升级至 [hybrid.json](https://github.com/Tea-Neko-Party/TeaNeko-paperMC/releases/download/MC-1.9.0/hybrid.json)。定制规则须先合并验证。标准版为 `MC-1.9.0-diversity-35`，SHA-256 为 `c638f4031f1607c99de66e6613054bd43c3504b99e9e8d1dd25f2523cc480100`。
5. 依照[部署说明](../../deploy/folia/README.md)覆盖旧版推荐链接，26.3 使用 Render 1.3.0，26.2 使用 1.3.0-beta.1。启动后核对本轮守卫就绪、工坊恢复、`/teaneko`、`/hybrid status` 和 `/hybrid check`，确认 35 种与规则摘要后开放。

异常时保持隔离并保全现场，先核清未决操作。需要回退时按手册整套恢复同一停写点，禁止单独换回旧写入程序。
