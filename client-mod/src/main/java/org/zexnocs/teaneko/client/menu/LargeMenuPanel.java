package org.zexnocs.teaneko.client.menu;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Frame;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Icon;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.zexnocs.teaneko.view.ILargeMenuPacket.COLUMNS;

/**
 * 只读箱子的本地绘制。物品仅用于客户端模型渲染，数量、说明和可用性取自同一完整帧。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class LargeMenuPanel {
    static final int BACK = -1;
    static final int CLEAR = -2;
    static final int PAGES = -3;
    static final int CLOSE = -4;
    static final int NONE = -5;
    private static final int TEXT = 0xFFF9F2DA;
    private static final int MUTED = 0xFFB0CBC4;
    private static final int GOLD = 0xFFFFCE82;
    private static final int ACCENT = 0xFF84E2C1;
    private static final Properties LABELS = new Properties();

    static {
        try (var input = LargeMenuPanel.class.getResourceAsStream("/assets/teaneko/i18n/zh_cn/large-menu.properties")) {
            if (input != null) {
                LABELS.load(new InputStreamReader(input, StandardCharsets.UTF_8));
            }
        } catch (IOException | IllegalArgumentException failure) {
            LoggerFactory.getLogger(LargeMenuPanel.class).warn("读取巨型箱子文案失败，保留普通分页。", failure);
            LABELS.clear();
        }
    }

    final LargeMenuLayout layout;
    final Frame frame;
    private final Font font;
    private final List<ItemStack> stacks = new ArrayList<>();
    private final List<Control> controls = new ArrayList<>();
    private final String count;
    private final String range;
    private final String title;
    private final int countX;

    /**
     * 先解析全部可见模型再确认帧。配套资源缺失时由窗口统一回退，避免一组外观相同的替代物误导玩家。
     *
     * @throws IllegalArgumentException 客户端无对应物品、物品模型或语言资源
     */
    LargeMenuPanel(LargeMenuLayout layout, Frame frame, Font font, ResourceManager resources) {
        this.layout = layout;
        this.frame = frame;
        this.font = font;
        int right = layout.right() - 12;
        int x = layout.gridX();
        if (frame.back()) {
            controls.add(new Control(BACK, x, layout.bottom() - 23, 36, "back", null));
            x += 40;
        }
        controls.add(new Control(PAGES, x, layout.bottom() - 23, 56, "pages", "page_hint"));
        controls.add(new Control(CLOSE, right - 36, layout.top() + 6, 36, "close", "close_hint"));
        if (frame.searchable()) {
            controls.add(new Control(CLEAR, right - 36, layout.top() + 30, 36, "clear", "clear_hint"));
        }
        int visible = Math.min(layout.rows() * COLUMNS, frame.icons().size());
        for (var icon : frame.icons().subList(0, visible)) {
            var material = BuiltInRegistries.ITEM.getOptional(Identifier.parse(icon.material()))
                    .orElseThrow(() -> new IllegalArgumentException("未知的巨型箱子物品。"));
            var stack = new ItemStack(material, icon.count());
            if (stack.isEmpty()) {
                throw new IllegalArgumentException("巨型箱子不接受空物品图标。");
            }
            if (!icon.model().isEmpty()) {
                var model = Identifier.parse(icon.model());
                if (resources.getResource(model.withPath("items/" + model.getPath() + ".json")).isEmpty()) {
                    throw new IllegalArgumentException("缺少巨型箱子的物品模型。");
                }
                stack.set(DataComponents.ITEM_MODEL, model);
            }
            stacks.add(stack);
        }
        count = label("count").replace("{total}", Integer.toString(frame.total()));
        countX = right - 46 - font.width(count);
        int space = countX - layout.gridX() - 20;
        title = font.width(frame.title()) <= space ? frame.title()
                : font.plainSubstrByWidth(frame.title(), space - font.width("…")) + "…";
        range = label("range").replace("{first}", Integer.toString(visible == 0 ? 0 : frame.offset() + 1))
                .replace("{last}", Integer.toString(frame.offset() + visible))
                .replace("{total}", Integer.toString(frame.total()));
    }

    static String label(String key) {
        var label = LABELS.getProperty("large." + key);
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("缺少巨型箱子文案：" + key);
        }
        return label;
    }

    /** @return 面板控件或帧内物品位置，空槽、边缘、不可操作的图标均不产生点击 */
    int hit(double x, double y) {
        for (var control : controls) {
            if (control.contains(x, y)) {
                return control.action;
            }
        }
        int index = layout.slot(x, y);
        return index >= 0 && index < stacks.size() && frame.icons().get(index).active() ? index : NONE;
    }

    /** 标题、工具条与物品网格分区绘制，等待期间禁用旧内容的悬停和选中。 */
    void draw(GuiGraphicsExtractor g, int mouseX, int mouseY, LargeMenuSession session, boolean dragging) {
        int left = layout.left();
        int top = layout.top();
        int right = layout.right();
        int bottom = layout.bottom();
        g.fill(left + 3, top + 4, right + 3, bottom + 4, 0x99050C10);
        g.fill(left, top, right, bottom, 0xFF14292E);
        g.outline(left, top, right - left, bottom - top, 0xFF729D92);
        g.fill(left + 2, top + 2, right - 2, top + 27, 0xFF203F42);
        g.fill(left + 12, top + 9, left + 15, top + 20, GOLD);
        g.text(font, title, left + 21, top + 10, TEXT, false);
        g.text(font, count, countX, top + 10, ACCENT, false);
        int hover = session.ready() && !dragging ? layout.slot(mouseX, mouseY) : -1;
        drawSlots(g, hover, mouseX, mouseY);
        int track = layout.trackX();
        int end = layout.gridY() + layout.pitch() * layout.rows();
        g.fill(track, layout.gridY(), track + LargeMenuLayout.TRACK_WIDTH, end, 0xFF0D1C21);
        if (layout.limit(frame.total()) > 0) {
            int thumb = layout.thumbY(frame.total(), session.offset());
            int size = layout.thumbSize(frame.total());
            g.fill(track + 1, thumb + 1, track + 9, thumb + size - 1, dragging ? GOLD : ACCENT);
            for (int line = -2; line <= 2; line += 2) {
                int y = thumb + size / 2 + line;
                g.fill(track + 3, y, track + 7, y + 1, 0xFF285457);
            }
        }
        int lineY = bottom - 18;
        String status = session.ready() ? range : label("waiting");
        int statusX = right - 12 - font.width(status);
        g.text(font, status, statusX, lineY, session.ready() ? TEXT : GOLD, false);
        var scroll = label("scroll");
        if (session.ready() && layout.limit(frame.total()) > 0 && statusX - left - 130 > font.width(scroll)) {
            g.text(font, scroll, left + 118, lineY, MUTED, false);
        }
        for (var button : controls) {
            boolean enabled = switch (button.action) {
                case CLEAR -> !session.query().isEmpty();
                case BACK -> session.ready();
                default -> true;
            };
            boolean hot = enabled && !dragging && button.contains(mouseX, mouseY);
            g.fill(button.x, button.y, button.x + button.width, button.y + 18, hot ? 0xFF396C65 : 0xFF28474A);
            g.outline(button.x, button.y, button.width, 18, hot ? GOLD : 0xFF4F7773);
            var text = label(button.label);
            g.text(font, text, button.x + (button.width - font.width(text)) / 2, button.y + 5,
                    !enabled ? 0xFF92ABA8 : hot ? GOLD : TEXT, false);
            if (hot && button.hint != null) {
                g.setTooltipForNextFrame(font, Component.literal(label(button.hint)), mouseX, mouseY);
            }
        }
    }

    /** 只在有内容的格子上绘制物品。空结果单独显示，不用占位物品模拟按钮。 */
    private void drawSlots(GuiGraphicsExtractor g, int hover, int mouseX, int mouseY) {
        int pitch = layout.pitch();
        int middle = layout.gridY() + layout.rows() * pitch / 2;
        if (stacks.isEmpty()) {
            g.fill(layout.gridX(), layout.gridY(), layout.gridX() + pitch * COLUMNS,
                    layout.gridY() + layout.rows() * pitch, 0xFF0D1C21);
            var message = label(frame.query().isEmpty() ? "empty" : "no_matches");
            g.text(font, message, layout.gridX() + (pitch * COLUMNS - font.width(message)) / 2,
                    middle - 4, MUTED, false);
            return;
        }
        for (int index = 0; index < layout.rows() * COLUMNS; index++) {
            int x = layout.gridX() + index % COLUMNS * pitch;
            int y = layout.gridY() + index / COLUMNS * pitch;
            if (index >= stacks.size()) {
                g.fill(x + 1, y + 1, x + pitch - 1, y + pitch - 1, 0xFF102126);
                continue;
            }
            var icon = frame.icons().get(index);
            var stack = stacks.get(index);
            boolean hot = hover == index && icon.active();
            g.fill(x + 1, y + 1, x + pitch - 1, y + pitch - 1, hot ? 0xFF41635E : 0xFF263F45);
            g.outline(x + 1, y + 1, pitch - 2, pitch - 2, hot ? GOLD : icon.active() ? 0xFF527278 : 0xFF304A50);
            int inset = (pitch - 16) / 2;
            g.item(stack, x + inset, y + inset);
            if (stack.getCount() > 1) {
                g.itemDecorations(font, stack, x + inset, y + inset);
            }
            if (hover == index) {
                tooltip(g, mouseX, mouseY, icon, stack);
            }
        }
    }

    private void tooltip(GuiGraphicsExtractor g, int x, int y, Icon icon, ItemStack stack) {
        int width = Math.min(260, layout.right() - layout.left() - 32);
        var lines = new ArrayList<FormattedCharSequence>();
        var name = icon.name().isEmpty() ? stack.getHoverName() : Component.literal(icon.name());
        lines.addAll(font.split(name.copy().withStyle(ChatFormatting.GOLD), width));
        for (var line : icon.lore()) {
            lines.addAll(font.split(Component.literal(line).withStyle(ChatFormatting.GRAY), width));
        }
        g.setTooltipForNextFrame(font, lines, x, y);
    }

    /**
     * 固定控件的绘制和点击共用一个矩形，与物品索引分开。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Control(int action, int x, int y, int width, String label, @Nullable String hint) {
        private boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + 18;
        }
    }
}
