# 突破受损分级补充

2026/12/25 完成 MC-1.6.0 开发与本机隔离验收，接续[特性与遗传](breeding-traits.md)。策划确认采用[按等级受损](../../schema/old/traits/crop-trait-loss.md)。首破保底、传承保护和整株受损机会不变。本批验收时沿用随机一项加 1 点或三项各减 1 点。后续已按[新幅度](../../schema/old/traits/crop-breakthrough-points.md)完成[接入与复核](breeding-breakthrough-points.md)。

| 批次 | 范围 | 状态 |
| --- | --- | --- |
| 1 | 遗传后的实际等级、保护、等概率选项、降级或脱落、特殊形态预览 | 已完成。继承后的等级分布同时供实际抽取和预览使用。 |
| 2 | 21 级单槽和双槽、六组同名分蘖、构建及隔离服 | 已完成。210 项受损概率与六组分蘖全部通过离线复算。隔离服两种资源包设置验证通过。 |

## 行为与测试

- [继承分布](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropInheritance.java)把特性上限和传承下限计入同名等级。按子代实际等级结算[突破变化](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropTraits.java)。先排除受保护的项，再等概率选一项。被选中的 1、2、3 级整项脱落率依次为 100%、20%、4%，其余只降一级。没有可选项时改为三维回落。
- [遗传测试](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropInheritanceTest.java)覆盖六种双亲分布、临界值、刚升或刚降后的等级、单槽、双槽、传承与全保护。扩展样本另测[两级上限和两项植物专属](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropMutationTest.java)。仅最后一项有效专属完全脱落才失去特殊外观。
- Java 25、Folia 26.3 稳定构建 31。离线强制执行 `compileJava test processResources resourcePack shadowJar foliaBootstrap --rerun-tasks`。主测试 779 项，其中育种 189 项。服务端引导另有 3 项。均无失败、错误或跳过。插件入口、`plugin.yml`、94 个育种类、语言文件、开发配置隔离、内置资源包摘要及 135 张 16×16 PNG 均已核对。

## 离线复算

用本次 Shadow JAR 调用实际抽取和预览，对照[受损分级表](../../schema/old/traits/crop-trait-loss.md#每次突破的实际概率)。按 400 个等宽区间覆盖变化分支，25 个等宽区间覆盖受损程度，并逐一遍历可选项。单槽和双槽各 21 级、每级 5 个结果全部一致。另复核 294,058 组四项遗传和反向配对，其中 58,164 组含传承。

[六组小麦分蘖](../../schema/old/traits/crop-trait-loss.md#从双亲算到子代)各增加 100 档同名等级抽取，共核对 6,000,000 次确定性组合。两株分蘖 3、潜力 11、三维 100 / 99 / 97 的小麦出苗后，突破率为 1.929375%。在已突破到 12 级的子代中，分蘖整项脱落率 0.4588%，卷叶外观保留率 99.5412%。合并普通与突破出苗后，外观预测同样与实抽分布一致。这些数据来自离线枚举。

## 隔离服与升级

两轮均使用本机隔离 Folia、服务端 Mixin 引导、H2 和原版 26.3 图形客户端。分别加载和不加载资源包，检查 11 块田的 22 项特性、作物架杂交蒲公英的重启恢复和 30 页属性图鉴。传承说明在第 14 页占 12 行，全书最多 14 行。两轮客户端与服务端正常退出，日志未见错误或非法执行域调用。

本补充不改变存档版号。再次核对三条旧田记录，符合[第 4 版到第 5 版迁移](../../crop-breeding.md#旧田迁移)。升级前完整备份，回退还原对应存档和数据。未发布到正式服，未测试外部数据库、可选渲染 Mod 或多人长期统计。本批只验证了三维图标数字原型，随后已完成[菜单接入](menu-number-overlay.md)。
