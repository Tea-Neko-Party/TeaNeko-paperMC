# 潜力突破后的增点与回落

2026/12/25，MC-1.6.0 开发版，已完成并归档。按用户要求先[交付菜单](menu-number-overlay.md)，再接入[已采用的幅度](../../schema/old/traits/crop-breakthrough-points.md)。独立菜单交付包保留原数值。只调整首批作物突破后的增点和回落，不改变普通遗传、潜力判定、五项分配、首破保底、特性受损或存档结构。单架小麦耗时是策划试算，不引入筛苗策略或新道具。

| 阶段 | 验收内容 | 状态 |
| --- | --- | --- |
| 1 | [实际选育](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropTraits.java)按新潜力抽一次幅度，直接与转入分支一致 | 通过。先运行新用例，旧结算有 8 项失败。按统一分母和单次抽签接入后，52 项定向测试通过。 |
| 2 | 核对 21 级分布、选项、上下限、最终杂草风险、出生记录与先前规则 | 通过。209 项育种和架构定向测试，分布与策划对照见下文。 |
| 3 | 全量构建、产物校验、隔离服验证与[策划归档](../../schema/README.md#开发器归档规则) | 通过。811 项主测试和 3 项引导测试通过，隔离服验证有包、无包和重启恢复。 |

## 边界

[选育入口](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropSelection.java)已先判越界和突破。成功后才按新潜力追加一次变化。普通微调至多加 4 点，新潜力至少开放 5 点，三项都可选。单项增点按新上限截断，三项回落共用一次幅度，各自最低 1 点。只依据结算后的生长和产量判草。保留接粉面板的普通微调分布，不把突破附加变化计为普通微调。

## 自动化与离线复核

- [遗传测试](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropInheritanceTest.java)逐级核对两种方向的三个门槛，以及满槽、锁变、抽到互斥项、无强化项和受损无候选时的回退。实抽以千分率乘以整级进度，分母为 1,000 × 20³。一次幅度只抽一张签，升到 2 级时回落 4 点的条件概率仍有八百万分之一。
- [真实选育入口测试](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropGenesTest.java)核对三种作物、等级上限、基准和双亲、田块和种子读写。11 → 12 级普通微调后为 99 / 98 / 101 时，按实际增点方向验证生长至少再加 2 或产量至少再加 3 才有风险。抗性单独越界仍安全。
- 单独加载 Shadow JAR，使用原作物注册表对 `CropTraits.draw` 做 405,222 次确定性调用。逐级查找各幅度边界，逐个覆盖 400 个五项分配区间和三种增点目标。与[42 行条件分布](../../schema/old/traits/crop-breakthrough-points.md#每一级的幅度分布)、[21 行保种与净苗满槽分布及 5 组十二级案例](../../schema/old/traits/crop-breakthrough-points.md#每次突破的实际概率)完全相符。作为回归，另对照 294,058 组四项遗传及反向配对、210 项受损结果和 6 组同名分蘖。
- Java 25，Folia 26.3 稳定构建 31，离线强制执行 `compileJava test processResources resourcePack shadowJar foliaBootstrap --rerun-tasks`。主测试含 206 项育种测试。两组均无失败、错误或跳过。核对插件入口、`plugin.yml`、94 个育种类、语言文件、开发配置隔离和内置摘要。135 张 PNG 均为 16×16，3,000 个菜单数字组合再验通过。资源包与先交付的菜单版逐字节一致，SHA-1 为 `ab403dd5e8e2c46138449038f9ea6242c32cac37`。

## 隔离服实测

本机回环地址，Folia 26.3、服务端 Mixin 引导、内存 H2 和原版 26.3 图形客户端。未安装客户端渲染 Mod。分别接受和拒绝资源包复核 11 块旧田、22 项特性及作物架上的杂交蒲公英。[属性图鉴第 5 页](../../images/breakthrough-potential.png)已说明新幅度，全书仍为 30 页，每页至多 14 行。

以下三粒种子由同一交付 JAR 的 `CropBreeding.detect` 在离线环境定向抽取，以 `CropData.seed` 的序列化结果带入隔离服。开启资源包实际播种，在菜单读取每项数字。正常停服重启后拒绝资源包，以原版图标和文字核对三项。两次结果一致。

| 样本 | 潜力 | 普通微调后 | 突破变化 | 实机播种与重启结果 |
| --- | --- | --- | --- | --- |
| 小麦 | 11 → 12 | 100 / 99 / 104 | 抗性再加 4 | 100 / 99 / 108 |
| 双尾麦 | 1 → 2 | 14 / 9 / 7 | 生长加 4，封顶 15 | 15 / 9 / 7 |
| 蒲公英 | 2 → 3 | 2 / 17 / 9 | 三项同减 3，最低 1 | 1 / 14 / 6 |

实机核对显示与读档，概率为离线验证。没有在正式服抽样，未模拟玩家长期耗时，也没有部署。既有植株和种子不重算。若服主覆盖了 `guide.teaneko.potential.body`，需自行合并[新版图鉴文案](../../../src/main/resources/i18n/zh_cn/breeding-guide.json)。两个开发包同为 MC-1.6.0，仅后构建的插件包含新突破规则。逐项比对 JAR，仅 `CropTraits.class` 和 `i18n/zh_cn/breeding-guide.json` 的内容不同。

| 本轮构建 | 插件 SHA-256 |
| --- | --- |
| 菜单与原突破规则 | `870b2c6fe71aac7dbf12456a5732743da39d085c1773ae7ac6b70f7f17e92e7f` |
| 菜单与新突破规则 | `a25bfe2162b7fcd8a4a608c734f707ed9656afd220a5e7f525a82204bc3ebc6d` |
