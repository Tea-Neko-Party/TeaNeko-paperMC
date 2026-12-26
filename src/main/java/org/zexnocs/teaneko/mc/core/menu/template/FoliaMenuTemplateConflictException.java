package org.zexnocs.teaneko.mc.core.menu.template;

import java.io.Serial;

/**
 * 保存时磁盘模板与草稿基准不一致。调用方可以提示重新编辑，无须解析文件异常。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public final class FoliaMenuTemplateConflictException extends IllegalStateException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String id;

    FoliaMenuTemplateConflictException(String id) {
        super("菜单模板已被其他编辑者或外部文件修改：" + id);
        this.id = id;
    }

    /** @return 保存时发生冲突的模板标识 */
    public String id() {
        return id;
    }
}
