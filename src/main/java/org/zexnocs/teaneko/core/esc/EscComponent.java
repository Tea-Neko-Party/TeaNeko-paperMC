package org.zexnocs.teaneko.core.esc;

import java.util.regex.Pattern;

/**
 * 组件声明，同时约束持久标识和运行时值类型。扩展应复用同一份声明，值应为不可变对象。
 *
 * @param <T> 组件值类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public class EscComponent<T> {
    static final Pattern ID = Pattern.compile("[a-z0-9._-]+:[a-z0-9_./-]+");
    private final String id;
    private final Class<T> type;

    /**
     * @param id 命名空间与组件路径
     * @param type 不含原始泛型的值类型
     * @throws IllegalArgumentException 标识无效或使用了基本类型
     */
    public EscComponent(String id, Class<T> type) {
        if (!ID.matcher(id).matches() || type.isPrimitive()) {
            throw new IllegalArgumentException("组件需要命名空间标识和引用类型：" + id);
        }
        this.id = id;
        this.type = type;
    }

    /** @return 跨存档保持稳定的组件标识 */
    public final String id() {
        return id;
    }

    /** @return 用于校验存入和取出值的类型 */
    public final Class<T> type() {
        return type;
    }
}
