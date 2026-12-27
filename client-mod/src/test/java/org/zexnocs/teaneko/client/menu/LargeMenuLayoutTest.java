package org.zexnocs.teaneko.client.menu;

import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Binding;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Frame;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Icon;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.client.menu.LargeMenuPanel.*;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.COLUMNS;

/**
 * 无窗口验证不同缩放下的可见项、滚动范围、真实格子和控件边界。字体仅用于测量标题，不初始化游戏窗口。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class LargeMenuLayoutTest {
    private final Binding stamp = new Binding(UUID.randomUUID(), UUID.randomUUID(), 1, 8);

    @BeforeAll
    static void initializeItems() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // 离线没有登录时的注册表同步，仅为本用例的纸张样品绑定默认堆叠组件。
        var paper = BuiltInRegistries.ITEM.get(BuiltInRegistries.ITEM.getKey(Items.PAPER)).orElseThrow();
        if (!paper.areComponentsBound()) {
            paper.bindComponents(DataComponentMap.builder().set(DataComponents.MAX_STACK_SIZE, 64).build());
        }
    }

    @Test
    void gridGrowsWithoutMovingTheEdgesIntoTheHitArea() {
        assertNull(LargeMenuLayout.fit(280, 240, true));
        assertNull(LargeMenuLayout.fit(320, 168, true));
        for (int height : new int[]{240, 265, 360}) {
            var layout = LargeMenuLayout.fit(320, height, true);
            assertNotNull(layout);
            assertEquals(height == 240 ? 5 : height == 265 ? 6 : 7, layout.rows());
            assertTrue(layout.rows() * COLUMNS > 54);
            assertTrue(layout.left() >= 0 && layout.right() <= 320);
            assertTrue(layout.top() >= 0 && layout.bottom() <= height);
            for (int slot = 0; slot < layout.rows() * COLUMNS; slot++) {
                int x = layout.gridX() + slot % COLUMNS * layout.pitch();
                int y = layout.gridY() + slot / COLUMNS * layout.pitch();
                assertEquals(slot, layout.slot(x + 9, y + 9));
                assertEquals(-1, layout.slot(x, y + 1));
                assertEquals(-1, layout.slot(x + 9, y + layout.pitch() - 1));
            }
            assertEquals(-1, layout.slot(layout.trackX(), layout.gridY()));
        }
    }

    @Test
    void thumbReachesTheLastPartialRowAndCannotScrollBelowIt() {
        var small = LargeMenuLayout.fit(427, 240, true);
        var large = LargeMenuLayout.fit(640, 360, true);
        assertEquals(12, small.limit(71));
        assertEquals(0, large.limit(71));
        for (var layout : List.of(small, large)) {
            for (int total : new int[]{0, 54, 55, 60, 61, 71, 84, 85, 145, 1_000, Integer.MAX_VALUE}) {
                int last = layout.limit(total);
                int bottom = layout.gridY() + layout.pitch() * layout.rows();
                assertEquals(0, layout.dragOffset(total, layout.gridY() - 50));
                assertEquals(last, layout.dragOffset(total, bottom + 50));
                assertEquals(0, last % COLUMNS);
                assertEquals(bottom, layout.thumbY(total, last) + layout.thumbSize(total));
                assertTrue((long) last + COLUMNS * layout.rows() >= total);
                if (total <= 145) {
                    for (int offset = 0; offset <= last; offset += COLUMNS) {
                        assertEquals(offset, layout.dragOffset(total, layout.thumbY(total, offset)));
                    }
                }
            }
        }
    }

    @Test
    void onlyVisibleActiveIconsAndExplicitControlsHaveTargets() {
        var layout = LargeMenuLayout.fit(640, 360, true);
        var icon = new Icon("minecraft:paper", "", 1, "种子", List.of(), true);
        var panel = panel(layout, Collections.nCopies(71, icon));
        int x = layout.gridX();
        int y = layout.gridY();
        int pitch = layout.pitch();
        assertEquals(53, panel.hit(x + 5 * pitch + 8, y + 4 * pitch + 8));
        assertEquals(54, panel.hit(x + 6 * pitch + 8, y + 4 * pitch + 8));
        assertEquals(70, panel.hit(x + 10 * pitch + 8, y + 5 * pitch + 8));
        assertEquals(NONE, panel.hit(x + 11 * pitch + 8, y + 5 * pitch + 8));
        assertEquals(NONE, panel.hit(x, y));
        assertEquals(BACK, panel.hit(x + 5, layout.bottom() - 15));
        assertEquals(PAGES, panel.hit(x + 49, layout.bottom() - 15));
        assertEquals(CLOSE, panel.hit(layout.right() - 20, layout.top() + 12));
        assertEquals(CLEAR, panel.hit(layout.right() - 20, layout.top() + 39));
        assertEquals(NONE, panel(layout, List.of()).hit(x + 8, y + 8));
        var staticIcon = new Icon("minecraft:paper", "", 1, "说明", List.of(), false);
        assertEquals(NONE, panel(layout, List.of(staticIcon)).hit(x + 8, y + 8));
        var plain = LargeMenuLayout.fit(640, 360, false);
        assertFalse(plain.searchable());
        assertEquals(NONE, panel(plain, List.of()).hit(plain.right() - 20, plain.top() + 39));
        assertTrue(plain.gridY() - plain.top() < layout.gridY() - layout.top());
    }

    @Test
    void missingMaterialOrModelCannotLeaveMisleadingButtonsOnScreen() {
        var layout = LargeMenuLayout.fit(640, 360, true);
        var broken = new Icon("minecraft:paper", "teaneko:missing", 1, "种子", List.of(), true);
        assertThrows(IllegalArgumentException.class, () -> panel(layout, List.of(broken)));
        var unknown = new Icon("teaneko:unknown", "", 1, "", List.of(), true);
        assertThrows(IllegalArgumentException.class, () -> panel(layout, List.of(unknown)));
    }

    private LargeMenuPanel panel(LargeMenuLayout layout, List<Icon> icons) {
        var font = new Font(null) {
            @Override
            public int width(String title) {
                return title.length() * 8;
            }
        };
        var frame = new Frame(stamp, "物品", layout.searchable(), "", true, icons.size(), 0, 0, icons);
        return new LargeMenuPanel(layout, frame, font, ResourceManager.Empty.INSTANCE);
    }
}
