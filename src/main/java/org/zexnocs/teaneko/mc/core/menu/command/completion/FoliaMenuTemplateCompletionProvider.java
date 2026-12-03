package org.zexnocs.teaneko.mc.core.menu.command.completion;

import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;

import java.util.Collection;

/**
 * 从已发布的模板内存快照提供标识候选，补全回调不读取文件。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Component
public final class FoliaMenuTemplateCompletionProvider implements IFoliaCommandCompletionProvider {
    private final FoliaMenuTemplateService templates;

    /** @param templates 模板内存目录 */
    public FoliaMenuTemplateCompletionProvider(FoliaMenuTemplateService templates) {
        this.templates = templates;
    }

    /**
     * @param context 当前补全请求
     * @return 已保存模板的不可变标识列表
     */
    @Override
    public Collection<String> complete(FoliaCommandCompletionContext context) {
        return templates.ids();
    }
}
