package org.zexnocs.teaneko.core.database.configdata.scanner;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.database.configdata.api.IConfigFieldChecker;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.HashMap;
import java.util.Map;

/**
 * 按目标类型索引配置字段检查器，调用时保留容器提供的代理实例。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.3.4
 * @version MC-1.0.0
 */
@RequiredArgsConstructor
@Component
public class ConfigFieldCheckerScanner
        extends AbstractScanner<Map<Class<? extends IConfigFieldChecker>, IConfigFieldChecker>> {
    private final IBeanScanner beanScanner;

    /** 每种检查器类型只能对应一个 Bean。 */
    @Override
    protected Map<Class<? extends IConfigFieldChecker>, IConfigFieldChecker> scan() {
        var checkers = new HashMap<Class<? extends IConfigFieldChecker>, IConfigFieldChecker>();
        for (var checker : beanScanner.getBeansOfType(IConfigFieldChecker.class).values()) {
            var type = beanScanner.getBeanClass(checker, IConfigFieldChecker.class);
            if (checkers.putIfAbsent(type, checker) != null) {
                throw new IllegalStateException("配置字段检查器类型重复：" + type.getName());
            }
        }
        return Map.copyOf(checkers);
    }

    /**
     * 优先使用已注册的 Bean，独立检查器沿用配置声明约定的无参构造方式。
     *
     * @param type 配置声明的检查器类型
     * @return 检查器，仅默认接口标记表示无需检查
     * @throws IllegalStateException 扫描未就绪或无法创建指定检查器时抛出
     */
    public @Nullable IConfigFieldChecker get(Class<? extends IConfigFieldChecker> type) {
        if (type == IConfigFieldChecker.class) {
            return null;
        }
        var checker = snapshot().get(type);
        if (checker != null) {
            return checker;
        }
        try {
            return type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("无法创建配置字段检查器：" + type.getName(), exception);
        }
    }
}
