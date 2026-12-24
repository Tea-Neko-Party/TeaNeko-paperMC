# 育种已定规则接入

2026/12/25 完成开发与隔离服验收。依据[策划目录](../../schema/README.md)和[讨论进度](../../schema/breeding-topics.md)核对开发版 MC-1.6.0。保留已发布物种范围和旧品系，开发验证与上线分开。此处保留七批验收时的结果，后续[分级受损与最新构建验证](breeding-trait-loss.md)另记。

| 批次 | 范围 | 状态与证据 |
| --- | --- | --- |
| 1 | [特性范围](../../schema/old/traits/crop-trait-bindings.md)、[特性表](../../schema/old/traits/crop-traits.md)、有效名单、旧种与外观 | 153 项定向测试通过。[装配与旧种](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropTraitRulesTest.java)覆盖代理、排除、顺序、池回退和冲突。 |
| 2 | [两槽遗传](../../schema/old/traits/crop-trait-inheritance.md)、[公共池](../../schema/old/traits/crop-common-traits.md)、生长、拔草和收获 | 166 项定向测试通过。[效果与存档](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropTraitEffectsTest.java)覆盖旧田进度、耐阴、补收、昼夜、互斥和传承。 |
| 3 | [基础率](../../schema/old/traits/crop-tier-rates.md)、[阶差](../../schema/old/traits/crop-tier-gap.md)、[比例与定向加成](../../schema/old/traits/crop-trait-rates.md)、出苗与预览 | 171 项定向测试通过。[扩展配对](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropMutationTest.java)复算四阶基础率、9.7716% 与 18.5661%、同分、亲和、移除专属及加权。 |
| 4 | [40 项单方遗传率](../../schema/old/traits/crop-inheritance-rates.md)、逐分支概率和图鉴显示 | 177 项定向测试通过。[逐项入选与分支竞争](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropInheritanceTest.java)核对四项争两槽为 56.85%、早熟与晚熟留下概率为 20.25% 与 55.25%，实际图鉴显示分项入选率。 |
| 5 | [同名升降级](../../schema/old/traits/crop-trait-levels.md)、传承保级和每代最多升一级 | 190 项定向测试通过。[逐档票值](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropInheritanceTest.java)核对六种同名等级及反向配对、单方和双方保护下限、强化候选与增点回退。[二级上限](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropMutationTest.java)核对超出上限的概率并入二级。 |
| 6 | [突破五项变化](../../schema/old/traits/crop-breakthrough-effects.md)及预览 | 194 项定向测试通过。遍历每级全部 400 个等宽区间，核对 21 级的增点、强化、新增、回落、特性损失及外观预测。另测灵性与冒进同时生效的极端组合。 |
| 7 | [绘画师原图](../../schema/crop-art.md)、语言与面板、图鉴、存档回归、构建及隔离服验证 | 下文所列构建、离线复算、原版客户端交互和旧田恢复全部通过。 |

## 范围与依据

本次核对[已归档规则](../../schema/old/traits/README.md)。小麦、蒲公英和双尾麦的物种身份、原版材料入口及产物不变。只有 19 项公共特性和 3 项已开放物种的专属特性可见。本批未开放新作物、机器、血统表、区域数量限制、筛苗、救草工具，也未采用另留 3% 的分配提案。分级受损在本批结束后确认，见[补充记录](breeding-trait-loss.md)。未启用的物种仅用于测试扩展。

2026/12/25 与策划核对。旧田保留本轮已存时长和进度，其他计算立即停用已排除的项。突变总额 30% 按吻合度优先，同分按原始机会比例分配，最后应用升阶的阶差补正。注册、回退和旧种处理见[作物 ESC](../../crop-esc.md#特性范围与旧种)。

## 构建和离线验证

- Java 25，离线使用 Folia 26.3 稳定构建 31 的本机依赖。强制重新执行 `compileJava test processResources resourcePack shadowJar foliaBootstrap --rerun-tasks`。主测试 770 项，其中育种 180 项。独立服务端引导另有 3 项，均无失败、错误或跳过。前表为各批完成时的累计定向测试数。
- Shadow JAR 内的入口、`plugin.yml`、版本、Folia 标记和 3 份育种语言文件及样式已核对。育种类与编译输出逐字节一致，不含旧 `CropSpecies$Trait`、开发配置或实验夹具。ZIP 内 135 张 PNG 全部为 16×16。40 个特性图标均能从物品声明追到模型和贴图，[28 张新增图标](../../../resourcepack/assets/teaneko/textures/item/crops/journal)与绘画师交付的原图逐字节一致。
- 使用本轮 JAR 与隔离扩展作物族，按[策划统计范围](../../schema/old/traits/crop-inheritance-rates.md#统计范围)枚举 294,058 组同种、满两槽、四项互不相同的亲本。其中含传承的 58,164 组。每组再交换双亲，核对总概率、互斥和槽位数。40 项的实际均值与无传承组的适用上下界均符合表中精度。此处使用 19 个物种样本，实际只注册首批 3 种。
- 离线等级复算采用[两株分蘖小麦的首破算例](../../schema/old/traits/crop-trait-levels.md#计入突破后每株的实际概率)。潜力 0 级、三维 4 / 5 / 2 的突破机会 24.4%。每种同名组合分别枚举 100 个等级区间和 100 个变化区间，六组结果全部符合表格。1 × 1 到 2 级为 27.44%，到 3 级为 0%。2 × 2 到 3 级为 10.9768%。旧规则整项脱落均为 1.22%，该值已由[分级受损](../../schema/old/traits/crop-trait-loss.md)替代。这些是概率计算，未把图形客户端访问次数计入样本。

## 本机隔离服与客户端

仅使用本机回环、隔离世界副本、内存 H2、插件入口与服务端 Mixin 引导。原版 26.3 图形客户端由外部观察程序操作，未安装玩家渲染 Mod。覆盖收包和拒收两次独立连接，测试种袋由隔离夹具按真实版本 3 格式构造，实际开田、播种、接粉、收获和打开手册均经游戏交互。

| 场景 | 观察结果 |
| --- | --- |
| 旧田升级 | 直接读回区块记录。3 份第 4 版田块重启后均为第 5 版，包含一株带双亲记录的架上苗。原记录长 116、120、284 字节。仅版本号和进度单位发生变化，累计进度精确乘 5，其余字节一致。 |
| [属性图鉴](../../images/traits-guide.png) | 从 `/menu` 进入杂交选育。接收或拒收资源包均为 30 页，每页最多 14 行。22 个特性均显示单方入选率。核对了早熟与晚熟互斥，没有未展开参数或未开放目标。 |
| [特性面板](../../images/traits-panel.png) | 11 株分别带两项，覆盖全部 22 项。接收资源包时逐格核对模型，拒收时逐格核对原版材料和短说明。重启后再次打开核对。 |
| 播种与收获 | 潜力 11、三项各 100 的早熟 3 和饱满 3 小麦，无干扰 78.96 秒，界面向上取整为 79 秒。多收率 56%，两次结籽各 80%。重启后实际收到两粒合堆种子和一份小麦，种袋保留两项原等级。 |
| [作物架恢复](../../images/traits-fallback.png) | 易变 3 和繁花小麦配绒长 3 和少粉蒲公英。每 7 秒检测，空架 49%，出苗后双尾麦占 18.2%，单次检测双尾麦 9.28%，其余两种各 20.86%。该架实际长出一株蒲公英，重启后两种连接读数一致。 |
| 退出与重启 | 客户端观察工具在同进程连续清理两个 Windows 桌面时遇到句柄错误。改为每轮独立启动，两个客户端和两轮隔离服均退出 0。服务端日志确认插件初始化和停用，无错误或停用后调用。隔离服 JAR 与本次构建一致。 |

## 升级与未验证项

按[旧田迁移](../../crop-breeding.md#旧田迁移)在升级前完整备份。早期同版本也可能只有第 4 版田块。回退需要还原对应世界、玩家、插件数据和数据库。资源包与插件必须配套。未测试正式服、外部数据库、可选渲染 Mod、多人长期产量与尚未开放作物的实际育成时间。

三维图标数字另用临时资源包与观察插件做可行性验证，不包含在上面的构建、开发归档和发布范围内。
