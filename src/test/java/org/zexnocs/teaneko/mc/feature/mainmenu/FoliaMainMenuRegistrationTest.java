package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuideCollection;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;
import org.zexnocs.teaneko.mc.feature.mainmenu.command.FoliaGuideCommand;
import org.zexnocs.teaneko.view.GuideFormat;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从启动入口验证标识和位置冲突、声明约束及多页目录的页码规则。
 *
 * @author zExNocs
 * @date 2026/12/26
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
        var messages = FoliaMessages.bundled("menu-navigation");
        var destination = FoliaMenuDestination.bind(entry, (IFoliaGuide) () -> chapters, text -> text,
                new FoliaMenuLinks(messages), messages);
        var pages = destination.guides().getFirst().book().pages();
        assertEquals(11, pages.size());
        for (int i = 0; i < pages.size(); i++) {
            assertEquals("teaneko:guide/v1/books/1/2/" + (i + 1), pages.get(i).insertion());
            assertEquals(i < 2 ? 0 : 1, pages.get(i).children().stream()
                    .filter(child -> "teaneko:guide/v1/body/".equals(child.insertion())).count());
        }
        assertTrue(pages.getFirst().children().stream()
                .anyMatch(link -> ClickEvent.changePage(3).equals(link.clickEvent())));
        assertTrue(pages.get(1).children().stream()
                .anyMatch(link -> ClickEvent.changePage(11).equals(link.clickEvent())));
        assertTrue(pages.getLast().children().stream()
                .anyMatch(link -> ClickEvent.changePage(2).equals(link.clickEvent())));
    }

    @Test
    void splitsOnlyBetweenObjectsAndPreservesAllLocalLinksIllustrationsAndTailChapters() {
        var entry = declaration("objects", 0).first();
        var messages = FoliaMessages.bundled("menu-navigation");
        var chapters = IntStream.rangeClosed(1, 177)
                .mapToObj(n -> new FoliaGuidePage("对象" + n, "说明" + n, "plate_" + n)).toList();
        for (int count : List.of(88, 89, 177)) {
            IFoliaGuide provider = () -> chapters.subList(0, count);
            var books = FoliaGuideBook.bind(entry, provider, "示例", "独立对象", messages);
            assertEquals(Math.ceilDiv(count, 88), books.size());
            int seen = 0;
            for (var volume : books) {
                var pages = volume.book().pages();
                assertTrue(pages.size() <= 100);
                var format = GuideFormat.identify(pages.getFirst().insertion()).orElseThrow();
                assertEquals(1, format.volume());
                int indexes = format.indexes();
                int size = Math.min(88, count - seen);
                assertEquals(size == 1 ? 0 : Math.ceilDiv(size, 8), indexes);
                assertEquals(size + indexes, pages.size());
                for (int i = 0; i < size; i++) {
                    var page = pages.get(indexes + i);
                    var chapter = chapters.get(seen++);
                    assertEquals(chapter.title(), assertInstanceOf(TextComponent.class, page).content());
                    assertEquals(format.marker(indexes + i + 1), page.insertion());
                    var bodies = page.children().stream().filter(part -> part.insertion() != null).toList();
                    assertEquals(1, bodies.size());
                    assertEquals(GuideFormat.BODY + chapter.illustration(), bodies.getFirst().insertion());
                    assertEquals(chapter.body(), assertInstanceOf(TextComponent.class, bodies.getFirst()).content());
                    var command = count <= 88 ? "/teanekomc:guide" : "/teanekomc:guide objects";
                    assertEquals(ClickEvent.runCommand(command), page.children().getLast().clickEvent());
                    if (indexes > 0) {
                        int index = i / 8;
                        int target = indexes + i + 1;
                        assertTrue(pages.get(index).children().stream()
                                .anyMatch(link -> ClickEvent.changePage(target).equals(link.clickEvent())));
                        assertTrue(page.children().stream()
                                .anyMatch(link -> ClickEvent.changePage(index + 1).equals(link.clickEvent())));
                    }
                }
            }
            assertEquals(count, seen);
        }
    }

    @Test
    void pagesTheShelfWithoutRenumberingLaterVolumesAndRechecksReadAccess() throws Exception {
        FoliaMenuTypeFixture.initialize();
        var entry = declaration("objects", 0).first();
        when(entry.permission()).thenReturn("test.read");
        var messages = FoliaMessages.bundled("menu-navigation");
        var chapters = IntStream.rangeClosed(1, 89)
                .mapToObj(n -> new FoliaGuidePage("名" + n, "正文" + n)).toList();
        IFoliaGuideCollection provider = () -> IntStream.rangeClosed(1, 46)
                .mapToObj(n -> new IFoliaGuideCollection.Volume(entry.icon(), "册" + n, "简介" + n,
                        n == 1 ? chapters : List.of(chapters.get(n)))).toList();
        var destination = FoliaMenuDestination.bind(entry, provider, text -> text, new FoliaMenuLinks(messages), messages);
        var books = destination.guides();
        assertEquals(47, books.size());
        assertEquals("册1 · 1/2", books.getFirst().displayTitle());
        assertEquals("册1 · 2/2", books.get(1).displayTitle());
        assertEquals(Component.text("册1"), books.get(1).book().title());
        for (int i = 1; i < books.size(); i++) {
            var page = books.get(i).book().pages().getFirst();
            assertEquals(i, GuideFormat.identify(page.insertion()).orElseThrow().volume());
            String command = i < 45 ? "/teanekomc:guide objects" : "/teanekomc:guide objects 2";
            assertEquals(ClickEvent.runCommand(command), page.children().getLast().clickEvent());
        }
        for (String volume : List.of("0", "01", "-1", "2147483648", "99999999999")) {
            assertTrue(GuideFormat.identify("teaneko:guide/v1/objects/" + volume + "/0/1").isEmpty());
        }
        var menus = FoliaMenuActionFixture.menus();
        var player = mock(Player.class);
        when(player.hasPermission(FoliaMenuLinks.GUIDE_PERMISSION)).thenReturn(true);
        when(player.hasPermission("test.read")).thenReturn(true);
        var reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家");
        var window = new FoliaMenuActionFixture(player, reference, UUID.randomUUID());
        var frame = new AtomicReference<Map<Integer, FoliaMenuButton>>();
        when(menus.updateForViewer(eq(reference), eq(window.session()), eq("test.read"), any())).thenAnswer(call -> {
            Function<Player, Map<Integer, FoliaMenuButton>> layout = call.getArgument(3);
            frame.set(layout.apply(player));
            return CompletableFuture.completedFuture(null);
        });
        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            var first = destination.shelf(player, menus, 1);
            assertEquals(6, first.rows());
            assertEquals(49, first.buttons().size());
            assertFalse(first.buttons().containsKey(45));
            window.click(first.buttons(), 53, ClickType.LEFT);
            assertEquals(Set.of(0, 1, 45, 47, 49, 51), frame.get().keySet());
            window.click(frame.get(), 45, ClickType.LEFT);
            assertEquals(first.buttons().keySet(), frame.get().keySet());
            window.click(frame.get(), 53, ClickType.LEFT);
            window.click(frame.get(), 1, ClickType.LEFT);
            verify(player).openBook(books.getLast().book());
            when(player.hasPermission("test.read")).thenReturn(false);
            window.click(frame.get(), 0, ClickType.LEFT);
            verify(player, times(1)).openBook(any(Book.class));
            assertThrows(SecurityException.class, () -> destination.shelf(player, menus, 2));
        }
    }

    @Test
    void guideCommandReopensTheRequestedPageAndRejectsUnpublishedOrInvalidTargets() throws Exception {
        FoliaMenuTypeFixture.initialize();
        var entry = declaration("objects", 0).first();
        when(entry.permission()).thenReturn("test.read");
        var admin = declaration("private", 0).first();
        when(admin.adminOnly()).thenReturn(true);
        IFoliaGuideCollection provider = () -> IntStream.rangeClosed(1, 46)
                .mapToObj(n -> new IFoliaGuideCollection.Volume(entry.icon(), "册" + n, "简介" + n,
                        List.of(new FoliaGuidePage("名" + n, "正文" + n)))).toList();
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class)).thenReturn(Map.of(
                "公开", IndependentPair.of(entry, provider), "管理", IndependentPair.of(admin, provider)));
        var menus = FoliaMenuActionFixture.menus();
        var directory = new FoliaMainMenuService(scanner, menus);
        var command = new FoliaGuideCommand(directory);
        var player = mock(Player.class);
        when(player.hasPermission(FoliaMenuLinks.GUIDE_PERMISSION)).thenReturn(true);
        when(player.hasPermission("test.read")).thenReturn(true);
        var actor = mock(FoliaCommandActor.class);
        var reader = new FoliaOnlinePlayerRef(UUID.randomUUID(), "读者");
        when(actor.player()).thenReturn(Optional.of(reader));
        when(actor.sendMessage(anyString())).thenReturn(CompletableFuture.completedFuture(null));
        var context = mock(FoliaCommandContext.class);
        when(context.actor()).thenReturn(actor);
        var data = CommandData.<FoliaCommandContext>builder().rawData(context).build();
        var frame = new AtomicReference<Map<Integer, FoliaMenuButton>>();
        when(menus.openForViewer(eq(reader), eq(FoliaMenuLinks.GUIDE_PERMISSION), any())).thenAnswer(call -> {
            Function<Player, ? extends IFoliaInventoryMenu> layout = call.getArgument(2);
            try {
                frame.set(layout.apply(player).buttons());
                return CompletableFuture.completedFuture(null);
            } catch (SecurityException denied) {
                return CompletableFuture.failedStage(denied);
            }
        });
        var stacks = new FoliaItemStackFixture();
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            directory.initialize(plugin);
            for (var args : List.of(List.of("objects", "0"), List.of("objects", "-1"), List.of("objects", "3"),
                    List.of("objects", "02"), List.of("objects", "+2"), List.of("objects", "2147483648"),
                    List.of("objects", "２"), List.of("objects", "2", "别的"), List.of("private", "2"))) {
                command.open(data, args).toCompletableFuture().get(1, TimeUnit.SECONDS);
            }
            verify(menus, never()).openForViewer(any(), anyString(), any());
            command.open(data, List.of("objects")).toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertTrue(frame.get().containsKey(53));
            command.open(data, List.of("objects", "2")).toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertEquals(Set.of(0, 45, 47, 49, 51), frame.get().keySet());
            var window = new FoliaMenuActionFixture(player, reader, UUID.randomUUID());
            window.click(frame.get(), 0, ClickType.RIGHT);
            verify(player).openBook(argThat((Book book) -> book.title().equals(Component.text("册46"))));
            when(player.hasPermission("test.read")).thenReturn(false);
            command.open(data, List.of("objects", "2")).toCompletableFuture().get(1, TimeUnit.SECONDS);
            verify(actor).sendMessage("你没有打开此菜单的权限。");
            verify(player, never()).performCommand(anyString());
        } finally {
            directory.close();
        }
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
