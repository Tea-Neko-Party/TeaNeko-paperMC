# 一次声明两种外观

两个示例在独立目录中分别构建，均已用[同一份客户端 JAR](../../client-rendering-validation.md#第六批-扩展验收与回退)复核。示例源码在文档目录，不参与正常构建，不注册物品或指令。试用时只需将选中的 Java 文件放进 `src/main/java/org/zexnocs/teaneko/mc/feature/example/`。实际扩展请换用自己的包名和命名空间。

## 只加一个提供器类

[GaugeBlock.java](GaugeBlock.java) 同时实现 `IFoliaBlockDefinition` 和 [IFoliaBlockViewProvider](../../../src/main/java/org/zexnocs/teaneko/mc/core/block/api/IFoliaBlockViewProvider.java)。它用草方块作载体，借用已有的田面与小麦阶段模型。初始只有底座，右键轮换低档、高档和无上层。这里的小麦只表示读数，不产生作物或掉落。

- `key()` 返回实物类型 `example:gauge`。也可用单独的提供器 Bean 指向已有定义。一个实物类型只能对应一个显式提供器。
- `view` 从该实例已写入的状态生成一份 `FoliaBlockView`。上层属于该实例时可沿用其 UUID。可独立换株时要使用植株自己的身份。返回 `null` 撤销外观。
- `onInteract` 在所属 Region 写入 `example:level` 后调用一次 `blocks.refreshView(block, instance)`。登记和区块恢复由平台调用提供器。移除时只清理对应实例的档位，平台负责撤下外观。
- 复用已有外观键时无需再次声明模型或添加资源。已有育种代码通过场景提交的快照也会自动供两端使用。

## 只加一个静态声明类和一张贴图

[MarkerBlock.java](MarkerBlock.java) 在具体定义上标注 `@FoliaViewModel(value = "example:marker", lift = 1)`。放入 `resourcepack/assets/example/textures/item/marker.png`，可直接复制这张 [16×16 样例图](../../../resourcepack/assets/teaneko/textures/item/icons/matcha_kitten.png)。`example:plot_marker` 是实物类型，`example:marker` 是外观键。

没有显式提供器且只有一个默认朝向的静态基础模型时，实物登记、恢复和移除都由平台自动绑定。多个朝向、部件或阶段需要用提供器选择当前状态。其他模型声明见[世界展示模型](../../../resourcepack/README.md#世界展示模型)。

## 试放与核对

在隔离工作副本中执行 `.\gradlew.bat processResources resourcePack shadowJar`。复制新插件和配套资源包，核对 ZIP 的 SHA-1，按[混合联机说明](../../../client-mod/README.md#给服主)启动。两个示例均为程序登记。以下片段供已经校验权限、处于目标 Region 的调用方使用，`block` 是空闲的草方块，`blocks` 是注入的 [FoliaBlockService](../../../src/main/java/org/zexnocs/teaneko/mc/core/block/FoliaBlockService.java)。

```java
// 动态示例使用 gauge。只安装静态示例时将此处改为 plot_marker。
var type = new NamespacedKey("example", "gauge");
var placed = blocks.attach(block, type, null);
```

两人先看同一处，交替操作并重新登录。核对后在该位置所属 Region 解除试放身份。若操作跨回调，按不可变位置重新取得方块并复核仍为本次实例。

```java
if (blocks.find(block).filter(placed::equals).isPresent()) {
    blocks.detach(block, FoliaBlockRemoval.PROGRAMMATIC);
}
```

登记和解除都不替调用方改变原版载体。测试结束先解除示例实物，再移出新增文件并重新构建。原版组合物品和 Mod 目录都由同一次校验生成，无需编辑生成结果、客户端代码或单独的登记表。
