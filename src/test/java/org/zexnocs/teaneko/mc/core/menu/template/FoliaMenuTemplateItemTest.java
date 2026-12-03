package org.zexnocs.teaneko.mc.core.menu.template;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 验证图标快照和展示文字覆盖，保证模板中的文字不能引入执行行为。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaMenuTemplateItemTest {
    @Test
    void independentCapturePreservesBytesAndOverridesOnlyRequestedText() {
        ItemStack original = mock(ItemStack.class);
        byte[] source = {1, 2, 3};
        when(original.serializeAsBytes()).thenReturn(source);
        var captured = FoliaMenuTemplateItem.capture(original);
        source[0] = 9;
        assertEquals("AQID", captured.data());
        assertNull(captured.name());
        assertNull(captured.lore());
        var descriptions = new ArrayList<>(List.of("<gray>说明"));
        var edited = new FoliaMenuTemplateItem(captured.data(), "<gold>确认", descriptions);
        descriptions.clear();
        ItemStack restored = mock(ItemStack.class);
        ItemMeta meta = mock(ItemMeta.class);
        doAnswer(call -> {
            Consumer<ItemMeta> editor = call.getArgument(0);
            editor.accept(meta);
            return true;
        }).when(restored).editMeta(any());
        try (var items = mockStatic(ItemStack.class)) {
            items.when(() -> ItemStack.deserializeBytes(new byte[]{1, 2, 3})).thenReturn(restored);
            assertEquals(restored, edited.createItem());
            verify(meta).displayName(Component.text("确认", NamedTextColor.GOLD));
            verify(meta).lore(List.of(Component.text("说明", NamedTextColor.GRAY)));
        }
    }

    @Test
    void templateTextCannotCreateClickHoverOrInsertionEvents() {
        Component text = FoliaMenuTemplateText.render(
                "<gold><click:run_command:'/op player'><hover:show_text:'详情'><insert:危险>确认");
        var remaining = new ArrayDeque<Component>();
        remaining.add(text);
        while (!remaining.isEmpty()) {
            Component component = remaining.removeFirst();
            assertNull(component.clickEvent());
            assertNull(component.hoverEvent());
            assertNull(component.insertion());
            remaining.addAll(component.children());
        }
    }

    @Test
    void invalidEncodedItemsAreRejectedBeforeSaving() {
        assertThrows(IllegalArgumentException.class, () -> new FoliaMenuTemplateItem("", null, null));
        assertThrows(IllegalArgumentException.class, () -> new FoliaMenuTemplateItem("不是编码", null, null));
    }
}
