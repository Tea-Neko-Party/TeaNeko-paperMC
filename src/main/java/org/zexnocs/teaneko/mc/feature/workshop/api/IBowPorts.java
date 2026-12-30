package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * 仓储接口的固定进出口。工艺侧保存授权、判定批次并写机内库存，物流侧在同一笔提交登记一个真实容器。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
public interface IBowPorts {
    /**
     * 依次绑定本机上方朝下漏斗、西桶、东桶。坐标由本机决定，凭据随原机授权持久化。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Seals(UUID hopper, UUID west, UUID east) {
        /** @throws IllegalArgumentException 两个位置使用同一实物凭据 */
        public Seals {
            Objects.requireNonNull(hopper);
            Objects.requireNonNull(west);
            Objects.requireNonNull(east);
            if (hopper.equals(west) || hopper.equals(east) || west.equals(east)) {
                throw new IllegalArgumentException("漏斗与两只桶必须分别确认实物。");
            }
        }
    }

    /**
     * @param edit 切换工艺的同主提交
     * @param machine 准备启用湿剥的原机
     * @return 已授权的普通入料、成品收集和转出均已停止
     */
    boolean stopped(IWorkshopEdit edit, MachineRef machine);

    /**
     * @param machine 玩家正在查看的仓储接口
     * @param body 本机所属区域内的实物
     * @return 仅供确认的三处凭据，现场不完整时为空。预览不授予交付权
     */
    @Nullable Seals preview(MachineRef machine, Block body);

    /**
     * @param machine 原机实例
     * @param body 当前持区内的机身
     * @param seals 原预览或已存的授权
     * @param west 本次去西桶的原件数。两路合计授权传零、开斗传五、逐件发货传一
     * @param east 本次去东桶的原件数
     * @return 同一时点三处实物仍可用、各桶均有相应空槽
     */
    boolean ready(MachineRef machine, Block body, Seals seals, int west, int east);

    /**
     * @param machine 要更新订阅的机身
     * @param seals 仍需进料或发货的凭据，停用、卸载或移除传空
     * @param wake 仅通知重新读机内状态，不持有活对象
     */
    void update(MachineRef machine, @Nullable Seals seals, Runnable wake);

    /**
     * @param edit 核过原机、额度和机内容量的本次工坊提交
     * @param machine 原机实例
     * @param seals 本笔授权的原端点
     * @return 已登记从漏斗扣一件的完整样品，无货或不可交付时为空，调用方同笔存入一件
     */
    CompletionStage<@Nullable StackSample> input(IWorkshopEdit edit, MachineRef machine, Seals seals);

    /**
     * @param edit 已选定待发原件的本次工坊提交
     * @param machine 原机实例
     * @param seals 本斗绑定的原端点
     * @param west 真为西桶，假为东桶
     * @param bow 该路待发的原件样品
     * @return 已登记送桶一件时为真，调用方同笔减去该路的一件
     */
    CompletionStage<Boolean> output(IWorkshopEdit edit, MachineRef machine, Seals seals, boolean west, StackSample bow);
}
