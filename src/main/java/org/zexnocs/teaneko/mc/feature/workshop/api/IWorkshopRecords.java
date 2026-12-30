package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 在线登记和离线核账共用的纯数据声明。每种实物只声明一次，其他模块可为它增补独立字段。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@FunctionalInterface
public interface IWorkshopRecords {
    /** @return 本模块负责的机器类型，允许无库存机器显式声明空记录 */
    Set<NamespacedKey> machines();

    /**
     * 只在建立目录时收集，不能读取游戏实例或世界。其他模块的机型可以有本模块贡献的字段。
     *
     * @param type 机器类型
     * @return 字段名到记录声明的映射，没有字段时返回空映射
     */
    default Map<String, Field<?>> fields(NamespacedKey type) {
        return Map.of();
    }

    /**
     * 写入和冷读共用的机型约束。多个机型使用同一数据类型时可按实物核对容量等不变量。
     *
     * @param type 实物类型
     * @param key 本声明持有的字段
     * @param value 已解码的完整字段
     * @throws IllegalStateException 实物与记录不符
     */
    default void validate(NamespacedKey type, String key, Object value) {
    }

    /**
     * 持久字段的类型、首次登记工厂和库存验空条件。必填字段缺失时禁止用初值修复旧账。
     *
     * @param type 可解码的具体类型
     * @param initial 仅在新登记时调用，按需建立的字段为空
     * @param empty 库存字段的验空条件，纯设置和关系字段为空
     * @param <T> 不可变的持久数据
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Field<T>(Class<T> type, @Nullable Supplier<? extends T> initial, @Nullable Predicate<? super T> empty) {
        public Field {
            Objects.requireNonNull(type, "工坊字段必须指定记录类型。");
        }

        /**
         * @param type 库存或生产快照类型
         * @param initial 新机初值工厂，兼容首次入货前无此字段的机器时传空
         * @param empty 可安全拆除时的纯数据判定，须覆盖投入、在制、缓存、产物和附件
         * @param <T> 持久数据类型
         * @return 必须受在线代次和拆机验空保护的库存字段
         */
        public static <T> Field<T> inventory(Class<T> type, @Nullable Supplier<? extends T> initial,
                                             Predicate<? super T> empty) {
            return new Field<>(type, initial, Objects.requireNonNull(empty, "库存字段必须声明验空规则。"));
        }

        /**
         * @param type 不承载实物的关系或设置记录
         * @param <T> 持久数据类型
         * @return 允许离线清理关系且不能参与外部交付的可选字段
         */
        public static <T> Field<T> setting(Class<T> type) {
            return new Field<>(type, null, null);
        }

        /**
         * @param value 已通过该字段类型核验的记录
         * @return 纯设置或已验空的库存允许继续检查拆机业务条件
         */
        public boolean removable(Object value) {
            return empty == null || empty.test(type.cast(value));
        }
    }

    /**
     * 显式确认请求选择的入口、来源与修订。未实现时禁止向外部交付。
     *
     * @param entry 操作入口实例
     * @param source 实存发生变化的机器实例
     * @param revision 机器变更前的修订
     * @param request 首次确认的请求
     * @return 实际来源是否符合原选择
     */
    default boolean matchesSource(UUID entry, UUID source, long revision, WorkshopRequest request) {
        return false;
    }

    /**
     * 仅用持久值核对机器实存与外部交付是否同品、等量且方向相反。默认字段不允许作为实存交付。
     *
     * @param key 由本模块声明的库存字段
     * @param before 交付前的记录，首次写入时可能为空
     * @param after 封存的交付后记录
     * @param plan 已通过交付票据逐槽同品、方向与数量校验的计划
     * @param request 首次确认时封存的请求，供核对现场生成或当场耗尽的样品
     * @return 该库存变化能否由本次交付完整解释
     */
    default boolean matchesTransfer(String key, @Nullable Object before, Object after, Transfer.Plan plan,
                                    WorkshopRequest request) {
        return false;
    }
}
