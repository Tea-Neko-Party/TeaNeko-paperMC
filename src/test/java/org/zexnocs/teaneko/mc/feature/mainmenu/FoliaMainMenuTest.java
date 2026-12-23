package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.scanner.BeanScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;
import org.zexnocs.teaneko.mc.feature.home.HomeService;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.command.FoliaAdminMenuCommand;
import org.zexnocs.teaneko.mc.feature.mainmenu.command.FoliaGuideCommand;
import org.zexnocs.teaneko.mc.feature.mainmenu.command.FoliaMainMenuCommand;
import org.zexnocs.teaneko.mc.feature.menueditor.FoliaMenuEditorService;
import org.zexnocs.teaneko.mc.feature.rtp.RtpService;
import org.zexnocs.teaneko.mc.feature.tpa.TpaService;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;

/**
 * 通过 Spring 发现实际功能入口，验证玩家和管理员目录隔离、权限过滤、书页跳转与子菜单操作。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
class FoliaMainMenuTest {
    private final Player player = mock(Player.class);
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家", UUID.randomUUID());
    private final FoliaMenuActionFixture window = new FoliaMenuActionFixture(player, reference, UUID.randomUUID());
    private final FoliaMenuService menus = mock(FoliaMenuService.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final HomeService homes = mock(HomeService.class);
    private final IBeanScanner scanner = mock(IBeanScanner.class);
    private final FoliaMainMenuService service = new FoliaMainMenuService(scanner, menus);
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private final Set<String> permissions = new HashSet<>(Set.of(FoliaMenuLinks.MENU_PERMISSION,
            FoliaMenuLinks.GUIDE_PERMISSION, HomeService.PERMISSION, RtpService.PERMISSION, TpaService.PERMISSION,
            FoliaItemBrowser.RECIPE_PERMISSION, "teaneko.command.status"));
    private final Map<Material, ItemStack> icons = new HashMap<>();
    private final FoliaCommandActor actor = mock(FoliaCommandActor.class);
    private IFoliaInventoryMenu panel;
    private Map<Integer, FoliaMenuButton> buttons;
    private MockedStatic<ItemStack> factory;

    /** 保留真实注解、Bean 和作用域，只有材料注册表查询及库存展示由夹具接管。 */
    @BeforeEach
    void prepare() {
        var beans = context.getBeanFactory();
        beans.registerSingleton("mainMenuService", service);
        beans.registerSingleton("menus", menus);
        beans.registerSingleton("players", players);
        beans.registerSingleton("homes", homes);
        var discovery = new ClassPathBeanDefinitionScanner(context, false);
        discovery.addIncludeFilter(new AnnotationTypeFilter(FoliaMainMenuEntry.class));
        discovery.scan("org.zexnocs.teaneko.mc.feature");
        context.refresh();
        var entries = new HashMap<String, Pair<FoliaMainMenuEntry, Object>>();
        new BeanScanner(context).getBeansWithAnnotation(FoliaMainMenuEntry.class).forEach((name, bean) -> {
            var entry = mock(FoliaMainMenuEntry.class, delegatesTo(bean.first()));
            var material = mock(Material.class);
            when(material.isItem()).thenReturn(true);
            doReturn(material).when(entry).icon();
            entries.put(name, IndependentPair.of(entry, bean.second()));
            icons.put(bean.first().icon(), new FoliaItemStackFixture().stack(material, 1, new HashMap<>()));
            icons.put(material, icons.get(bean.first().icon()));
        });
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class)).thenReturn(entries);
        service.initialize(mock(JavaPlugin.class));
        when(actor.player()).thenReturn(Optional.of(reference));
        when(actor.sendMessage(anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(player.hasPermission(anyString())).thenAnswer(call -> permissions.contains(call.getArgument(0)));
        when(player.performCommand(anyString())).thenReturn(true);
        when(menus.openForViewer(eq(reference), anyString(), any())).thenAnswer(call -> {
            if (!player.hasPermission(call.getArgument(1, String.class))) {
                return CompletableFuture.failedStage(new SecurityException("已撤权"));
            }
            Function<Player, ? extends IFoliaInventoryMenu> layout = call.getArgument(2);
            panel = layout.apply(player);
            buttons = panel.buttons();
            return CompletableFuture.completedFuture(null);
        });
        when(menus.updateForViewer(eq(reference), eq(window.session()), anyString(), any())).thenAnswer(call -> {
            assertTrue(player.hasPermission(call.getArgument(2, String.class)));
            Function<Player, Map<Integer, FoliaMenuButton>> layout = call.getArgument(3);
            buttons = IFoliaInventoryMenu.snapshotSlots(panel.size(), layout.apply(player));
            return CompletableFuture.completedFuture(null);
        });
        when(menus.update(eq(reference), eq(window.session()), anyMap())).thenAnswer(call -> {
            buttons = IFoliaInventoryMenu.snapshotSlots(panel.size(), call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        var stacks = new FoliaItemStackFixture();
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class))).thenAnswer(call ->
                icons.computeIfAbsent(call.getArgument(0), material -> stacks.stack(material, 1, new HashMap<>())));
    }

    @AfterEach
    void close() {
        if (factory != null) {
            factory.close();
        }
        service.close();
        context.close();
    }

    @Test
    void usesDeclaredSlotsDescriptionsAndPermissionsWithoutScanningOnClicks() throws Exception {
        openMain();
        var playerSlots = Set.of(4, 11, 13, 15, 21, 23, 49);
        assertEquals(playerSlots, buttons.keySet());
        assertEquals(54, panel.size());
        assertEquals(Component.text("TeaNeko · 主菜单"), panel.title());
        var icon = icons.get(Material.CRAFTING_TABLE).getItemMeta();
        verify(icon).itemName(Component.text("配方图鉴", NamedTextColor.GOLD));
        verify(icon).lore(argThat(lines -> lines != null && lines.size() == 5
                && text(lines.getFirst()).contains("插件物品") && text(lines.getLast()).contains("右键")));
        window.click(buttons, 4, ClickType.LEFT);
        verify(player).performCommand("teanekomc:guide");
        window.click(buttons, 23, ClickType.LEFT);
        verify(player).performCommand("teanekomc:recipes");
        permissions.addAll(Set.of(FoliaMenuLinks.ADMIN_PERMISSION, FoliaItemBrowser.PERMISSION,
                FoliaMenuEditorService.PERMISSION));
        openMain();
        assertEquals(playerSlots, buttons.keySet());
        context.getBean(FoliaGuideCommand.class).open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(Set.of(11, 13, 15, 21, 23, 45, 49), buttons.keySet());
        verify(player, never()).hasPermission(FoliaItemBrowser.PERMISSION);
        verify(player, never()).hasPermission(FoliaMenuEditorService.PERMISSION);
        verify(player, never()).hasPermission("teaneko.command.status");
        verify(scanner, times(1)).getBeansWithAnnotation(FoliaMainMenuEntry.class);
    }

    @Test
    void requiresIndependentAdminPermissionThenChecksEachToolAndItsTutorial() throws Exception {
        var admin = new FoliaAdminMenuCommand(service);
        permissions.add(FoliaItemBrowser.PERMISSION);
        permissions.add(FoliaMenuEditorService.PERMISSION);
        admin.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertNull(panel);
        verify(actor).sendMessage("你没有打开此菜单的权限。");
        permissions.add(FoliaMenuLinks.ADMIN_PERMISSION);
        permissions.remove(FoliaMenuLinks.MENU_PERMISSION);
        admin.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(Component.text("TeaNeko · 管理员菜单"), panel.title());
        assertEquals(27, panel.size());
        assertEquals(Set.of(11, 13, 15, 22), buttons.keySet());
        window.click(buttons, 11, ClickType.LEFT);
        window.click(buttons, 13, ClickType.LEFT);
        window.click(buttons, 15, ClickType.LEFT);
        verify(player).performCommand("teanekomc:itembrowser");
        verify(player).performCommand("teanekomc:menutemplate list");
        verify(player).performCommand("teanekomc:teaneko");
        permissions.remove(FoliaItemBrowser.PERMISSION);
        window.click(buttons, 11, ClickType.LEFT);
        window.click(buttons, 11, ClickType.RIGHT);
        verify(player, times(1)).performCommand("teanekomc:itembrowser");
        verify(player, never()).openBook(any(Book.class));
        verify(player, times(2)).sendMessage(Component.text("该入口的权限已变更，请重新打开菜单。", NamedTextColor.RED));
        permissions.remove(FoliaMenuEditorService.PERMISSION);
        admin.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(Set.of(15, 22), buttons.keySet());
        verify(scanner).getBeansWithAnnotation(FoliaMainMenuEntry.class);
    }

    @Test
    void everyAdminBookPageReturnsToTheProtectedMenu() throws Exception {
        permissions.addAll(Set.of(FoliaMenuLinks.ADMIN_PERMISSION, FoliaItemBrowser.PERMISSION,
                FoliaMenuEditorService.PERMISSION));
        new FoliaAdminMenuCommand(service).open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        for (int slot : List.of(11, 13, 15)) {
            window.click(buttons, slot, ClickType.RIGHT);
        }
        var opened = ArgumentCaptor.forClass(Book.class);
        verify(player, times(3)).openBook(opened.capture());
        assertEquals(List.of("模型预览", "菜单模板", "插件状态"),
                opened.getAllValues().stream().map(book -> text(book.title())).toList());
        for (var book : opened.getAllValues()) {
            for (var page : book.pages()) {
                assertEquals(ClickEvent.runCommand("/teanekomc:adminmenu"), page.children().getLast().clickEvent());
            }
        }
        permissions.remove(FoliaMenuLinks.GUIDE_PERMISSION);
        window.click(buttons, 13, ClickType.RIGHT);
        verify(player, times(3)).openBook(any(Book.class));
        verify(player, never()).performCommand(anyString());
    }

    @Test
    void exposesOnlyReadingFromGuideAndOpensTheCropBookWithWorkingChapters() throws Exception {
        openMain();
        window.click(buttons, 23, ClickType.RIGHT);
        window.click(buttons, 21, ClickType.LEFT);
        var guide = context.getBean(FoliaGuideCommand.class);
        guide.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(Set.of(11, 13, 15, 21, 23, 45, 49), buttons.keySet());
        window.click(buttons, 13, ClickType.LEFT);
        window.click(buttons, 21, ClickType.RIGHT);
        var opened = ArgumentCaptor.forClass(Book.class);
        verify(player, times(4)).openBook(opened.capture());
        assertEquals(Component.text("配方图鉴"), opened.getAllValues().getFirst().title());
        assertEquals(Component.text("随机传送"), opened.getAllValues().get(2).title());
        Book crop = opened.getValue();
        assertEquals(opened.getAllValues().get(1), crop);
        assertEquals(Component.text("杂交选育"), crop.title());
        var pages = crop.pages();
        assertEquals(9, pages.size());
        assertTrue(text(pages.get(3)).contains("花  麦"));
        assertTrue(text(pages.get(5)).contains("48 秒出苗"));
        assertTrue(text(pages.get(7)).contains("双尾麦种子 ×2 粒"));
        assertTrue(text(pages.get(7)).contains("猫尾穗 ×1 支"));
        assertTrue(text(pages.getLast()).contains("25% 卷尾 tt"));
        for (int i = 1; i < pages.size(); i++) {
            int destination = i + 1;
            assertTrue(pages.getFirst().children().stream()
                    .anyMatch(link -> ClickEvent.changePage(destination).equals(link.clickEvent())));
            var page = pages.get(i);
            assertTrue(page.children().stream().anyMatch(link -> ClickEvent.changePage(1).equals(link.clickEvent())));
            assertEquals(ClickEvent.runCommand("/teanekomc:guide"), page.children().getLast().clickEvent());
        }
        verify(player, never()).performCommand(anyString());
        window.click(buttons, 45, ClickType.LEFT);
        verify(player).performCommand("teanekomc:menu");
    }

    @Test
    void separatesDirectoryAndFeaturePermissionsEvenAfterOpening() throws Exception {
        openMain();
        permissions.remove(FoliaMenuLinks.GUIDE_PERMISSION);
        window.click(buttons, 23, ClickType.RIGHT);
        window.click(buttons, 21, ClickType.LEFT);
        openMain();
        assertFalse(buttons.containsKey(4));
        assertFalse(buttons.containsKey(21));
        assertTrue(buttons.containsKey(23));
        window.click(buttons, 23, ClickType.RIGHT);
        verify(player, never()).openBook(any(Book.class));
        verify(player, never()).performCommand(anyString());
        permissions.remove(FoliaMenuLinks.MENU_PERMISSION);
        permissions.add(FoliaMenuLinks.GUIDE_PERMISSION);
        permissions.remove(HomeService.PERMISSION);
        context.getBean(FoliaGuideCommand.class).open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(buttons.containsKey(45));
        assertFalse(buttons.containsKey(11));
        assertTrue(buttons.containsKey(21));
        openMain();
        verify(actor).sendMessage("你没有打开此菜单的权限。");
    }

    @Test
    void rejectsExtraArgumentsAndConsoleBeforeCreatingLayouts() throws Exception {
        var main = new FoliaMainMenuCommand(service);
        var admin = new FoliaAdminMenuCommand(service);
        var guide = context.getBean(FoliaGuideCommand.class);
        admin.open(data(), List.of("参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        main.open(data(), List.of("参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        guide.open(data(), List.of("参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        when(actor.player()).thenReturn(Optional.empty());
        admin.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        openMain();
        guide.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage("用法：/menu");
        verify(actor).sendMessage("用法：/adminmenu");
        verify(actor).sendMessage("请在游戏内打开管理员菜单。");
        verify(actor).sendMessage("用法：/guide");
        verify(actor).sendMessage("请在游戏内打开主菜单。");
        verify(actor).sendMessage("请在游戏内打开教程目录。");
        verifyNoInteractions(menus);
    }

    @Test
    void requiresASecondLeftClickForRandomTeleportAndSupportsCancel() throws Exception {
        openMain();
        window.click(buttons, 13, ClickType.LEFT);
        assertEquals(Set.of(21, 23), buttons.keySet());
        window.click(buttons, 21, ClickType.RIGHT);
        verify(player, never()).performCommand(anyString());
        window.click(buttons, 23, ClickType.LEFT);
        verify(player).performCommand("teanekomc:menu");
        openMain();
        window.click(buttons, 13, ClickType.LEFT);
        window.click(buttons, 21, ClickType.LEFT);
        verify(player).performCommand("teanekomc:rtp");
    }

    @Test
    void opensPersonalHomeListAndDispatchesOnlyTheSelectedDestination() throws Exception {
        var home = new HomeService.HomeSnapshot("farm", "世界", -0.2, 64, 5, 0, 0);
        when(homes.findAllHomes(reference.uuid())).thenReturn(CompletableFuture.completedFuture(List.of()))
                .thenReturn(CompletableFuture.completedFuture(List.of(home)));
        openMain();
        window.click(buttons, 11, ClickType.LEFT);
        assertEquals(Set.of(22, 47), buttons.keySet());
        openMain();
        window.click(buttons, 11, ClickType.LEFT);
        assertEquals(Set.of(0, 47, 49), buttons.keySet());
        window.click(buttons, 0, ClickType.RIGHT);
        verify(player, never()).performCommand(anyString());
        window.click(buttons, 0, ClickType.LEFT);
        verify(player).performCommand("teanekomc:home tp farm");
    }

    @Test
    void pagesOnlyVisibleOtherPlayersAndRejectsReplacedOrHiddenTargets() throws Exception {
        var targets = IntStream.range(0, 46).mapToObj(index ->
                new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家" + index, UUID.randomUUID())).toList();
        var names = new ArrayList<String>();
        names.add(reference.name());
        when(players.findOnline(reference.name())).thenReturn(Optional.of(reference));
        for (var target : targets) {
            names.add(target.name());
            when(players.findOnline(target.name())).thenReturn(Optional.of(target));
        }
        var first = targets.getFirst();
        var last = targets.getLast();
        when(players.visibleOnlinePlayerNames(player)).thenReturn(names);
        when(players.isOnline(first)).thenReturn(true);
        when(players.isOnline(last)).thenReturn(true);
        openMain();
        window.click(buttons, 15, ClickType.LEFT);
        var front = buttons;
        window.click(buttons, 53, ClickType.LEFT);
        assertEquals(Set.of(0, 45, 47, 49), buttons.keySet());
        window.click(buttons, 0, ClickType.RIGHT);
        verify(player).performCommand("teanekomc:tpa here " + last.uuid());
        window.click(front, 0, ClickType.LEFT);
        verify(player).performCommand("teanekomc:tpa " + first.uuid());
        when(players.isOnline(last)).thenReturn(false);
        window.click(buttons, 0, ClickType.LEFT);
        names.remove(first.name());
        window.click(front, 0, ClickType.RIGHT);
        verify(player, times(2)).performCommand(anyString());
        verify(player, times(2)).sendMessage(contains("已不可选"));
        when(players.visibleOnlinePlayerNames(player)).thenReturn(List.of(reference.name()));
        openMain();
        window.click(buttons, 15, ClickType.LEFT);
        assertEquals(Set.of(22, 47), buttons.keySet());
    }

    private void openMain() throws Exception {
        new FoliaMainMenuCommand(service).open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    private CommandData<FoliaCommandContext> data() {
        var command = mock(FoliaCommandContext.class);
        when(command.actor()).thenReturn(actor);
        return CommandData.<FoliaCommandContext>builder().rawData(command).build();
    }

    /** 读取当前页各行，点击事件单独断言。 */
    private static String text(Component component) {
        var result = new StringBuilder();
        if (component instanceof TextComponent literal) {
            result.append(literal.content());
        }
        component.children().forEach(child -> result.append(text(child)));
        return result.toString();
    }
}
