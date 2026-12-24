package org.zexnocs.teaneko.mc.feature.breeding.api;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.core.esc.EscComponent;
import org.zexnocs.teaneko.core.esc.EscComponents;

import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 可随品系保存的附加属性或基因。编码必须稳定、可逆，解码时由声明方检查业务取值范围。
 *
 * @param <T> 不可变的属性值类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public final class CropAttribute<T> extends EscComponent<T> {
    private final Set<NamespacedKey> species;
    private final Function<T, String> encoder;
    private final Function<String, T> decoder;
    private final Function<T, String> description;

    /**
     * @param id 持久标识，已保存的标识不可复用于其他含义
     * @param type 值类型
     * @param species 适用物种，空集合表示通用属性
     * @param encoder 相同值始终生成相同文本
     * @param decoder 从持久文本还原并校验值
     * @param description 种子和田间观察页共用的一行说明
     */
    public CropAttribute(String id, Class<T> type, Set<NamespacedKey> species, Function<T, String> encoder,
                         Function<String, T> decoder, Function<T, String> description) {
        super(id, type);
        this.species = Set.copyOf(species);
        this.encoder = Objects.requireNonNull(encoder);
        this.decoder = Objects.requireNonNull(decoder);
        this.description = Objects.requireNonNull(description);
    }

    /** @return 该声明适用的物种，空集合表示不限制 */
    public Set<NamespacedKey> species() {
        return species;
    }

    /**
     * @param key 待检查的物种标识
     * @return 物种能否携带此属性
     */
    public boolean appliesTo(NamespacedKey key) {
        return species.isEmpty() || species.contains(key);
    }

    /**
     * @param components 待保存的品系组件
     * @return 该属性的规范文本
     * @throws IllegalArgumentException 编码不能还原原值
     */
    public String encode(EscComponents components) {
        T value = components.require(this);
        String encoded = encoder.apply(value);
        if (encoded == null || !value.equals(decodeValue(encoded))) {
            throw new IllegalArgumentException("附加属性编码不能还原原值：" + id());
        }
        return encoded;
    }

    /**
     * @param encoded 存档中的属性值
     * @return 已校验的组件条目，供读取方一次性构造完整品系
     * @throws IllegalArgumentException 数据不符合该声明的约定
     */
    public EscComponents.Entry<T> decode(String encoded) {
        T value = decodeValue(encoded);
        if (!encoded.equals(encoder.apply(value))) {
            throw new IllegalArgumentException("附加属性的存档值不规范：" + id());
        }
        return new EscComponents.Entry<>(this, value);
    }

    /** 记明出错的声明，便于定位扩展版本或数据异常。 */
    private T decodeValue(String encoded) {
        T value;
        try {
            value = decoder.apply(encoded);
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("附加属性解码失败：" + id(), failure);
        }
        if (value == null) {
            throw new IllegalArgumentException("附加属性解码结果为空：" + id());
        }
        return value;
    }

    /**
     * @param components 当前品系
     * @return 附加属性的可读说明
     */
    public String describe(EscComponents components) {
        return Objects.requireNonNull(description.apply(components.require(this)),
                () -> "附加属性说明为空：" + id());
    }
}
