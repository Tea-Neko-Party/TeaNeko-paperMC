package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 工坊物流的物品说明和面板共享文案。转运器保留原机壳的名称与故事，工艺使用实际主料和产物组件。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
@Service
final class LogisticsText {
    private static final Pattern ARGUMENT = Pattern.compile("\\{([a-zA-Z][a-zA-Z0-9_]*)}");
    final FoliaMessages messages;

    LogisticsText(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        messages = FoliaMessages.load(Path.of(dataDirectory), "workshop-logistics", "workshop-items",
                "workshop-planter", "workshop-machines", "workshop-processing", "breeding");
    }

    /**
     * 普通参数与原版可翻译组件在同一次替换中插入，不把物品名中的花括号或样式重新解析成模板。
     */
    Component render(String key, Map<String, ?> args) {
        var markers = new HashMap<String, String>();
        args.keySet().forEach(name -> markers.put(name, "{" + name + "}"));
        String template = messages.format(key, markers);
        var match = ARGUMENT.matcher(template);
        var result = Component.text();
        int offset = 0;
        while (match.find()) {
            if (offset != match.start()) {
                result.append(Component.text(template.substring(offset, match.start())));
            }
            Object value = args.get(match.group(1));
            result.append(value instanceof Component component ? component : Component.text(value.toString()));
            offset = match.end();
        }
        return result.append(Component.text(template.substring(offset))).build();
    }
}
