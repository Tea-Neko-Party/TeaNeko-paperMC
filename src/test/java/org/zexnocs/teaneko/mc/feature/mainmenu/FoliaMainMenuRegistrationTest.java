package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Material;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuideCollection;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从启动入口验证标识和位置冲突、声明约束及多页目录的页码规则。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
class FoliaMainMenuRegistrationTest {
    private final IBeanScanner scanner = mock(IBeanScanner.class);
    private final FoliaMainMenuService service = new FoliaMainMenuService(scanner, mock(FoliaMenuService.class));
    private final JavaPlugin plugin = mock(JavaPlugin.class);

    @BeforeEach
    void prepare(@TempDir File folder) {
        when(plugin.getDataFolder()).thenReturn(folder);
    }

    @Test
    void rejectsConflictsBeforePublishingAndAllowsAnExplicitRetry() {
        var first = declaration("first", 0);
        var duplicate = declaration("first", 1);
        var overlap = declaration("second", 0);
        var navigation = declaration("nav", 45);
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class))
                .thenReturn(Map.of("甲", first, "乙", duplicate))
                .thenReturn(Map.of("甲", first, "乙", overlap))
                .thenReturn(Map.of("底栏", navigation))
                .thenReturn(Map.of("甲", first));
        try {
            for (String expected : List.of("标识重复", "槽位冲突", "0 至 44")) {
                var cause = assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
                assertTrue(cause.getMessage().contains(expected));
            }
            service.initialize(plugin);
            assertThrows(IllegalStateException.class, () -> service.initialize(plugin));
            verify(scanner, times(4)).getBeansWithAnnotation(FoliaMainMenuEntry.class);
        } finally {
            service.close();
            service.close();
        }
    }

    @Test
    void permitsTheSameSlotInTwoMenusButNotTwoAdminEntriesOrDuplicateIds() {
        var player = declaration("player", 11);
        var admin = declaration("admin", 11);
        var otherAdmin = declaration("other", 11);
        var repeatedId = declaration("player", 13);
        for (var declaration : List.of(admin, otherAdmin, repeatedId)) {
            when(declaration.first().adminOnly()).thenReturn(true);
        }
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class))
                .thenReturn(Map.of("首个管理入口", admin, "另一个管理入口", otherAdmin))
                .thenReturn(Map.of("玩家入口", player, "重复标识", repeatedId))
                .thenReturn(Map.of("玩家入口", player, "管理入口", admin));
        try {
            var overlap = assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
            assertTrue(overlap.getMessage().contains("管理员菜单槽位冲突"));
            var duplicate = assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
            assertTrue(duplicate.getMessage().contains("标识重复"));
            service.initialize(plugin);
        } finally {
            service.close();
        }
    }

    @Test
    void refusesAmbiguousOrInertActionsAndEmptyTutorials() {
        var entry = declaration("demo", 44).first();
        var action = mock(IFoliaMainMenuAction.class);
        var guide = mock(IFoliaGuide.class);
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class))
                .thenReturn(Map.of("歧义", IndependentPair.of(entry, action)))
                .thenReturn(Map.of("缺失", IndependentPair.of(entry, new Object())))
                .thenReturn(Map.of("空书", IndependentPair.of(entry, guide)));
        try {
            assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
            when(entry.command()).thenReturn("");
            assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
            assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
        } finally {
            service.close();
        }
    }

    @Test
    void rejectsDuplicateVolumesBeforePublishingTheShelf() {
        var entry = declaration("books", 11).first();
        var volume = new IFoliaGuideCollection.Volume(entry.icon(), "入门", "操作说明",
                List.of(new FoliaGuidePage("开田", "锄一块地。")));
        IFoliaGuideCollection repeated = () -> List.of(volume, volume);
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class))
                .thenReturn(Map.of("书目", IndependentPair.of(entry, repeated)));
        try {
            var duplicate = assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
            assertTrue(duplicate.getMessage().contains("手册重名"));
        } finally {
            service.close();
        }
    }

    @Test
    void linksChaptersBackToTheMatchingIndexPage() {
        var chapters = IntStream.rangeClosed(1, 9)
                .mapToObj(index -> new FoliaGuidePage("第" + index + "章", "正文")).toList();
        var entry = declaration("books", 0).first();
        var links = new FoliaMenuLinks(FoliaMessages.bundled("menu-navigation"));
        var destination = FoliaMenuDestination.bind(entry, (IFoliaGuide) () -> chapters, text -> text, links);
        var pages = destination.guides().getFirst().book().pages();
        assertEquals(11, pages.size());
        assertTrue(pages.getFirst().children().stream()
                .anyMatch(link -> ClickEvent.changePage(3).equals(link.clickEvent())));
        assertTrue(pages.get(1).children().stream()
                .anyMatch(link -> ClickEvent.changePage(11).equals(link.clickEvent())));
        assertTrue(pages.getLast().children().stream()
                .anyMatch(link -> ClickEvent.changePage(2).equals(link.clickEvent())));
    }

    private static Pair<FoliaMainMenuEntry, Object> declaration(String id, int slot) {
        var entry = mock(FoliaMainMenuEntry.class);
        var icon = mock(Material.class);
        when(icon.isItem()).thenReturn(true);
        when(entry.id()).thenReturn(id);
        when(entry.slot()).thenReturn(slot);
        when(entry.icon()).thenReturn(icon);
        when(entry.title()).thenReturn("示例");
        when(entry.description()).thenReturn(new String[]{"说明"});
        when(entry.permission()).thenReturn("");
        when(entry.command()).thenReturn("demo");
        when(entry.actionLabel()).thenReturn("打开");
        return IndependentPair.of(entry, new Object());
    }
}
