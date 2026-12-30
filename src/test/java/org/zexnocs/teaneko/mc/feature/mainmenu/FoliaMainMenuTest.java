package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.scanner.BeanScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;
import org.zexnocs.teaneko.mc.feature.breeding.CropLabels;
import org.zexnocs.teaneko.mc.feature.breeding.CropTutorial;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.home.HomeService;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.command.FoliaAdminMenuCommand;
import org.zexnocs.teaneko.mc.feature.mainmenu.command.FoliaGuideCommand;
import org.zexnocs.teaneko.mc.feature.mainmenu.command.FoliaMainMenuCommand;
import org.zexnocs.teaneko.mc.feature.menueditor.FoliaMenuEditorService;
import org.zexnocs.teaneko.mc.feature.rtp.RtpMenuEntry;
import org.zexnocs.teaneko.mc.feature.rtp.RtpService;
import org.zexnocs.teaneko.mc.feature.tpa.TpaService;
import org.zexnocs.teaneko.view.GuideFormat;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;

/**
 * 通过 Spring 发现实际功能入口，验证玩家和管理员目录隔离、权限过滤、书页跳转与子菜单操作。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
class FoliaMainMenuTest {
    private final Player player = mock(Player.class);
    private Runnable visiblePlayersChanged;
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家", UUID.randomUUID());
    private final FoliaMenuActionFixture window = new FoliaMenuActionFixture(player, reference, UUID.randomUUID());
    private final FoliaMenuService menus = FoliaMenuActionFixture.menus();
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final IEasyDataService storage = mock(IEasyDataService.class);
    private final HomeService homes = new HomeService(execution, storage);
    private CompletionStage<Void> homeRefresh;
    private AutoCloseable homeWatch;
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

    @BeforeAll
    static void handbookIcons() {
        FoliaMenuTypeFixture.initialize();
        var item = mock(ItemType.class);
        for (var icon : List.of(Material.WRITABLE_BOOK, Material.ENCHANTED_BOOK, Material.WHEAT_SEEDS)) {
            doReturn(item).when(Registry.ITEM).get(icon.getKey());
        }
    }

    /** 保留真实注解、Bean 和作用域，只有材料注册表查询及库存展示由夹具接管。 */
    @BeforeEach
    void prepare(@TempDir Path directory) {
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("育种测试",
                Map.of("teaneko.mc.data-directory", directory.toString())));
        var beans = context.getBeanFactory();
        beans.registerSingleton("mainMenuService", service);
        beans.registerSingleton("menus", menus);
        beans.registerSingleton("players", players);
        beans.registerSingleton("homes", homes);
        var discovery = new ClassPathBeanDefinitionScanner(context, false);
        discovery.addIncludeFilter(new AnnotationTypeFilter(FoliaMainMenuEntry.class));
        var families = new AssignableTypeFilter(ICropFamily.class);
        var components = new AnnotationTypeFilter(org.springframework.stereotype.Component.class);
        discovery.addIncludeFilter((metadata, factory) -> families.match(metadata, factory)
                && components.match(metadata, factory));
        context.register(CropBreeding.class, CropLabels.class, FoliaGuideCommand.class);
        discovery.scan("org.zexnocs.teaneko.mc.feature");
        context.refresh();
        var stacks = new FoliaItemStackFixture();
        var entries = new HashMap<String, Pair<FoliaMainMenuEntry, Object>>();
        new BeanScanner(context).getBeansWithAnnotation(FoliaMainMenuEntry.class).forEach((name, bean) -> {
            var entry = mock(FoliaMainMenuEntry.class, delegatesTo(bean.first()));
            var material = mock(Material.class);
            when(material.isItem()).thenReturn(true);
            doReturn(material).when(entry).icon();
            entries.put(name, IndependentPair.of(entry, bean.second()));
            icons.put(bean.first().icon(), stacks.stack(material, 1, new HashMap<>()));
            icons.put(material, icons.get(bean.first().icon()));
        });
        when(scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class)).thenReturn(entries);
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(new java.io.File("build/test-classes/breeding-defaults"));
        service.initialize(plugin);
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
        when(players.watchVisiblePlayers(eq(reference.uuid()), any())).thenAnswer(call -> {
            visiblePlayersChanged = call.getArgument(1);
            return mock(AutoCloseable.class);
        });
        when(menus.watchForViewer(eq(reference), eq(window.session()), anyString(), any(), any())).thenAnswer(call -> {
            assertTrue(player.hasPermission(call.getArgument(2, String.class)));
            Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
            Function<Player, Map<Integer, FoliaMenuButton>> layout = call.getArgument(4);
            Runnable refresh = () -> buttons = IFoliaInventoryMenu.snapshotSlots(panel.size(), layout.apply(player));
            subscribe.apply(refresh);
            refresh.run();
            return CompletableFuture.completedFuture(null);
        });
        when(menus.watchForViewer(eq(reference), eq(window.session()), anyString(), any(), any(), any()))
                .thenAnswer(call -> {
                    assertTrue(player.hasPermission(call.getArgument(2, String.class)));
                    Function<Runnable, AutoCloseable> subscribe = call.getArgument(3);
                    Supplier<CompletionStage<Object>> read = call.getArgument(4);
                    BiFunction<Player, Object, Map<Integer, FoliaMenuButton>> layout = call.getArgument(5);
                    Runnable refresh = () -> homeRefresh = read.get().thenAccept(data ->
                            buttons = IFoliaInventoryMenu.snapshotSlots(panel.size(), layout.apply(player, data)));
                    if (homeWatch != null) {
                        homeWatch.close();
                    }
                    homeWatch = subscribe.apply(refresh);
                    refresh.run();
                    return homeRefresh;
                });
        when(menus.update(eq(reference), eq(window.session()), anyMap())).thenAnswer(call -> {
            buttons = IFoliaInventoryMenu.snapshotSlots(panel.size(), call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                .thenAnswer(call -> stacks.restore(call.getArgument(0)));
        factory.when(() -> ItemStack.of(any(Material.class))).thenAnswer(call ->
                icons.computeIfAbsent(call.getArgument(0), material -> stacks.stack(material, 1, new HashMap<>())));
    }

    @AfterEach
    void close() {
        if (factory != null) {
            factory.close();
        }
        service.close();
        homes.close();
        context.close();
    }

    @Test
    void playerArtworkKeepsPermissionFilteredSlotsAndDoesNotReachGuideOrAdmin() throws Exception {
        when(menus.hasMenuResources(player)).thenReturn(true);
        openMain();
        assertEquals(Set.of(11, 13, 15, 21, 23, 49), buttons.keySet());
        assertEquals(Key.key("teaneko:menu/main_menu"), panel.title().children().getFirst().font());
        assertEquals("TeaNeko · 主菜单", text(panel.title().children().getLast()));
        permissions.remove(FoliaItemBrowser.RECIPE_PERMISSION);
        openMain();
        assertEquals(Set.of(11, 13, 15, 21, 49), buttons.keySet());
        service.open(actor, true).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(Component.text("教程目录"), panel.title());
        permissions.addAll(Set.of(FoliaMenuLinks.ADMIN_PERMISSION, FoliaItemBrowser.PERMISSION));
        service.openAdmin(actor).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(Component.text("TeaNeko · 管理员菜单"), panel.title());
    }

    @Test
    void usesDeclaredSlotsDescriptionsAndPermissionsWithoutScanningOnClicks() throws Exception {
        openMain();
        var playerSlots = Set.of(11, 13, 15, 21, 23, 49);
        assertEquals(playerSlots, buttons.keySet());
        assertEquals(54, panel.size());
        assertEquals(Component.text("TeaNeko · 主菜单"), panel.title());
        var icon = icons.get(Material.CRAFTING_TABLE).getItemMeta();
        verify(icon).itemName(Component.text("配方图鉴", NamedTextColor.GOLD));
        verify(icon).lore(argThat(lines -> lines != null && lines.size() == 5
                && text(lines.getFirst()).contains("插件物品") && text(lines.getLast()).contains("右键")));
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
    void mainAndGuideOpenTheSameShelfAndKeepSingleBooksDirectlyReadable() throws Exception {
        openMain();
        window.click(buttons, 23, ClickType.RIGHT);
        window.click(buttons, 21, ClickType.LEFT);
        assertEquals(Component.text("杂交选育 · 选择手册"), panel.title());
        assertEquals(Set.of(11, 13, 15, 18, 22), buttons.keySet());
        window.click(buttons, 11, ClickType.LEFT);
        var guide = context.getBean(FoliaGuideCommand.class);
        guide.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(Set.of(11, 13, 15, 21, 23, 45, 49), buttons.keySet());
        window.click(buttons, 13, ClickType.LEFT);
        window.click(buttons, 21, ClickType.RIGHT);
        assertEquals(Component.text("杂交选育 · 选择手册"), panel.title());
        window.click(buttons, 11, ClickType.RIGHT);
        var opened = ArgumentCaptor.forClass(Book.class);
        verify(player, times(4)).openBook(opened.capture());
        var recipe = opened.getAllValues().getFirst();
        assertEquals(Component.text("配方图鉴"), recipe.title());
        var recipePages = recipe.pages().stream().map(FoliaMainMenuTest::text).toList();
        assertTrue(recipePages.getFirst().contains("第一盆双尾麦"));
        String lookup = recipePages.get(1);
        assertTrue(lookup.contains("「机器」里左键栽培盆\n查看做法"));
        assertTrue(lookup.contains("「产物」里右键猫尾穗\n查看用途"));
        assertTrue(recipePages.get(2).contains("九格"));
        assertTrue(recipePages.get(3).contains("猫尾穗、泥土、堆肥桶"));
        assertTrue(recipePages.get(4).contains("木桶或单箱"));
        assertTrue(recipePages.get(5).contains("全网收一次"));
        assertTrue(recipePages.get(6).contains("用猫猫科技扳手\n右键机器，拆回背包。"));
        assertEquals(Component.text("随机传送"), opened.getAllValues().get(2).title());
        Book crop = opened.getValue();
        assertEquals(opened.getAllValues().get(1), crop);
        assertEquals(Component.text("基础教程手册"), crop.title());
        var pages = crop.pages();
        assertEquals(9, pages.size());
        assertTrue(text(pages.get(1)).contains("做两次，共得六份"));
        var materials = text(pages.get(2)).replace("\n", "");
        assertTrue(materials.contains("任意栅栏门加一份硝磷基肥，合成杂交架"));
        assertTrue(materials.contains("余肥一份再开一块田，一份配另一扇门做架"));
        assertTrue(materials.contains("/recipes"));
        var layout = text(pages.get(3));
        assertTrue(layout.contains("麦南先放一副杂交架"));
        assertTrue(layout.contains("架  空　上北·双架\n花  麦　共四块田\n空  架　斜角供粉"));
        assertTrue(layout.contains("花北再添架"));
        assertTrue(text(pages.get(4)).contains("50% 出苗"));
        assertTrue(text(pages.get(4)).contains("双尾麦占 20%"));
        assertTrue(text(pages.get(5)).contains("右键"));
        assertTrue(text(pages.get(5)).contains("确认"));
        assertTrue(text(pages.get(6)).contains("左键"));
        assertTrue(text(pages.get(6)).contains("可能一粒都没有"));
        assertTrue(text(pages.get(7)).contains("属性图鉴"));
        assertTrue(text(pages.getLast()).contains("取回一粒退化种"));
        for (int i = 1; i < pages.size(); i++) {
            int destination = i + 1;
            assertTrue(pages.getFirst().children().stream()
                    .anyMatch(link -> ClickEvent.changePage(destination).equals(link.clickEvent())));
            var page = pages.get(i);
            assertTrue(page.children().stream().anyMatch(link -> ClickEvent.changePage(1).equals(link.clickEvent())));
            assertEquals(ClickEvent.runCommand("/teanekomc:guide breeding"), page.children().getLast().clickEvent());
        }
        verify(player, never()).performCommand(anyString());
        window.click(buttons, 18, ClickType.LEFT);
        verify(player).performCommand("teanekomc:guide");
        guide.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        window.click(buttons, 45, ClickType.LEFT);
        verify(player).performCommand("teanekomc:menu");
    }

    @Test
    void openShelfReadsTheLatestForecastTraitsAndPairings() throws Exception {
        var guide = context.getBean(FoliaGuideCommand.class);
        var tutorial = context.getBean(CropTutorial.class);
        var breeding = context.getBean(CropBreeding.class);
        var previous = tutorial.volumes();
        assertSame(previous, tutorial.volumes());
        var previousEffects = previous.get(1).chapters().stream().map(page -> page.body())
                .collect(Collectors.joining("\n"));
        assertTrue(previousEffects.contains("出苗率 ×0.85"));
        assertTrue(previousEffects.contains("出苗率 ×1.2\n新品种分配后 ×0.7"));
        assertTrue(previousEffects.contains("最多提高 30%"));
        guide.open(data(), List.of("breeding")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        var mapper = JsonMapper.builder().build();
        ObjectNode root;
        try (var input = getClass().getResourceAsStream("/" + HybridConfig.RESOURCE)) {
            root = (ObjectNode) mapper.readTree(Objects.requireNonNull(input));
        }
        var formula = (ObjectNode) root.at("/rules/formula");
        formula.put("r0", 0.25);
        formula.set("U", mapper.readTree("""
                ["*",0.07,"E"]
                """));
        for (var row : root.required("species")) {
            if ("teaneko:cat_tail".equals(row.required("id").asString())) {
                ((ObjectNode) row).put("base", 0.12);
            }
            if ("teaneko:fire_wheat".equals(row.required("id").asString())) {
                ((ObjectNode) row).putObject("boosts").put("spring", 0.13);
            }
        }
        var before = breeding.snapshot();
        breeding.publish(before, before.prepare(mapper.writeValueAsBytes(root)));
        window.click(buttons, 11, ClickType.LEFT);
        var books = ArgumentCaptor.forClass(Book.class);
        verify(player).openBook(books.capture());
        String timing = text(books.getValue().pages().get(4));
        assertTrue(timing.contains("25% 出苗"), timing);
        assertTrue(timing.contains("双尾麦占 12%"), timing);
        assertTrue(timing.contains("合计每次有 3% 机会"), timing);
        var current = tutorial.volumes();
        assertSame(current, tutorial.volumes());
        guide.open(data(), List.of("breeding")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        window.click(buttons, 13, ClickType.LEFT);
        verify(player, times(2)).openBook(books.capture());
        String traits = books.getValue().pages().stream().map(FoliaMainMenuTest::text)
                .collect(Collectors.joining("\n"));
        assertTrue(traits.contains("最多提高 21%"), traits);
        assertTrue(traits.contains("按基础率增 39%"), traits);
        assertFalse(traits.contains("血统"));
        assertFalse(traits.contains("teaneko:fire_wheat"));
        guide.open(data(), List.of("breeding")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        window.click(buttons, 15, ClickType.LEFT);
        verify(player, times(3)).openBook(books.capture());
        String twin = books.getValue().pages().stream().map(FoliaMainMenuTest::text)
                .filter(page -> page.startsWith("双尾麦 · 1 阶")).findFirst().orElseThrow();
        assertTrue(twin.contains("每次检测有 3% 机会"), twin);

        formula.put("r", 0);
        formula.put("q", 0);
        var next = breeding.snapshot();
        breeding.publish(next, next.prepare(mapper.writeValueAsBytes(root)));
        var latest = tutorial.volumes();
        assertTrue(latest.getFirst().chapters().get(3).body().contains("目前无法出苗"));
        assertTrue(latest.getLast().chapters().stream().anyMatch(page -> page.title().equals("双尾麦 · 1 阶")
                && page.body().replace("\n", "").contains("暂时没有能育出该品种的配对") && !page.body().contains("%")));
        var notes = latest.get(1).chapters();
        assertTrue(notes.stream().anyMatch(page -> page.title().equals("繁花")
                && !page.body().contains("×") && page.body().contains("杂交架")));
        assertFalse(notes.stream().anyMatch(page -> page.body().contains("按基础率增")));
        verify(scanner, times(1)).getBeansWithAnnotation(FoliaMainMenuEntry.class);
    }

    @Test
    void readsAllTraitsAndPlantsAndReturnsToEachSourceIndex() throws Exception {
        var guide = context.getBean(FoliaGuideCommand.class);
        guide.open(data(), List.of("breeding")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        window.click(buttons, 13, ClickType.LEFT);
        guide.open(data(), List.of("breeding")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        window.click(buttons, 15, ClickType.LEFT);
        var books = ArgumentCaptor.forClass(Book.class);
        verify(player, times(2)).openBook(books.capture());
        var attributes = books.getAllValues().getFirst();
        assertEquals(Component.text("属性图鉴"), attributes.title());
        var chapters = context.getBean(CropTutorial.class).volumes().get(1).chapters();
        var traitPages = verifyBreedingChapters(attributes, 2, chapters.stream().map(page -> page.title()).toList());
        assertTrue(traitPages.keySet().containsAll(List.of("阶位与潜力", "生长与产量", "抗性与结籽", "特殊属性")));
        String traits = String.join("\n", traitPages.values());
        assertTrue(traitPages.get("早熟").contains("与晚熟互斥"));
        assertTrue(traitPages.get("瘪籽").contains("与结实互斥"));
        assertTrue(traits.contains("结籽减少 10 个百分点"));
        assertTrue(traits.contains("2 级  有种时 40% 加一粒"));
        assertTrue(traits.contains("3 级  有种时 60% 加一粒"));
        assertTrue(traits.contains("邻架等待减 3 秒"));
        assertTrue(traits.contains("卷尾外观"));
        for (int chance : List.of(30, 35, 40, 45, 50, 65)) {
            assertTrue(traits.contains("单方入选 " + chance + "%"));
        }
        assertFalse(traits.contains("纺线花"));
        assertFalse(traits.contains("血统"));
        var atlas = books.getValue();
        assertEquals(Component.text("植物图鉴"), atlas.title());
        var breeding = context.getBean(CropBreeding.class);
        var labels = context.getBean(CropLabels.class);
        var titles = breeding.seedKeys().stream().map(breeding::species)
                .sorted(Comparator.comparingInt(CropSpecies::tier).thenComparing(CropSpecies::name))
                .map(species -> species.name() + " · " + species.tier() + " 阶").toList();
        var plants = verifyBreedingChapters(atlas, 3, titles);
        for (var key : breeding.seedKeys()) {
            var species = breeding.species(key);
            var page = plants.get(species.name() + " · " + species.tier() + " 阶");
            assertNotNull(page, key.asString());
            assertTrue(page.contains("复种用" + species.seedName()));
            assertTrue(page.contains("产物为" + species.product().name()));
            for (var hint : species.hints()) {
                assertTrue(page.contains(hint), page);
            }
            var declaration = breeding.snapshot().config().species().get(key);
            boolean hybrid = species.tier() > 0 && species.starter() == null
                    && (declaration == null || declaration.binding().firstRecipe() == null);
            assertEquals(hybrid, page.contains("三项由亲本决定"), page);
            assertFalse(page.contains("血统"));
            for (var trait : species.traits().enabled()) {
                String name = labels.traitName(trait.id());
                if (trait.pool() == CropTrait.Pool.COMMON) {
                    assertTrue(traitPages.containsKey(name), name);
                }
            }
            for (var trait : species.traits().plants()) {
                String name = labels.traitName(trait.id());
                String forms = species.form().normal() + " → " + species.form().curled();
                assertTrue(page.contains(forms + "（") && page.contains(name));
                var description = traitPages.get(species.name() + " · " + name);
                assertNotNull(description, name);
                assertTrue(description.contains(forms + " · 最高 " + trait.max() + " 级"));
                assertTrue(description.contains("单方入选 " + trait.inheritance() + "%"));
            }
        }
        assertTrue(plants.get("双尾麦 · 1 阶").contains("猫尾穗能做栽培盆"));
        assertTrue(plants.get("凝胶花 · 1 阶").contains("胶珠能合成黏液球"));
        assertTrue(plants.get("火绒麦 · 1 阶").contains("火绒穗留作材料"));
        assertTrue(plants.get("骨绒菊 · 1 阶").contains("骨绒球留作材料"));
        assertTrue(plants.get("夜苔 · 0 阶").contains("击败普通僵尸"));
        assertTrue(plants.get("蘑菇 · 0 阶").contains("种下红蘑菇"));
        assertTrue(plants.get("萤石苗 · 0 阶").contains("种下萤石粉"));
        String orchid = plants.get("蛛瞳兰 · 1 阶");
        assertEquals(List.of("蛛瞳兰 · 1 阶"), atlas.pages().stream()
                .filter(page -> page.children().stream().anyMatch(child ->
                        (GuideFormat.BODY + "spider_orchid_seed").equals(child.insertion())))
                .map(page -> text(page).lines().findFirst().orElseThrow()).toList());
        assertTrue(orchid.contains("首粒只在工作台合成") && orchid.contains("猫尾穗和发酵蜘蛛眼"), orchid);
        assertTrue(orchid.contains("复种用蜘蛛种子") && orchid.contains("产物为梦丝茧"), orchid);
        String mirror = plants.get("镜盘葵 · 1 阶");
        assertTrue(mirror.contains("每次检测有 3.28% 机会") && mirror.contains("并列最高"), mirror);
        assertTrue(mirror.contains("金蒲公英") && mirror.contains("向日葵")
                && mirror.contains("萤石苗") && mirror.contains("铃兰"), mirror);
        String wheat = plants.get("浮囊麦 · 1 阶");
        assertTrue(wheat.contains("海带 × 小麦\n每次检测有 3.28% 机会"), wheat);
        assertTrue(wheat.contains("另试海带×马铃薯 2.57%"), wheat);
        verifyWoodPage(plants, "木芯草", 2, "云杉木芯", "火绒麦 × 凝胶花", "0.74%");
        verifyWoodPage(plants, "竹节草", 2, "丛林木芯", "蜜潮芦 × 火绒麦", "0.74%");
        verifyWoodPage(plants, "橡树苗", 3, "橡木芯", "柳树苗 × 木芯草", "0.16%");
        verifyWoodPage(plants, "白桦树苗", 3, "白桦木芯", "樱花树苗 × 柳树苗", "0.11%");
        verifyWoodPage(plants, "樱花树苗", 3, "樱花木芯", "橡树苗 × 柳树苗", "0.11%");
        verifyWoodPage(plants, "柳树苗", 3, "杨木芯", "竹节草 × 木芯草", "0.4%");
        verify(player, never()).performCommand(anyString());
    }

    /** 核对书页上玩家实际读到的种源和收成。推荐应在全部合法亲本中取每检最高的一对。 */
    private static void verifyWoodPage(Map<String, String> plants, String species, int tier, String product,
                                       String parents, String chance) {
        var title = species + " · " + tier + " 阶";
        var page = plants.get(title);
        assertNotNull(page, title);
        assertTrue(page.contains(parents + "\n每次检测有 " + chance + " 机会"), page);
        assertTrue(page.contains("基础 " + (tier == 2 ? 240 : 280) + " 秒，可浮动\n三项由亲本决定"), page);
        assertTrue(page.contains("复种用" + species + "种子"), page);
        assertTrue(page.contains("产物为" + product), page);
        assertFalse(page.contains("teaneko:") || page.contains("WOOD"), page);
    }

    /** 按玩家看到的次序核对目录、前后翻页、正文返回和选册动作，同时校验图文阅读用的页标。 */
    private static Map<String, String> verifyBreedingChapters(Book book, int volume, List<String> titles) {
        int capacity = GuideFormat.CHAPTERS_PER_INDEX;
        int indexes = Math.ceilDiv(titles.size(), capacity);
        var pages = book.pages();
        assertEquals(indexes + titles.size(), pages.size());
        var format = new GuideFormat("breeding", volume, indexes);
        var chapters = new LinkedHashMap<String, String>();
        for (int i = 0; i < pages.size(); i++) {
            var page = pages.get(i);
            assertEquals(format.marker(i + 1), page.insertion());
            var links = new ArrayList<Map.Entry<String, ClickEvent>>();
            if (i < indexes) {
                for (int j = i * capacity; j < Math.min((i + 1) * capacity, titles.size()); j++) {
                    links.add(Map.entry((j + 1) + ". " + titles.get(j), ClickEvent.changePage(indexes + j + 1)));
                }
                if (i > 0) {
                    links.add(Map.entry("[上页]", ClickEvent.changePage(i)));
                }
                if (i + 1 < indexes) {
                    links.add(Map.entry("[下页]", ClickEvent.changePage(i + 2)));
                }
            } else {
                int chapter = i - indexes;
                var title = titles.get(chapter);
                var body = text(page);
                assertEquals(title, body.lines().findFirst().orElseThrow());
                assertNull(chapters.put(title, body));
                links.add(Map.entry("[章节]", ClickEvent.changePage(chapter / capacity + 1)));
            }
            links.add(Map.entry("[选手册]", ClickEvent.runCommand("/teanekomc:guide breeding")));
            var actual = page.children().stream().filter(link -> link.clickEvent() != null)
                    .map(link -> Map.entry(text(link), link.clickEvent())).toList();
            assertEquals(links, actual, "书页 " + (i + 1));
        }
        return chapters;
    }

    @Test
    void reopeningACollectionChecksPermissionsAndNeverExecutesOtherEntries() throws Exception {
        var guide = context.getBean(FoliaGuideCommand.class);
        guide.open(data(), List.of("breeding")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        permissions.remove(FoliaMenuLinks.GUIDE_PERMISSION);
        window.click(buttons, 13, ClickType.LEFT);
        guide.open(data(), List.of("breeding")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage("你没有打开此菜单的权限。");
        permissions.add(FoliaMenuLinks.GUIDE_PERMISSION);
        for (var id : List.of("recipes", "models", "adminmenu")) {
            guide.open(data(), List.of(id)).toCompletableFuture().get(1, TimeUnit.SECONDS);
        }
        verify(actor, times(3)).sendMessage("用法：/guide [手册组]");
        verify(player, never()).openBook(any(Book.class));
        verify(player, never()).performCommand(anyString());
    }

    @Test
    void separatesDirectoryAndFeaturePermissionsEvenAfterOpening() throws Exception {
        openMain();
        permissions.remove(FoliaMenuLinks.GUIDE_PERMISSION);
        window.click(buttons, 23, ClickType.RIGHT);
        window.click(buttons, 21, ClickType.LEFT);
        openMain();
        assertEquals(Set.of(11, 13, 15, 23, 49), buttons.keySet());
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
        admin.open(FoliaCommandFixture.data(FoliaAdminMenuCommand.class, actor), List.of("参数"))
                .toCompletableFuture().get(1, TimeUnit.SECONDS);
        main.open(FoliaCommandFixture.data(FoliaMainMenuCommand.class, actor), List.of("参数"))
                .toCompletableFuture().get(1, TimeUnit.SECONDS);
        guide.open(data(), List.of("参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        when(actor.player()).thenReturn(Optional.empty());
        admin.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        openMain();
        guide.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage("用法：/menu");
        verify(actor).sendMessage("用法：/adminmenu");
        verify(actor).sendMessage("请在游戏内打开管理员菜单。");
        verify(actor).sendMessage("用法：/guide [手册组]");
        verify(actor).sendMessage("请在游戏内打开主菜单。");
        verify(actor).sendMessage("请在游戏内打开教程目录。");
        verifyNoInteractions(menus);
    }

    @Test
    void navigationUsesStartupOverridesAndRetainsTheOriginalStaticCalls(@TempDir Path directory) throws Exception {
        var file = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("menu-navigation.json");
        Files.writeString(file, """
                {"menu.teaneko.back":"回到目录","menu.teaneko.open_failed":"当前入口不可用"}
                """);
        var entry = new RtpMenuEntry(menus, directory.toString());
        Files.writeString(file, "{}");
        openMain();
        var activation = new FoliaMenuButton(ItemStack.of(Material.COMPASS), entry::open);
        window.click(Map.of(13, activation), 13, ClickType.LEFT);
        assertEquals(Component.text("回到目录", NamedTextColor.GREEN), window.icon(buttons, 23).getItemMeta().itemName());
        when(player.performCommand("teanekomc:menu")).thenReturn(false);
        window.click(buttons, 23, ClickType.LEFT);
        verify(player).sendMessage(Component.text("当前入口不可用", NamedTextColor.RED));
        var defaults = Map.of(23, FoliaMenuLinks.back());
        assertEquals(Component.text("返回主菜单", NamedTextColor.GREEN), window.icon(defaults, 23).getItemMeta().itemName());
        FoliaMenuLinks.run(player, "menu");
        verify(player).sendMessage(Component.text("该功能暂时无法打开，请稍后再试。", NamedTextColor.RED));
    }

    @Test
    void requiresASecondLeftClickForRandomTeleportAndSupportsCancel() throws Exception {
        openMain();
        window.click(buttons, 13, ClickType.LEFT);
        assertEquals(Set.of(21, 23), buttons.keySet());
        assertEquals("确认随机传送", text(window.icon(buttons, 21).getItemMeta().itemName()));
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
        var records = new HashMap<String, HomeService.HomeSnapshot>();
        var data = mock(IEasyDataDto.class);
        var write = mock(IEasyDataDtoTaskConfig.class);
        var owner = reference.uuid();
        when(execution.supplyAsync(any())).thenAnswer(call -> {
            Supplier<?> work = call.getArgument(0);
            return CompletableFuture.completedFuture(work.get());
        });
        when(storage.getEasyData(any(), eq(owner.toString()))).thenReturn(data);
        when(data.get("max-homes", Integer.class, HomeService.DEFAULT_HOME_LIMIT)).thenReturn(3);
        when(data.keySet()).thenAnswer(call -> List.copyOf(records.keySet()));
        when(data.has(anyString())).thenAnswer(call -> records.containsKey(call.getArgument(0)));
        when(data.get(anyString(), eq(HomeService.HomeSnapshot.class)))
                .thenAnswer(call -> records.get(call.getArgument(0)));
        when(data.getTaskConfig(anyString())).thenReturn(write);
        when(write.set(anyString(), any(HomeService.HomeSnapshot.class))).thenAnswer(call -> {
            records.put(call.getArgument(0), call.getArgument(1));
            return write;
        });
        when(write.remove(anyString())).thenAnswer(call -> {
            records.remove(call.getArgument(0));
            return write;
        });
        when(write.pushWithFuture()).thenAnswer(call -> new TaskFuture<ITaskResult<Void>>(
                mock(ILogger.class), "家目录写入", CompletableFuture.completedFuture(null)));
        openMain();
        window.click(buttons, 11, ClickType.LEFT);
        assertEquals(Set.of(22, 47), buttons.keySet());
        saveHomeAndRefresh("base", 1);
        assertEquals(Set.of(0, 47, 49), buttons.keySet());
        saveHomeAndRefresh("farm", 7);
        assertEquals("farm", text(window.icon(buttons, 1).getItemMeta().itemName()));
        assertTrue(homes.deleteHome(owner, "base").toCompletableFuture().get(1, TimeUnit.SECONDS));
        homeRefresh.toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(Set.of(1, 47, 49), buttons.keySet());
        saveHomeAndRefresh("dock", 4);
        assertFalse(buttons.containsKey(0));
        assertEquals("dock", text(window.icon(buttons, 2).getItemMeta().itemName()));
        saveHomeAndRefresh("farm", -0.2);
        assertEquals("世界 · -1, 64, 5", text(window.icon(buttons, 1).getItemMeta().lore().getFirst()));
        window.click(buttons, 1, ClickType.RIGHT);
        verify(player, never()).performCommand(anyString());
        window.click(buttons, 1, ClickType.LEFT);
        verify(player).performCommand("teanekomc:home tp farm");
    }

    /** 由真实保存通知触发目录重读，测试本身不直接调用重绘。 */
    private void saveHomeAndRefresh(String name, double x) throws Exception {
        var previous = homeRefresh;
        homes.saveHome(reference.uuid(), name, "世界", x, 64, 5, 0, 0).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertNotSame(previous, homeRefresh);
        homeRefresh.toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @Test
    void refreshKeepsVisiblePlayerPositionsAndRebindsTheCurrentConnection() throws Exception {
        var anna = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Anna", UUID.randomUUID());
        var ben = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Ben", UUID.randomUUID());
        var alex = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Alex", UUID.randomUUID());
        var names = new ArrayList<>(List.of(anna.name(), ben.name()));
        when(players.visibleOnlinePlayerNames(player)).thenReturn(names);
        for (var target : List.of(anna, ben, alex)) {
            when(players.findOnline(target.name())).thenReturn(Optional.of(target));
        }
        openMain();
        window.click(buttons, 15, ClickType.LEFT);
        assertEquals("Ben", text(window.icon(buttons, 1).getItemMeta().itemName()));
        names.remove(anna.name());
        visiblePlayersChanged.run();
        assertEquals(Set.of(1, 47, 49), buttons.keySet());
        names.addFirst(alex.name());
        visiblePlayersChanged.run();
        assertEquals(Set.of(1, 2, 47, 49), buttons.keySet());
        assertEquals("Alex", text(window.icon(buttons, 2).getItemMeta().itemName()));
        var rejoined = new FoliaOnlinePlayerRef(ben.uuid(), ben.name(), UUID.randomUUID());
        when(players.findOnline(ben.name())).thenReturn(Optional.of(rejoined));
        when(players.isOnline(rejoined)).thenReturn(true);
        visiblePlayersChanged.run();
        window.click(buttons, 1, ClickType.LEFT);
        verify(player).performCommand("teanekomc:tpa " + ben.uuid());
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
        var second = buttons;
        names.remove(last.name());
        visiblePlayersChanged.run();
        assertFalse(buttons.containsKey(45));
        assertTrue(buttons.containsKey(44));
        names.add(last.name());
        visiblePlayersChanged.run();
        assertEquals(second.keySet(), buttons.keySet());
        window.click(buttons, 45, ClickType.LEFT);
        assertEquals(first.name(), text(window.icon(buttons, 0).getItemMeta().itemName()));
        window.click(buttons, 53, ClickType.LEFT);
        assertEquals(last.name(), text(window.icon(buttons, 0).getItemMeta().itemName()));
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
        visiblePlayersChanged.run();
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
