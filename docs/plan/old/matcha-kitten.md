# 猫猫抹茶模型验证

2026/12/23 已完成。交付一个可在服务器验证的原创模型物品、插件 JAR 与匹配的客户端资源包。浏览器保持只读，未添加配方、消耗效果或额外指令。

1. 在独立业务包注册[猫猫抹茶](../../../src/main/java/org/zexnocs/teaneko/mc/feature/modeltest/MatchaKittenItem.java)，分类图标与物品共用模型。按补充要求采用 [16×16 透明 PNG](../../../resourcepack/assets/teaneko/textures/item/icons/matcha_kitten.png)。
2. 物品、浏览器和生成器定向测试共 24 项通过。使用 Java 25 执行 `compileJava test processResources resourcePack shadowJar --rerun-tasks`，65 个测试集共 439 项全部通过。
3. 核对发布 JAR 中的样品类、插件入口、6 条指令、权限与开发配置隔离。核对资源包格式、物品入口和模型 JSON，解码 ZIP 中的贴图确认尺寸为 16×16、大小为 612 字节，内容与源文件一致。ZIP 的 SHA-1 与生成的摘要一致。

未部署或启动服务器。实际客户端还需按[验证步骤](../../../resourcepack/README.md#猫猫抹茶)检查[物品浏览器](../../menu.md#物品浏览器)与手持显示。
