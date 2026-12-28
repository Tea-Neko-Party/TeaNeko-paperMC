package org.zexnocs.teaneko.client.menu;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.ILargeMenuPacket;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Attach;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Binding;
import org.zexnocs.teaneko.view.ILargeMenuPacket.End;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Frame;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Offer;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Release;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Seen;

import java.util.function.Predicate;

import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT;
import static org.zexnocs.teaneko.client.menu.LargeMenuPanel.*;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.COLUMNS;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.MAX_QUERY;

/**
 * 在同一原版箱子里切换分页和只读大网格。接管时拦截真实槽位输入，关闭、死亡和背包同步仍走原版。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
final class LargeChestScreen extends ContainerScreen {
    private final Predicate<ILargeMenuPacket> send;
    private @Nullable LargeMenuSession session;
    private @Nullable LargeMenuPanel panel;
    private @Nullable EditBox search;
    private @Nullable Press pressed;
    private int button = -1;
    private double wheel;
    private double grab = -1;

    LargeChestScreen(ChestMenu menu, Inventory inventory, Component title, Predicate<ILargeMenuPacket> send) {
        super(menu, inventory, title);
        this.send = send;
    }

    /** 核对导航书后只接管本窗口的快捷键和鼠标，不把半帧呈现给玩家。 */
    void attach(Offer offer) {
        if (session != null || !menu.getCarried().isEmpty()) {
            return;
        }
        hoveredSlot = null;
        var binding = new Binding(offer.capability(), offer.session(), offer.revision(), menu.containerId);
        session = new LargeMenuSession(binding);
        if (!send.test(new Attach(offer.capability(), offer.session(), offer.revision(), menu.containerId))) {
            fallback(false);
        }
    }

    /** 收齐并成功安装本帧后才响应。滚动过程中保留拖点和正在编辑的查询。 */
    void receive(Frame part) {
        if (session == null) {
            return;
        }
        var frame = session.receive(part);
        if (frame == null) {
            return;
        }
        pressed = null;
        if (panel == null) {
            arrange(frame);
        } else {
            panel = new LargeMenuPanel(panel.layout, frame, font, minecraft.getResourceManager());
            session.scroll(panel.layout, session.offset());
        }
        if (panel != null && !send.test(new Seen(frame.binding()))) {
            fallback(false);
        }
    }

    void end(End end) {
        if (session != null && session.endedBy(end)) {
            fallback(false);
        }
    }

    /** 只撤销附加界面，不关闭其他窗口。若鼠标尚未释放，仍吞掉本次原版松开事件。 */
    void fallback(boolean notify) {
        var previous = session;
        session = null;
        panel = null;
        search = null;
        grab = -1;
        wheel = 0;
        pressed = null;
        if (notify && previous != null) {
            send.test(new Release(previous.binding()));
        }
    }

    /** 缩放会使旧格子失效，保留搜索内容和输入焦点，并重新校准可见末行。 */
    @Override
    protected void init() {
        super.init();
        pressed = null;
        grab = -1;
        wheel = 0;
        if (panel != null) {
            try {
                arrange(panel.frame);
            } catch (IllegalArgumentException invalid) {
                fallback(true);
            }
        }
    }

    private void arrange(Frame frame) {
        var layout = LargeMenuLayout.fit(width, height, frame.searchable());
        if (layout == null || session == null) {
            fallback(true);
            return;
        }
        panel = new LargeMenuPanel(layout, frame, font, minecraft.getResourceManager());
        session.scroll(layout, session.offset());
        if (frame.searchable()) {
            boolean focused = search != null && search.isFocused();
            var hint = Component.literal(label("search"));
            search = new EditBox(font, layout.gridX(), layout.top() + 30,
                    layout.right() - 54 - layout.gridX(), 18, hint);
            search.setMaxLength(MAX_QUERY * 2);
            search.setHint(hint);
            search.setValue(session.query());
            search.setResponder(this::edited);
            search.setFocused(focused);
        }
    }

    /** EditBox 按 UTF-16 长度限长，协议按码点限长，不能在代理对中间截断粘贴内容。 */
    private void edited(String value) {
        if (search == null || session == null) {
            return;
        }
        pressed = null;
        grab = -1;
        wheel = 0;
        var text = new StringBuilder();
        value.codePoints().filter(cp -> !Character.isISOControl(cp) && Character.getType(cp) != Character.SURROGATE)
                .limit(MAX_QUERY).forEach(text::appendCodePoint);
        String query = text.toString();
        if (!query.equals(value)) {
            search.setValue(query);
        } else {
            session.search(query);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (session == null) {
            return;
        }
        if (minecraft.player == null || minecraft.player.containerMenu != menu || !menu.getCarried().isEmpty()
                || session.tick()) {
            fallback(true);
            return;
        }
        var request = session.next();
        if (request != null && !send.test(request)) {
            fallback(false);
        }
    }

    @Override
    public void removed() {
        fallback(false);
        super.removed();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (panel == null) {
            super.extractBackground(g, x, y, delta);
        } else {
            extractTransparentBackground(g);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        if (panel == null || session == null) {
            super.extractRenderState(g, x, y, delta);
            return;
        }
        hoveredSlot = null;
        panel.draw(g, x, y, session, grab >= 0);
        if (search != null) {
            search.extractRenderState(g, x, y, delta);
        }
    }

    /** 禁用原版容器的数字键、丢弃与快捷移动。编辑时背包键也作为普通字符输入。 */
    @Override
    public boolean keyPressed(KeyEvent event) {
        if (session == null) {
            return super.keyPressed(event);
        }
        pressed = null;
        if (event.isEscape()) {
            onClose();
        } else if (search != null && event.hasControlDown() && event.key() == InputConstants.KEY_F) {
            search.setFocused(true);
        } else if (search != null && search.isFocused()) {
            if (event.isConfirmation()) {
                search.setFocused(false);
            } else {
                search.keyPressed(event);
            }
        } else if (minecraft.options.keyInventory.matches(event)) {
            onClose();
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (session == null) {
            return super.charTyped(event);
        }
        if (search != null && search.isFocused()) {
            search.charTyped(event);
        }
        return true;
    }

    /** 左键拖动滚动条保留抓取点，点击轨道则以滑块中心定位。其他动作必须在同一控件松开。 */
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        button = -1;
        if (session == null) {
            return super.mouseClicked(event, doubleClick);
        }
        pressed = null;
        grab = -1;
        button = event.button();
        if (panel == null) {
            return true;
        }
        double x = event.x();
        double y = event.y();
        if (search != null) {
            search.setFocused(search.isMouseOver(x, y));
            if (search.isFocused()) {
                search.mouseClicked(event, doubleClick);
                return true;
            }
        }
        // 26.2 和 26.3 的鼠标编号不同，左右键也不一定连续。
        if (event.hasShiftDown() || event.hasControlDown() || event.hasAltDown()
                || button != MOUSE_BUTTON_LEFT && button != MOUSE_BUTTON_RIGHT) {
            return true;
        }
        var layout = panel.layout;
        int total = panel.frame.total();
        if (button == MOUSE_BUTTON_LEFT && layout.limit(total) > 0 && x >= layout.trackX()
                && x < layout.trackX() + LargeMenuLayout.TRACK_WIDTH && y >= layout.gridY()
                && y < layout.gridY() + layout.pitch() * layout.rows()) {
            int size = layout.thumbSize(total);
            double dy = y - layout.thumbY(total, session.offset());
            grab = dy >= 0 && dy < size ? dy : size / 2.0;
            session.scroll(layout, layout.dragOffset(total, y - grab));
            wheel = 0;
        } else {
            // 原版双击标记不比较坐标，快速选分类后点另一个位置也会命中。按实际帧和控件配对。
            int action = panel.hit(x, y);
            if (action != NONE && (action < BACK || session.ready()) && (button == MOUSE_BUTTON_LEFT || action >= 0)
                    && (action != CLEAR || !session.query().isEmpty())) {
                pressed = new Press(panel.frame.binding(), action);
            }
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (session == null) {
            return button == event.button() || super.mouseDragged(event, dx, dy);
        }
        if (panel != null && grab >= 0 && event.button() == MOUSE_BUTTON_LEFT) {
            session.scroll(panel.layout, panel.layout.dragOffset(panel.frame.total(), event.y() - grab));
        } else if (search != null && search.isFocused()) {
            search.mouseDragged(event, dx, dy);
        } else if (panel != null && pressed != null && panel.hit(event.x(), event.y()) != pressed.action()) {
            pressed = null;
        }
        return true;
    }

    /** 一次手势最多发送一次操作。切页和缩放已清除按下位置，无法从旧位置选中新物品。 */
    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        boolean captured = event.button() == button;
        if (captured) {
            button = -1;
        }
        if (session == null) {
            return captured || super.mouseReleased(event);
        }
        var start = pressed;
        pressed = null;
        grab = -1;
        if (search != null && search.isFocused()) {
            search.mouseReleased(event);
        }
        if (!captured || panel == null || start == null || event.hasShiftDown() || event.hasControlDown()
                || event.hasAltDown() || panel.hit(event.x(), event.y()) != start.action()) {
            return true;
        }
        switch (start.action()) {
            case CLOSE -> onClose();
            case PAGES -> fallback(true);
            case CLEAR -> {
                if (search != null) {
                    search.setValue("");
                    search.setFocused(true);
                }
            }
            default -> {
                var click = session.click(start.binding(), start.action(), event.button() == MOUSE_BUTTON_RIGHT,
                        panel.layout);
                if (click != null && !send.test(click)) {
                    fallback(false);
                }
            }
        }
        return true;
    }

    /** 保留触控板的不足一行增量，单次滚动不会使旧格子上未完成的点击生效。 */
    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (session == null) {
            return super.mouseScrolled(x, y, dx, dy);
        }
        pressed = null;
        if (panel != null && grab < 0 && Double.isFinite(dy)) {
            wheel += dy;
            int rows = (int) wheel;
            wheel -= rows;
            session.scroll(panel.layout, session.offset() - (long) rows * COLUMNS);
        }
        return true;
    }

    /**
     * 按下时记录的帧及格子或控件。松开后即销毁，不跨帧复用。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Press(Binding binding, int action) {
    }
}
