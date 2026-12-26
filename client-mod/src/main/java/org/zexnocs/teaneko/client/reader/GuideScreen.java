package org.zexnocs.teaneko.client.reader;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * 宽幅教程。翻页、回章和滚动都只操作当前屏幕，不保存连接、手持物或跨窗口回调。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class GuideScreen extends Screen {
    private static final int INK = 0xff363326;
    private static final int GREEN = 0xff204c43;
    private static final int PAPER = 0xfffff6da;
    private static final int GOLD = 0xffdfb96a;
    private static final Properties LABELS = load("i18n/zh_cn/reader.properties");
    private static final Properties PLATES = load("reader/plates.properties");

    private final GuideBook book;
    private final List<Plate> plates;
    private @Nullable GuideRecipe recipe;
    private int page;
    private int offset;
    private int rows;
    private List<FormattedCharSequence> lines = List.of();
    private String counter;
    private float scale;
    private float bodyScale;
    private boolean enlarged;
    private int left;
    private int right;
    private int top;
    private int bottom;
    private int split;
    private int start;
    private int end;
    private int textLeft;
    private int textWidth;
    private int step;

    private GuideScreen(GuideBook book, List<Plate> plates) {
        super(Component.literal(book.pages().getFirst().title()));
        this.book = book;
        this.plates = plates;
    }

    /**
     * 在游戏线程内同步选择界面。图片路径只来自随程序分发的清单，服务器文本不能指定本地或远程资源。
     *
     * @param pages 客户端实际收到的原版书页
     * @return 已显示图文界面时为真，其余情况交给原版
     */
    public static boolean open(List<Component> pages) {
        var guide = GuideBook.read(pages);
        if (guide.isEmpty() || LABELS.isEmpty() || PLATES.isEmpty()) {
            return false;
        }
        var book = guide.get();
        var client = Minecraft.getInstance();
        var format = book.format();
        String key = format.entry() + "." + format.volume();
        String cover = PLATES.getProperty(key, PLATES.getProperty("default"));
        var plates = new ArrayList<Plate>();
        for (var page : book.pages()) {
            String chapter = format.entry() + "." + page.illustration();
            String wide = PLATES.getProperty("wide." + chapter);
            if (wide != null) {
                var image = Identifier.parse("teaneko:textures/reader/wide/" + wide + ".png");
                String caption = LABELS.getProperty("reader.wide." + wide);
                if (caption != null && client.getResourceManager().getResource(image).isPresent()) {
                    plates.add(new Plate(image, caption, true));
                    continue;
                }
            }
            String file = PLATES.getProperty(chapter, cover);
            var image = Identifier.parse("teaneko:textures/reader/" + file + ".png");
            String caption = LABELS.getProperty("reader." + file);
            if (caption == null || client.getResourceManager().getResource(image).isEmpty()) {
                return false;
            }
            plates.add(new Plate(image, caption, false));
        }
        client.gui.setScreen(new GuideScreen(book, List.copyOf(plates)));
        return true;
    }

    /** 首次阅读时只解析自身资源，缺损时保留原书。 */
    private static Properties load(String path) {
        var labels = new Properties();
        try (var input = GuideScreen.class.getResourceAsStream("/assets/teaneko/" + path)) {
            if (input != null) {
                labels.load(new InputStreamReader(input, StandardCharsets.UTF_8));
            }
        } catch (IOException | IllegalArgumentException failure) {
            LoggerFactory.getLogger(GuideScreen.class).warn("教程资源读取失败，继续显示原书。", failure);
            labels.clear();
        }
        return labels;
    }

    /** 根据 GUI 缩放后可用的尺寸重排；换页和调整窗口大小都重新测量字体。 */
    @Override
    protected void init() {
        scale = Math.min(width / 320f, height / 240f);
        int w = Math.min(width - unit(16), unit(420));
        left = (width - w) / 2;
        right = left + w;
        top = (height - unit(222)) / 2;
        bottom = top + unit(222);
        split = left + w * 56 / 100;
        textLeft = left + unit(15);
        textWidth = split - textLeft - unit(10);
        start = top + unit(40);
        end = bottom - unit(36);
        var current = book.pages().get(page);
        recipe = GuideRecipe.create(book.format().entry() + "." + current.illustration(), minecraft.getResourceManager());
        counter = LABELS.getProperty("reader.page").replace("{page}", Integer.toString(page + 1))
                .replace("{total}", Integer.toString(book.pages().size()));
        if (current.body().isEmpty()) {
            int count = current.links().size();
            int gap = Math.min(unit(24), (end - start) / count);
            int y = start + (end - start - gap * count) / 2;
            for (var link : current.links()) {
                addRenderableWidget(new Tab(textLeft, y, textWidth, gap - unit(2), link.label(),
                        button -> turn(link.target()), true));
                y += gap;
            }
            lines = List.of();
        } else {
            bodyScale = scale * (enlarged ? 1.8f : 4f / 3f);
            step = Math.max(1, unit(enlarged ? 20 : 14));
            lines = font.split(Component.literal(current.body()), Math.max(1, (int) (textWidth / bodyScale)));
            rows = Math.clamp((end - start) / step, 1, Math.max(1, lines.size()));
            offset = Math.clamp(offset, 0, lines.size() - rows);
            String zoom = LABELS.getProperty(enlarged ? "reader.restore" : "reader.enlarge");
            addRenderableWidget(new Tab(right - unit(62), top + unit(7), unit(55), unit(17), zoom, button -> {
                enlarged = !enlarged;
                offset = 0;
                rebuildWidgets();
            }, false));
        }
        int y = bottom - unit(26);
        int h = unit(19);
        addRenderableWidget(new Tab(left + unit(6), y, unit(72), h, book.back(), button -> {
            if (minecraft.player != null) {
                clickCommandAction(minecraft.player, book.command(), null);
            }
        }, false));
        int middle = (left + right) / 2 + unit(10);
        addRenderableWidget(new Tab(middle - unit(80), y, unit(50), h, LABELS.getProperty("reader.previous"),
                button -> turn(page - 1), false)).active = page > 0;
        if (!current.body().isEmpty() && !current.links().isEmpty()) {
            var link = current.links().getFirst();
            addRenderableWidget(new Tab(middle - unit(26), y, unit(52), h, link.label(),
                    button -> turn(link.target()), false));
        }
        addRenderableWidget(new Tab(middle + unit(30), y, unit(50), h, LABELS.getProperty("reader.next"),
                button -> turn(page + 1), false)).active = page + 1 < book.pages().size();
        addRenderableWidget(new Tab(right - unit(51), y, unit(45), h, LABELS.getProperty("reader.close"),
                button -> onClose(), false));
    }

    /** 原版 GUI 单位按可用面积放大，保留像素边界。 */
    private int unit(int value) {
        return Math.round(scale * value);
    }

    /** 只重建当前界面的控件，旧页不再接收输入。 */
    private void turn(int next) {
        if (next >= 0 && next < book.pages().size() && page != next) {
            page = next;
            offset = 0;
            rebuildWidgets();
            triggerImmediateNarration(true);
        }
    }

    /** 保留原版翻页快捷键，长文另支持方向键滚动。 */
    @Override
    public boolean keyPressed(KeyEvent event) {
        switch (event.key()) {
            case InputConstants.KEY_LEFT, InputConstants.KEY_PAGEUP -> turn(page - 1);
            case InputConstants.KEY_RIGHT, InputConstants.KEY_PAGEDOWN -> turn(page + 1);
            case InputConstants.KEY_UP, InputConstants.KEY_DOWN -> {
                if (lines.size() <= rows) {
                    return super.keyPressed(event);
                }
                offset = Math.clamp(offset + (event.key() == InputConstants.KEY_UP ? -1 : 1), 0, lines.size() - rows);
            }
            default -> {
                return super.keyPressed(event);
            }
        }
        return true;
    }

    /** 滚动到正文边缘时停留在原页，避免跳过下一章。 */
    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (lines.size() <= rows || dy == 0) {
            return super.mouseScrolled(x, y, dx, dy);
        }
        offset = Math.clamp(offset - (int) Math.signum(dy), 0, lines.size() - rows);
        return true;
    }

    /** 绘制独立的正文、插图和页脚区域。 */
    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        var current = book.pages().get(page);
        var plate = plates.get(page);
        g.fill(left + unit(3), top + unit(4), right + unit(3), bottom + unit(4), 0x66000000);
        g.fill(left, top, right, bottom, GREEN);
        g.outline(left, top, right - left, bottom - top, GOLD);
        g.fill(left + unit(5), top + unit(30), right - unit(5), bottom - unit(31), PAPER);
        g.fill(split, top + unit(30), right - unit(5), bottom - unit(31), 0xffe4e8c9);
        g.fill(split, top + unit(30), split + unit(1), bottom - unit(31), 0xffc2bc91);
        label(g, current.title(), textLeft, top + unit(16), split - textLeft, 1.5f, PAPER, false);
        int counterWidth = right - split - unit(current.body().isEmpty() ? 6 : 64);
        label(g, counter, split + counterWidth / 2, top + unit(16), counterWidth - unit(4), 1, GOLD, true);
        if (!lines.isEmpty()) {
            int y = start + (end - start - step * rows) / 2;
            for (int i = 0; i < rows; i++) {
                g.pose().pushMatrix().translate(textLeft, y + unit(2)).scale(bodyScale);
                g.text(font, lines.get(offset + i), 0, 0, INK, false);
                g.pose().popMatrix();
                y += step;
            }
            if (lines.size() > rows) {
                int thumb = Math.max(unit(6), (end - start) * rows / lines.size());
                int pos = start + (end - start - thumb) * offset / (lines.size() - rows);
                g.fill(split - unit(5), start, split - unit(3), end, 0xffd9d0b8);
                g.fill(split - unit(5), pos, split - unit(3), pos + thumb, GREEN);
            }
        }
        int cx = (split + right - unit(5)) / 2;
        int cy = (start + end) / 2 - unit(11);
        // 宽图按完整的四比三像素组缩放，给下方的图注和滚动提示留出固定空间。
        int maxWidth = Math.min(right - split - unit(13), unit(128));
        String caption = plate.caption();
        if (recipe != null) {
            recipe.draw(g, font, cx, cy, maxWidth);
            caption = LABELS.getProperty(recipe.caption(), caption);
        } else {
            int imageWidth = plate.wide() ? maxWidth / 4 * 4 : unit(92);
            int imageHeight = plate.wide() ? imageWidth / 4 * 3 : imageWidth;
            g.blit(RenderPipelines.GUI_TEXTURED, plate.image(), cx - imageWidth / 2, cy - imageHeight / 2,
                    0, 0, imageWidth, imageHeight, imageWidth, imageHeight);
        }
        label(g, caption, cx, end - unit(18), right - split - unit(12), 1.1f, GREEN, true);
        if (current.body().isEmpty() || lines.size() > rows) {
            String hint = LABELS.getProperty(current.body().isEmpty() ? "reader.index" : "reader.scroll");
            label(g, hint, cx, end - unit(3), right - split - unit(12), 0.95f, 0xff615d40, true);
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    /** 标题和按钮根据实际字宽缩放，避免本地化文字覆盖相邻操作。 */
    private void label(GuiGraphicsExtractor g, String text, int x, int y, int maxWidth, float factor,
                       int color, boolean center) {
        int width = Math.max(1, font.width(text));
        float size = Math.min(factor * scale, (float) maxWidth / width);
        g.pose().pushMatrix().translate(center ? x - width * size / 2 : x, y - 4 * size).scale(size);
        g.text(font, text, 0, 0, color, false);
        g.pose().popMatrix();
    }

    /** {@inheritDoc} */
    @Override
    public Component getNarrationMessage() {
        var current = book.pages().get(page);
        return Component.literal(current.title()).append("\n").append(current.body());
    }

    /** {@inheritDoc} */
    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isInGameUi() {
        return true;
    }

    /**
     * 章节和导航保留原版按钮的键盘操作和朗读，只替换视觉样式。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private final class Tab extends Button {
        private final boolean chapter;

        private Tab(int x, int y, int w, int h, String label, OnPress action, boolean chapter) {
            super(x, y, w, h, Component.literal(label), action, DEFAULT_NARRATION);
            this.chapter = chapter;
        }

        /** 原版在点击处理结束后才分配焦点，已被翻页替换的按钮不得继续响应键盘。 */
        @Override
        public boolean shouldTakeFocusAfterInteraction() {
            return GuideScreen.this.children().contains(this);
        }

        /** 区分章节、导航、焦点与当前不可用的翻页操作。 */
        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            boolean focus = active && isHoveredOrFocused();
            int background = chapter ? 0xffeee3be : 0xff31655b;
            int color = chapter ? INK : PAPER;
            g.fill(x, y, x + getWidth(), y + getHeight(), focus ? GOLD : active ? background : GREEN);
            label(g, getMessage().getString(), chapter ? x + unit(5) : x + getWidth() / 2,
                    y + getHeight() / 2, getWidth() - unit(10), 1.05f, focus ? INK : active ? color : 0xff91b0a5,
                    !chapter);
        }
    }

    /**
     * 随本地资源分发的章节插图与图注。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Plate(Identifier image, String caption, boolean wide) {
    }
}
