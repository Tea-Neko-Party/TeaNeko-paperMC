package org.zexnocs.folia;

import org.spongepowered.asm.service.IGlobalPropertyService;
import org.spongepowered.asm.service.IPropertyKey;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端加载器独有的 Mixin 引导属性，不修改 JVM 的全局属性或插件的配置。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public final class FoliaMixinProperties implements IGlobalPropertyService {
    private final Map<IPropertyKey, Object> values = new ConcurrentHashMap<>();

    /**
     * Mixin 以相同名称重复查找同一项属性。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    private record Key(String name) implements IPropertyKey {
    }

    @Override
    public IPropertyKey resolveKey(String name) {
        return new Key(name);
    }

    @Override
    public <T> T getProperty(IPropertyKey key) {
        return getProperty(key, null);
    }

    @Override
    public void setProperty(IPropertyKey key, Object value) {
        if (value == null) {
            values.remove(key);
        } else {
            values.put(key, value);
        }
    }

    /** 接口由 Mixin 调用方指定返回类型，键本身不携带类型信息。 */
    @Override
    @SuppressWarnings("unchecked")
    public <T> T getProperty(IPropertyKey key, T fallback) {
        return (T) values.getOrDefault(key, fallback);
    }

    @Override
    public String getPropertyString(IPropertyKey key, String fallback) {
        Object value = values.get(key);
        return value == null ? fallback : value.toString();
    }
}
