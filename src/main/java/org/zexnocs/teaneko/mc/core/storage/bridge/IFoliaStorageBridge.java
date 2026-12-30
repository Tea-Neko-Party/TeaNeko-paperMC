package org.zexnocs.teaneko.mc.core.storage.bridge;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 插件和 #31 独立引导的同版契约。现场操作仅在拥有域同步调用，后续任务只持有原生快照。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
public interface IFoliaStorageBridge extends IFoliaStorageView {
    /**
     * 只有确实完成全部注入并接管保存链时才发布相应能力。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.14.0
     */
    enum Capability {
        STOP, PLAYER, CHUNK, REGION_FILE, INVENTORY, PLAYER_EXCHANGE, HAND_DEBIT, COUNTED_EXCHANGE, HOPPER_INPUT
    }

    /** @return 当前实际就绪的能力 */
    Set<Capability> capabilities();

    /** @return 不能跨进程复用的本轮身份 */
    UUID run();

    /**
     * @param target 本服 plugins/TeaNekoMC 目录下的 JSON 凭据
     * @param content 核准的完整原文，重复发布只能逐字节一致
     * @throws IOException 路径、已有原文冲突或持久发布失败
     */
    void publishOnce(Path target, byte[] content) throws IOException;

    /**
     * @param drain 同步关闭准入，返回所有已接收写者的实际完成阶段
     * @param approved 赢得超时仲裁后，原版停服续行前的成功通知
     * @param global 将原版停服续行交还 Global 的执行入口
     */
    void register(Supplier<? extends CompletionStage<Void>> drain, Runnable approved,
                  Function<Runnable, CompletionStage<Void>> global);

    /** 插件提前失效时请求故障停服，未决保护由引导持有。 */
    void disconnect();

    /**
     * @param player 当前拥有域中的玩家
     * @param receiptKey 字符串回执的原版持久键
     * @return 该玩家真实的存档位置和身份
     */
    FoliaStorageRequest.Target player(UUID player, String receiptKey);

    /**
     * @param world 容器世界
     * @param x 方块横坐标
     * @param y 方块高度
     * @param z 方块纵坐标
     * @param type 单箱或桶的原版方块标识
     * @param sealKey 封签持久键
     * @param seal 预期封签原文
     * @param receiptKey 长整数数组回执的持久键
     * @return 真实区域文件、区块和实物身份
     */
    FoliaStorageRequest.Target container(UUID world, int x, int y, int z, String type,
                                         String sealKey, String seal, String receiptKey);

    /** @return 位置正在取证或等待终态，普通元数据写入应顺延 */
    boolean held(UUID world, int x, int y, int z);

    /**
     * 只读检查玩家背包的交付占用，不签发写入权，也不替代原生写槽保护。
     *
     * @param player 本次登录在其实体执行域内的玩家标识
     * @return 该玩家的实物正在取证或等待终态，普通原槽修改应停止
     * @throws IllegalStateException 玩家已退出或当前不在其实体执行域
     */
    boolean held(UUID player);

    /**
     * 在所属 Region 同步接管区块，返回阶段后由调用方在成功或失败时归还原票。
     *
     * @param request 方块及区块持久数据约束
     * @return 正式区域文件读回核验后的发布凭据
     * @throws IllegalStateException 未能接管区块
     */
    CompletionStage<FoliaChunkCheckpoint.Published> checkpoint(FoliaChunkCheckpoint request);

    /**
     * 在原 Region 按原票释放区块，重复释放无效。
     *
     * @param request 本次检查点原请求
     */
    void releaseCheckpoint(FoliaChunkCheckpoint request);

    /**
     * 在原格所属区域清除拆除凭据后调用。原格仍为空气时，只为已加载且同区的上方和四侧流体安排原生更新。
     *
     * @param world 原格所在世界
     * @param x 方块横坐标
     * @param y 方块高度
     * @param z 方块纵坐标
     * @throws IllegalStateException 世界已卸载或当前线程不持有原格
     */
    void resumeFluids(UUID world, int x, int y, int z);

    /**
     * @param request 在所属域同步接管的前像请求
     * @return 原生写者核验后的前像，明确未取得占用时为空
     */
    CompletionStage<Optional<FoliaStorageFact>> capture(FoliaStorageRequest request);

    /**
     * @param before 原票前像，必须与引导保存的原文一致
     * @param action 只在当前拥有域内同步调用，最终认领、写槽及回执，已核实没有改动时返回假
     * @return 原生写者核验后的后像，明确未更改时为空，不确定时异常完成
     */
    CompletionStage<Optional<FoliaStorageFact>> apply(FoliaStorageFact before, BooleanSupplier action);

    /**
     * @param unit 原持有单元，区块释放必须回到目标拥有域
     * @param token 本次独占票
     * @return 引导保护与必要续行实际结束，未持有该票时幂等
     */
    CompletionStage<Void> release(String unit, UUID token);
}
