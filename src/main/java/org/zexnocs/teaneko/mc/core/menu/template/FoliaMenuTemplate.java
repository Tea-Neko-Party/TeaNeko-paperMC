package org.zexnocs.teaneko.mc.core.menu.template;

import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一份箱子菜单前端的不可变快照。版本表示文件格式，编辑冲突通过完整原快照仲裁。
 *
 * @param version 文件格式版本，目前为一
 * @param id 本地模板标识
 * @param title 支持展示样式的菜单标题
 * @param rows 箱子行数，一至六
 * @param slots 非空槽位与图标快照
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaMenuTemplate(int version, String id, String title, int rows,
                                Map<Integer, FoliaMenuTemplateItem> slots) {
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    private static final Pattern RESERVED = Pattern.compile("con|prn|aux|nul|com[1-9]|lpt[1-9]");

    /** @throws IllegalArgumentException 文件格式、标识、行数或槽位不合法时抛出 */
    public FoliaMenuTemplate {
        validateId(id);
        Objects.requireNonNull(title, "模板标题不能为空。");
        if (version != 1) {
            throw new IllegalArgumentException("不支持的菜单模板格式版本：" + version);
        }
        slots = IFoliaInventoryMenu.snapshotSlots(FoliaMenu.sizeForRows(rows), slots);
    }

    /**
     * @param id 本地模板标识
     * @param title 标题
     * @param rows 一至六行
     * @param slots 图标快照
     */
    public FoliaMenuTemplate(String id, String title, int rows, Map<Integer, FoliaMenuTemplateItem> slots) {
        this(1, id, title, rows, slots);
    }

    /**
     * 创建默认六行九列的模板。
     *
     * @param id 本地模板标识
     * @param title 标题
     * @param slots 图标快照
     */
    public FoliaMenuTemplate(String id, String title, Map<Integer, FoliaMenuTemplateItem> slots) {
        this(1, id, title, FoliaMenu.DEFAULT_ROWS, slots);
    }

    /**
     * 在文件和命令边界检查标识，不允许路径分隔符、目录跳转和系统保留文件名。
     *
     * @param id 待检查标识
     * @throws IllegalArgumentException 标识不合法时抛出
     */
    public static void validateId(String id) {
        if (id == null || !ID.matcher(id).matches() || RESERVED.matcher(id).matches()) {
            throw new IllegalArgumentException("模板 ID 必须为一至六十四位小写字母、数字、下划线或短横线，"
                    + "以字母或数字开头，且不能使用系统保留文件名。");
        }
    }

    /**
     * 在玩家 Entity 域恢复独立的展示图标。管理预览和代码定制以同一份无动作布局为起点。
     *
     * @return 不包含业务回调的箱子布局
     */
    public FoliaMenu render() {
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        slots.forEach((slot, item) -> buttons.put(slot, new FoliaMenuButton(item.createItem())));
        return new FoliaMenu(FoliaMenuTemplateText.render(title), rows, buttons);
    }
}
