# 育种田幼苗的品系贴图

2026/12/23 发布修复版。接续[育种田](breeding-field.md)，使用现有[六种品系外观](../../../resourcepack/README.md#作物与形态)。文件校验值见 [MC-1.3.0 修复版](../../changelog/MC-1.3.0.md#构建产物)。

> 当前种下去种子后只是显示的MC中的草这个物品，并没有其稻草的材质。修复这个问题

## 修复与验证

1. 修复前在 [CropVisualsTest](../../../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropVisualsTest.java) 复现小麦幼苗没有设置卷叶模型。原逻辑在成熟前一律使用 `SHORT_GRASS`。
2. [CropVisuals](../../../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropVisuals.java) 在出苗时就按品系选取模型。展示物品仅携带外观，成熟后沿用同一形态和展示实体。收种时仍按原有机制生成带品系的种苗。
3. 育种模块 48 项通过。覆盖三种作物各两种形态的播种与模拟区块重载、自然出苗后的双尾麦形态、半高和全高切换、穗尖摆动及收种清理。复用了原生注册表夹具，使成熟音效测试可独立运行。
4. Java 25、Folia 26.3 #31 的 API，执行 `gradlew.bat --offline compileJava test processResources resourcePack shadowJar --rerun-tasks --console=plain`。73 个套件 528 项全部通过，无跳过。发布包与首发包逐项对比只有田间显示类变化。六个物品定义、模型和 16×16 PNG 均匹配，资源包 SHA-1 未变。

## 实机待验

在图形客户端启用配套资源包，在育种田种下普通小麦种子与蒲公英。检查两株幼苗立即可辨，重载区块后外观不变。再观察相邻空田的双尾麦出苗、长大和摆动。
