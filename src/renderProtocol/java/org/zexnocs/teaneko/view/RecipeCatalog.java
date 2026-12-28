package org.zexnocs.teaneko.view;

import java.util.List;

/**
 * 同一次发布的公开物品与配方。只传说明所需的数据，任何客户端操作都不能据此发物或结算。
 *
 * @param items 字典中的位置只在当前修订内有效
 * @param rules 按完整配方标识升序排列的声明
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
public record RecipeCatalog(List<IItem> items, List<Rule> rules) {
    /** 无法公开或没有样品的槽位使用匿名占位，不参与反查。 */
    public static final int UNKNOWN = -1;

    public RecipeCatalog {
        items = List.copyOf(items);
        rules = List.copyOf(rules);
    }

    /**
     * 登记物品和普通材料使用独立身份，不能仅按载体检索。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    public sealed interface IItem {
        /** @return 物品注册键或原版材料键 */
        String key();

        /** @return 真实物品载体的原版键 */
        String material();

        /**
         * 普通物品不携带任何插件身份，名称由客户端按本地语言显示。
         *
         * @author zExNocs
         * @date 2026/12/27
         * @since MC-1.11.0
         * @version MC-1.11.0
         */
        record Vanilla(String material) implements IItem {
            @Override
            public String key() {
                return material;
            }
        }

        /**
         * 已公开的登记物品，身份由注册键、定义版本和载体共同确定。
         *
         * @param name 公开纯文本名
         * @param model 公开物品模型键，空串表示原版载体
         * @param fallback 资源不可用时的原版回退模型键，空串表示原版载体
         * @author zExNocs
         * @date 2026/12/27
         * @since MC-1.11.0
         * @version MC-1.11.0
         */
        record Registered(String key, int definitionVersion, String material, String name,
                          String model, String fallback) implements IItem {
        }
    }

    /**
     * 制作入口，固定顺序用于第一版协议。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    public enum Station {
        SHAPED, SHAPELESS, FURNACE, BLAST_FURNACE, SMOKER, CAMPFIRE, STONECUTTER, SMITHING, PROCESSING
    }

    /**
     * 一项原料的独立用量与备选组，重复的输入仍占不同位置。
     *
     * @param alternatives 同一格可轮换展示的字典下标，匿名项为 UNKNOWN
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    public record Input(int amount, boolean consumed, List<Integer> alternatives) {
        public Input {
            alternatives = List.copyOf(alternatives);
        }
    }

    /**
     * 一份产物，数量按一次完整制作计算。
     *
     * @param item 字典下标，匿名项为 UNKNOWN
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    public record Output(int item, int amount) {
    }

    /**
     * 一条不可执行的配方说明。形状只用于有序配方，工作站的执行限制保留在原声明中。
     *
     * @param scope 公开机器的登记键，非加工或无公开关联时为空串
     * @param shape 有序配方按行保留内部空格，非空格逐个对应输入
     * @param ticks 烧制刻数，其他类型为零
     * @param experience 烧制经验，其他类型为零
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    public record Rule(String id, Station station, String scope, List<String> shape, boolean requiresWorkbench,
                       List<Input> inputs, List<Output> outputs, int ticks, float experience) {
        public Rule {
            shape = List.copyOf(shape);
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
        }
    }
}
