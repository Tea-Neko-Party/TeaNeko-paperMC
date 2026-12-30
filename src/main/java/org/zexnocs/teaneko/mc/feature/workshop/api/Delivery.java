package org.zexnocs.teaneko.mc.feature.workshop.api;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * 外部单元在工坊账本与原生存档之间共用的预留身份、实物证明和一次认领权。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public final class Delivery {
    private Delivery() {
    }

    /**
     * 原版业务回执与工坊单元水位分开。一个区块中的不同箱桶共用同一存储单元。
     *
     * @param unit 可跨重启定位的玩家文件或区块
     * @param endpoint 玩家标识或原容器封签
     * @param identity 带存储映射、位置和实物身份的原文
     * @param beforeReceipt 原回执，从未交付时为空串
     * @param afterReceipt 本次预期的完整回执
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Target(String unit, String endpoint, String identity, String beforeReceipt, String afterReceipt) {
        public Target {
            Objects.requireNonNull(beforeReceipt);
            if (unit.isBlank() || endpoint.isBlank() || identity.isBlank() || afterReceipt.isBlank()
                    || afterReceipt.equals(beforeReceipt)) {
                throw new IllegalArgumentException("工坊存储单元、实物身份或回执无效。");
            }
        }
    }

    /**
     * 预留凭据只能用于取得受保护的前像，不能凭此改槽。
     *
     * @param archive 存档世代
     * @param run 服务器运行轮次
     * @param opId 原请求号
     * @param token 每次预留独有的票号
     * @param sequence 本单元尝试序号，拒绝也占号
     * @param previous 上一次成交序号
     * @param target 端点原文
     * @param plan 试装时的逐槽变更
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    public record Ticket(UUID archive, UUID run, UUID opId, UUID token, long sequence, long previous,
                         Target target, Transfer.Plan plan) {
        public Ticket {
            Objects.requireNonNull(archive);
            Objects.requireNonNull(run);
            Objects.requireNonNull(opId);
            Objects.requireNonNull(token);
            if (previous < 0 || sequence <= previous || !target.endpoint().equals(plan.endpoint())) {
                throw new IllegalArgumentException("工坊单元序号或交付对象不匹配。");
            }
            if (plan.debitSlot() != null) {
                plan.validateDebit();
            } else if (plan.exchangeSlot() == null) {
                plan.validateExternal();
            } else {
                plan.validateExchange();
            }
        }
    }

    /**
     * 与实际库存同档保存的原版标记，独立于数据库预留与授权相位。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public enum Phase {
        BEFORE, AFTER
    }

    /**
     * 写者对最终存档核验后签发。前后两次证明精确绑定同一份原生槽表和业务回执。
     *
     * @param ticket 完整预留身份
     * @param phase 已经落盘的原版标记
     * @param generation 本次发布的物理代次
     * @param before 完整前像的规范化原文
     * @param after 完整后像的规范化原文
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Proof(Ticket ticket, Phase phase, long generation, String before, String after) {
        public Proof {
            Objects.requireNonNull(ticket);
            Objects.requireNonNull(phase);
            if (generation <= 0 || before.isBlank() || after.isBlank() || before.equals(after)) {
                throw new IllegalArgumentException("原版持久证明缺少保存代次或完整的槽位变化。");
            }
        }
    }

    /**
     * 数据库已保存前像并授权本次改槽。认领和停服关闸在同一临界区决定先后。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public static final class Permit {
        private final Proof before;
        private final BooleanSupplier authorize;
        private boolean attempted;
        private volatile boolean claimed;

        /**
         * @param before 已在授权事务中封存的持久前像
         * @param authorize 原请求的最终验权与运行代准入
         */
        public Permit(Proof before, BooleanSupplier authorize) {
            if (before.phase() != Phase.BEFORE) {
                throw new IllegalArgumentException("改槽许可必须绑定本笔的持久前像。");
            }
            this.before = before;
            this.authorize = Objects.requireNonNull(authorize);
        }

        /** @return 原前像及逐槽封存数据 */
        public Proof before() {
            return before;
        }

        /** @return 取得端点保护时的原票 */
        public Ticket ticket() {
            return before.ticket();
        }

        /** @return 仅首次在拥有域取得执行权时为真，未取得时不得改动原版实物 */
        public synchronized boolean claim() {
            if (attempted) {
                return false;
            }
            attempted = true;
            claimed = authorize.getAsBoolean();
            return claimed;
        }

        /** 结束尚未取得执行权的认领。已执行时不能靠撤销判断实物有无变化。 */
        public synchronized void revoke() {
            attempted = true;
        }

        /** @return 用于核对后像是否来自已授权的真实执行 */
        public boolean claimed() {
            return claimed;
        }
    }
}
