package org.zexnocs.teaneko.view;

/**
 * 只读菜单沿用原版开窗与槽位同步。标题根样式标识适用窗口，图标副本的字节标记只描述高亮，
 * 不参与服务端权限判断，也不依赖资源包或世界外观协商。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class MenuHighlights {
    public static final String TITLE_INSERTION = "teaneko:menu/v1";
    public static final String ACTION_KEY = "teaneko:menu_action";
    public static final byte ACTION = 1;

    private MenuHighlights() {
    }
}
