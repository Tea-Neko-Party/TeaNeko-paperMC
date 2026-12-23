# 育种田菜单与土面换装

2026/12/23 开始，2026/12/24 完成本地开发和验证。接续[育种田](breeding-field.md)和[分阶段生长](crop-growth.md)。保留原存档、播种、遗传、收获、计时与权限规则。

> 当前育种田的内容过于丑，可否换一个？
>
> 菜单和土面都换，沿用猫猫科技风

## 实现

1. [田间观察页](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropInspection.java)的左页按实际方位摆放邻株，右页显示接粉、收成与亲本记录。种子数量角标显示保底数量，预览不会抽取收成。清苗与恢复耕地沿用原有的左键、距离与身份校验。
2. [子代预测](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropPrediction.java)最多直列三种子代，更多物种走分页。点种子袋查看四个位点的两列机会，再返回观察页。导航沿用本次打开的田间快照。
3. [手册外观](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropJournal.java)使用青釉、深木和铜件。打开时在玩家实体域读取服务端资源包回执，未确认加载时使用原版图标。无操作的边框不显示提示。见[手册示意与操作](../../crop-breeding.md#看苗和留种)。
4. [育种田土面](../../../resourcepack/README.md#作物与形态)沿用 `teaneko:crops/breeding_field` 和原有的一个展示实体。图集给出田垄、肥粒、木沿、角扣和青釉猫爪牌。普通耕地、作物、作物架和种子袋资源保留。见[空田、卷尾和木架预览](../../images/field-journal-bed.png)。

## 本地验收

Java 25、Folia 26.3 稳定版 #31。育种与构建相关的 85 项定向测试通过。执行 `gradlew.bat --offline compileJava test processResources resourcePack shadowJar --rerun-tasks --console=plain`，73 个套件共 555 项通过，无失败或跳过。

- [田间交互测试](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/BreedingFieldTest.java)覆盖一至三种子代的布局、详情与返回、保底收种、资源包回执、装饰条、搭架、清苗和恢复耕地。原有田间与物品测试一并通过。
- 636 个项目类逐一与编译目录核对。与已发布包相比，改动限于育种模块的菜单、入口及教程。插件入口、自动生成的十条指令和权限不变，未包含开发配置。
- ZIP 共 238 个文件。79 张 PNG 均为 16×16。保留原有全部路径，替换土面模型与图集，新增 18 组菜单图标及 JSON。图标声明、物品定义、模型、贴图路径完全对应。土面有 20 个部件、76 个面，模型高度范围为 15.01 至 15.94，贴图坐标均在 0 至 16 内。

本次沿用 MC-1.3.1 版本号，仅本地构建。[发布包](../../changelog/MC-1.3.1.md#构建产物)的校验值仍保留。下表保留本地验证时的摘要。部署时请使用 [MC-1.3.2 的成套文件](../../changelog/MC-1.3.2.md#构建产物)。

| 本地文件 | 校验值 |
| --- | --- |
| `build/libs/TeaNeko-MC-1.3.1.jar` | SHA-256 `76422f996bccd68d8c8eadc349c252d89374d3518acfb749f36143f026894829` |
| `build/resourcepack/TeaNeko-MC-1.3.1.zip` | SHA-1 `f07addc70f0a0098a700a294b046bbb64715bb50` |

## 图形客户端待验

- 接受服务端下发的本次资源包，查看已有田和新田的连续边沿、猫爪牌、近距离斜视下的田垄，以及与幼苗、成熟植株、木架的衔接。离线预览仅模拟底座与光照。
- 空手潜行右键，核对邻株方向、种袋角标和提示可读性，点种子袋查看预测后返回。拒绝资源包再查看原版图标和按钮。仅手动启用本地 ZIP 可能收不到服务端资源包加载回执。
