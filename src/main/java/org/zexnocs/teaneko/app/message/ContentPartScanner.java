package org.zexnocs.teaneko.app.message;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.app.message.api.ITeaNekoContentPart;
import org.zexnocs.teaneko.app.message.api.TeaNekoContentPart;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;

import java.util.HashMap;
import java.util.Map;

/**
 * 按消息片段标识索引实现类，解码消息时只读已校验的映射。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.10
 * @version MC-1.0.0
 */
@Service
public class ContentPartScanner extends AbstractScanner<Map<String, Class<? extends ITeaNekoContentPart>>> {
    private final IClassScanner classScanner;

    public ContentPartScanner(IClassScanner classScanner) {
        this.classScanner = classScanner;
    }

    /** 不允许空标识或多个实现竞争同一消息片段标识。 */
    @Override
    protected Map<String, Class<? extends ITeaNekoContentPart>> scan() {
        var types = classScanner.getClassesWithAnnotationAndInterface(
                TeaNekoContentPart.class, ITeaNekoContentPart.class);
        var parts = new HashMap<String, Class<? extends ITeaNekoContentPart>>();
        types.forEach((type, declaration) -> {
            String key = declaration.value();
            if (key.isBlank()) {
                throw new IllegalStateException("消息片段标识为空：" + type.getName());
            }
            var previous = parts.putIfAbsent(key, type);
            if (previous != null) {
                throw new IllegalStateException("消息片段标识重复：" + key + "，"
                        + previous.getName() + "、" + type.getName());
            }
        });
        return Map.copyOf(parts);
    }

    /**
     * @param key 消息片段标识
     * @return 对应实现类，未注册时为空
     */
    public @Nullable Class<? extends ITeaNekoContentPart> getContentClass(@Nullable String key) {
        return key == null ? null : snapshot().get(key);
    }
}
