package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/**
 * 验证目录按当前服务的语言快照渲染导航，保留业务传入的富文本页名。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class FoliaPagedMenuTest {
    @Test
    void keepsStyledLabelsAndUsesTheLoadedNavigationText(@TempDir Path directory) throws IOException {
        var file = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("menu.json");
        Files.writeString(file, """
                {
                  "menu.teaneko.page.previous": "向前",
                  "menu.teaneko.page.next": "向后",
                  "menu.teaneko.page.suffix": "（{page}／{pages}）",
                  "menu.teaneko.page.empty": "没有条目"
                }
                """);
        var menus = mock(FoliaMenuService.class);
        when(menus.messages()).thenReturn(FoliaMessages.load(directory, "menu"));
        Files.writeString(file, "{}");
        var stacks = new FoliaItemStackFixture();
        var title = Component.text("手册", NamedTextColor.GOLD).append(Component.text("·", NamedTextColor.AQUA));
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                    .thenAnswer(call -> stacks.restore(call.getArgument(0)));
            var entry = new FoliaMenuButton(ItemStack.of(Material.PAPER));
            var pages = new FoliaPagedMenu<>(menus, 2, title, IntStream.range(0, 10).boxed().toList(),
                    (item, number) -> entry, null);
            var first = pages.page(1);
            var second = pages.page(2);
            var empty = new FoliaPagedMenu<>(menus, 2, title, List.of(), (item, number) -> entry, null).page(1);
            assertEquals(title.append(Component.text("（1／2）", NamedTextColor.GRAY)),
                    first.get(13).createIcon().getItemMeta().itemName());
            assertEquals(Component.text("向后", NamedTextColor.GREEN), first.get(17).createIcon().getItemMeta().itemName());
            assertEquals(Component.text("向前", NamedTextColor.GREEN), second.get(9).createIcon().getItemMeta().itemName());
            assertEquals(Component.text("没有条目", NamedTextColor.GRAY), empty.get(4).createIcon().getItemMeta().itemName());
        }
    }
}
