# 随机传送与玩家传送请求

2026/12/23 已完成。新增玩家使用的 `/rtp`、`/tpa <ID>`、`/tpa here <ID>`、`/tpa accept` 和 `/tpa deny`，未变更 Home 数据。用法和配置见[玩家传送](../../player-commands.md#玩家传送)。

1. [执行域服务](../../../src/main/java/org/zexnocs/teaneko/mc/core/execution/FoliaExecutionService.java)按需异步加载目标区块，在所属区域检查地面、净空和边界。[配置文件](../../../src/main/resources/config.yml)默认半径 1000 格，成功后冷却 60 秒。
2. 复用[在线玩家参数处理器](../../../src/main/java/org/zexnocs/teaneko/mc/core/command/completion/handler/OnlinePlayerArgumentTypeHandler.java)，实现双向传送请求、确认与拒绝。请求按登录连接索引，确认时读取目的玩家位置。
3. 指令取消会撤回未执行的任务，传送前复核连接和权限。插件关闭时撤回本轮等待，已交给服务端的操作由服务端管理。

## 验证结果

- Java 25 执行 `compileJava test processResources shadowJar --rerun-tasks`，64 个测试集的 438 项全部通过，无错误、失败或跳过。
- 定向验证覆盖指令扫描、参数与补全、撤权、重连、传送方向、拒绝、过期和重复确认，以及危险落点、世界边界、区块卸载、冷却、指令撤回和关闭后的迟到回执。
- 核对发布 JAR 中的入口、自动生成的 6 条指令、Folia 26.3 声明、传送权限与默认配置，确认不含开发配置。核对传送相关类与构建输出一致。
- 未部署或启动服务端。需另行使用两个客户端验证跨区域及跨世界传送、下界和末地实际落点、未生成区块的等待时间与权限插件配合。
