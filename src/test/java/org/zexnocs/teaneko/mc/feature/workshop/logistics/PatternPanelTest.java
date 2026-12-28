package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubPatterns.Pattern;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static net.kyori.adventure.text.format.NamedTextColor.GREEN;
import static net.kyori.adventure.text.format.NamedTextColor.RED;
import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.HUB;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 从中枢库存页操作样板，核对真实登记、选料和确认后各仓的实存。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class PatternPanelTest {
    private WorkshopFixture workshop;
    private MockedStatic<WorkshopIcons> icons;
    private LogisticsDisplay.Services services;
    private MachineRef hub;
    private FoliaMenuActionFixture actions;
    private Map<Integer, FoliaMenuButton> buttons;
    private Function<Player, Map<Integer, FoliaMenuButton>> redraw;
    private HubRecipes recipes;
    private Pattern fertilizer;
    private Pattern spruce;

    /** 用支持菜单元数据的物品副本替换简化样品，保留内存账本、真实入网和工坊事务。 */
    @BeforeEach
    void prepare(@TempDir Path directory) {
        workshop = new WorkshopFixture();
        hub = workshop.place(HUB, 0, 0);
        var stacks = new FoliaItemStackFixture();
        workshop.factory.reset();
        workshop.factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        workshop.factory.when(() -> ItemStack.deserializeBytes(any(byte[].class))).thenAnswer(call -> {
            var stack = stacks.restore(call.getArgument(0));
            var name = Component.text(stack.getType().name());
            when(stack.effectiveName()).thenReturn(name);
            return stack;
        });
        icons = mockStatic(WorkshopIcons.class);
        icons.when(() -> WorkshopIcons.icon(anyString(), any(Material.class), anyBoolean()))
                .thenAnswer(call -> ItemStack.of(call.getArgument(1, Material.class)));
        when(workshop.items.create(SILO, 1)).thenAnswer(call -> ItemStack.of(Material.BARREL));
        var world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(workshop.player.getWorld()).thenReturn(world);
        when(workshop.player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(true);
        when(workshop.execution.runForPlayer(eq(workshop.actor), any())).thenAnswer(call -> {
            Consumer<Player> send = call.getArgument(1);
            send.accept(workshop.player);
            return completedFuture(null);
        });

        recipes = mock(HubRecipes.class);
        fertilizer = new Pattern("teaneko:nitrophosphate", 1, List.of(StackSample.of(ItemStack.of(Material.GUNPOWDER)),
                StackSample.of(ItemStack.of(Material.BONE_MEAL))), StackSample.of(ItemStack.of(Material.SUGAR)), 3);
        var rack = StackSample.of(ItemStack.of(Material.SCAFFOLDING));
        var oak = new Pattern("teaneko:crop_rack", 1,
                List.of(StackSample.of(ItemStack.of(Material.OAK_FENCE_GATE)), fertilizer.output()), rack, 1);
        spruce = new Pattern("teaneko:crop_rack", 1,
                List.of(StackSample.of(ItemStack.of(Material.SPRUCE_FENCE_GATE)), fertilizer.output()), rack, 1);
        var choices = List.of(fertilizer, oak, spruce);
        when(recipes.choices()).thenReturn(choices);
        when(recipes.permits(any(), anyList())).thenAnswer(call -> {
            Pattern pattern = call.getArgument(0);
            return choices.contains(pattern) && pattern.inputs().equals(call.getArgument(1));
        });
        var craft = spy(new HubCraft(workshop, workshop.access, recipes, workshop.execution));
        actions = new FoliaMenuActionFixture(workshop.player, workshop.actor, UUID.randomUUID());
        var menus = FoliaMenuActionFixture.menus();
        var session = mock(FoliaMenuSession.class);
        when(session.id()).thenReturn(actions.session());
        when(menus.replaceForViewer(any(), eq(""), any())).thenReturn(completedFuture(session));
        when(menus.watchForViewer(eq(workshop.actor), eq(actions.session()), isNull(), any(), any()))
                .thenAnswer(call -> {
                    redraw = call.getArgument(4);
                    buttons = redraw.apply(workshop.player);
                    return completedFuture(null);
                });
        services = new LogisticsDisplay.Services(workshop, workshop.settings, mock(LogisticsService.class),
                new LogisticsText(directory.toString()), workshop.items, workshop.access, workshop.containers,
                workshop.execution, menus, craft);
    }

    @AfterEach
    void close() {
        if (icons != null) {
            icons.close();
        }
        if (workshop != null) {
            workshop.close();
        }
    }

    private void open() throws Exception {
        var window = new LogisticsPage.Window(services, hub, workshop.actor, null, true);
        var page = new LogisticsPage(window, LogisticsPanel::main, workshop.player);
        new SiloPanel(page).stocks();
        actions.click(page.buttons, 40, LEFT);
    }

    private MachineRef silo(int x, SiloStock stock) {
        var silo = workshop.place(SILO, x, 0);
        workshop.route(silo, new NetworkRoutes.Membership(hub.instanceId(), UUID.randomUUID()));
        workshop.data.get(silo).put(SiloStock.KEY, stock);
        return silo;
    }

    private Map<UUID, Pattern> registered() {
        return services.craft.view(hub, new NetworkRoutes(workshop, hub)).book().entries();
    }

    private void registerSpruce() throws Exception {
        actions.click(buttons, 8, LEFT);
        assertEquals(Material.SPRUCE_FENCE_GATE, actions.icon(buttons, 19).getType());
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 50, LEFT);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void chosenGateSurvivesInspectionAndRegisteringAfterRevocationGetsANewId(boolean textured) throws Exception {
        when(services.menus.hasMenuResources(workshop.player)).thenReturn(textured);
        open();
        registerSpruce();
        var id = registered().keySet().iterator().next();
        assertEquals(Map.of(id, spruce), registered());
        assertEquals(Material.SPRUCE_FENCE_GATE, actions.icon(buttons, 19).getType());
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 50, RIGHT);
        assertEquals(Map.of(id, spruce), registered());
        actions.click(buttons, 50, LEFT);
        assertTrue(registered().isEmpty());
        registerSpruce();
        var next = registered();
        assertFalse(next.containsKey(id));
        assertEquals(List.of(spruce), List.copyOf(next.values()));
    }

    @Test
    void losingRecipePermissionBlocksAnAlreadyDrawnRegistration() throws Exception {
        open();
        actions.click(buttons, 2, LEFT);
        actions.click(buttons, 37, LEFT);
        when(workshop.player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(false);
        workshop.beforeSubmit = () -> fail("失去配方权限的旧按钮不应提交登记。");
        actions.click(buttons, 50, LEFT);
        assertTrue(registered().isEmpty());
    }

    /** 卸载再加载没有改账。重绘须撤掉确认，已发出的旧点击也只能按原代次提交。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reloadingHubInvalidatesBothBookChangesWithoutARevisionChange(boolean revoke) throws Exception {
        open();
        if (revoke) {
            registerSpruce();
        } else {
            actions.click(buttons, 8, LEFT);
        }
        actions.click(buttons, 37, LEFT);
        var original = registered();
        var old = buttons;
        workshop.epochs.put(hub, 1L);
        assertFalse(redraw.apply(workshop.player).containsKey(50));
        actions.click(old, 50, LEFT);
        assertEquals(original, registered());
    }

    /** 中枢、目标或实际来源原地重载，均不能用相同库存与原修订恢复旧报价。 */
    @Test
    void reloadingAParticipantInvalidatesThePreviewEvenWithIdenticalStock() throws Exception {
        workshop.data.get(hub).put(LogisticsRecords.PATTERNS, new HubPatterns(Map.of(UUID.randomUUID(), fertilizer)));
        var target = silo(1, SiloStock.EMPTY);
        var powder = silo(2, new SiloStock(fertilizer.inputs().getFirst(), 1, null));
        silo(3, new SiloStock(fertilizer.inputs().getLast(), 1, null));
        for (var reloaded : List.of(hub, target, powder)) {
            open();
            previewFirstTarget();
            actions.click(buttons, 43, LEFT);
            var old = buttons;
            workshop.epochs.put(reloaded, 1L);
            assertFalse(redraw.apply(workshop.player).containsKey(50), reloaded::toString);
            actions.click(old, 50, LEFT);
            assertEquals(SiloStock.EMPTY, workshop.settings.stock(target));
        }
    }

    @Test
    void anUnreadableRetiredPatternIsRevocableByNumberWithoutRevealingItsContents() throws Exception {
        var id = UUID.randomUUID();
        var unreadable = new StackSample(1, "?", 64);
        var retired = new Pattern("private:retired", 1, List.of(unreadable), unreadable, 1);
        workshop.data.get(hub).put(LogisticsRecords.PATTERNS, new HubPatterns(Map.of(id, retired)));
        open();
        actions.click(buttons, 4, LEFT);
        assertEquals(Material.BARRIER, actions.icon(buttons, 9).getType());
        actions.click(buttons, 9, LEFT);
        assertFalse(buttons.containsKey(43));
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 50, LEFT);
        assertTrue(registered().isEmpty());
    }

    /** 先缺骨粉，再选异品和余位不足的仓。失败预览不能因补料自动恢复成可确认状态。 */
    @Test
    void missingInputsAndIncompatibleDestinationsOnlyExplainWhyTheyCannotBeConfirmed() throws Exception {
        workshop.data.get(hub).put(LogisticsRecords.PATTERNS, new HubPatterns(Map.of(UUID.randomUUID(), fertilizer)));
        silo(1, SiloStock.EMPTY);
        silo(2, new SiloStock(fertilizer.inputs().getFirst(), 1, null));
        int limit = new SiloStock(fertilizer.output(), 0, null).limit();
        silo(3, new SiloStock(fertilizer.output(), limit - 2, null));
        open();
        previewFirstTarget();
        var plain = PlainTextComponentSerializer.plainText();
        assertFalse(buttons.containsKey(43));
        var missing = services.labels.messages.format("hub.teaneko.pattern.missing", Map.of("amount", 1));
        assertTrue(actions.icon(buttons, 21).getItemMeta().lore().stream().map(plain::serialize).anyMatch(missing::equals));
        silo(4, new SiloStock(fertilizer.inputs().getLast(), 1, null));
        buttons = redraw.apply(workshop.player);
        assertFalse(buttons.containsKey(43));
        int slot = 10;
        for (String reason : List.of("wrong", "full")) {
            actions.click(buttons, slot++, LEFT);
            var expected = services.labels.messages.text("hub.teaneko.pattern." + reason);
            assertTrue(actions.icon(buttons, 25).getItemMeta().lore().stream().map(plain::serialize)
                    .anyMatch(expected::equals));
            assertFalse(buttons.containsKey(43));
        }
    }

    /** 按给定顺序登记，既保留真实修订，也能按原号撤回某条来源。 */
    private UUID register(Pattern pattern) throws Exception {
        var id = UUID.randomUUID();
        var result = WorkshopFixture.await(services.craft.register(hub, workshop.actor, id,
                workshop.revision(hub), workshop.loadEpoch(hub), pattern));
        assertEquals(Transfer.Status.COMMITTED, result.status());
        return id;
    }

    /** 第九仓先收基肥再供做架。另一种门排在前面，查上一步和关窗都不能代替做架确认。 */
    @Test
    void makingFertilizerReturnsToTheSelectedGateAndLeavesAllThreeUntilANewConfirmation() throws Exception {
        register(spruce);
        register(fertilizer);
        var rack = silo(1, SiloStock.EMPTY);
        for (int x : List.of(2, 7, 8)) {
            silo(x, SiloStock.EMPTY);
        }
        var product = silo(9, SiloStock.EMPTY);
        var oak = silo(3, new SiloStock(StackSample.of(ItemStack.of(Material.OAK_FENCE_GATE)), 2, null));
        var gate = silo(4, new SiloStock(spruce.inputs().getFirst(), 2, null));
        var powder = silo(5, new SiloStock(fertilizer.inputs().getFirst(), 2, null));
        var meal = silo(6, new SiloStock(fertilizer.inputs().getLast(), 2, null));
        open();
        previewFirstTarget();
        actions.click(buttons, 21, LEFT);
        assertEquals(Material.GUNPOWDER, actions.icon(buttons, 19).getType());
        assertEquals(Material.BONE_MEAL, actions.icon(buttons, 21).getType());
        actions.click(buttons, 49, LEFT);
        assertEquals(Material.SPRUCE_FENCE_GATE, actions.icon(buttons, 19).getType());
        actions.click(buttons, 9, LEFT);
        actions.click(buttons, 21, LEFT);
        actions.click(buttons, 17, LEFT);
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 48, LEFT);
        actions.click(buttons, 43, LEFT);
        var first = buttons;
        actions.click(first, 50, LEFT);
        actions.click(first, 50, LEFT);
        assertEquals(Material.SPRUCE_FENCE_GATE, actions.icon(buttons, 19).getType());
        assertEquals(Material.SCAFFOLDING, actions.icon(buttons, 25).getType());
        var current = services.labels.messages.format("hub.teaneko.stock.group_amount", Map.of("amount", 3));
        assertTrue(actions.icon(buttons, 21).getItemMeta().lore().stream()
                .map(PlainTextComponentSerializer.plainText()::serialize).anyMatch(current::equals),
                "回到原样板必须看到刚入仓的三件基肥。");
        assertFalse(buttons.containsKey(43));
        assertEquals(Material.BARREL, actions.icon(buttons, 9).getType(), "返回原样板后还须重新选仓。");
        actions.click(buttons, 49, LEFT);
        assertEquals(new SiloStock(fertilizer.output(), 3, null), workshop.settings.stock(product));
        assertEquals(SiloStock.EMPTY, workshop.settings.stock(rack));
        assertEquals(2, workshop.settings.stock(gate).amount());

        workshop.offline.add(gate);
        open();
        previewFirstTarget();
        assertFalse(buttons.containsKey(43), "缺云杉木栅栏门时不能借用橡木栅栏门。");
        workshop.offline.remove(gate);
        open();
        previewFirstTarget();
        var second = buttons;
        actions.click(second, 21, LEFT);
        assertSame(second, buttons, "已有基肥时，用料格只能查看。");
        actions.click(buttons, 43, LEFT);
        actions.click(buttons, 50, LEFT);
        assertEquals(1, workshop.settings.stock(powder).amount());
        assertEquals(1, workshop.settings.stock(meal).amount());
        assertEquals(2, workshop.settings.stock(oak).amount());
        assertEquals(1, workshop.settings.stock(gate).amount());
        assertEquals(2, workshop.settings.stock(product).amount());
        assertEquals(new SiloStock(spruce.output(), 1, null), workshop.settings.stock(rack));
    }

    /** 已画出的缺口也要按点击时的原授权、库存与登记号核对。 */
    @Test
    void aMissingIngredientCannotOpenARevokedSatisfiedOrUnauthorizedSource() throws Exception {
        register(spruce);
        var renamed = fertilizer.output().item(1);
        renamed.editMeta(meta -> meta.displayName(Component.text("另存的一批")));
        var other = new Pattern("test:renamed", 1, fertilizer.inputs(), StackSample.of(renamed), 3);
        when(recipes.choices()).thenReturn(List.of(spruce, fertilizer, other));
        when(recipes.permits(other, other.inputs())).thenReturn(true);
        register(other);
        silo(1, SiloStock.EMPTY);
        open();
        previewFirstTarget();
        var missing = buttons;
        actions.click(missing, 21, LEFT);
        assertSame(missing, buttons, "仅登记了改名异品时应保留缺料提示。");
        var id = register(fertilizer);
        open();
        previewFirstTarget();
        var stale = buttons;
        var stock = silo(2, new SiloStock(fertilizer.output(), 1, null));
        actions.click(stale, 21, LEFT);
        assertFalse(buttons.containsKey(19) && actions.icon(buttons, 19).getType() == Material.GUNPOWDER);

        workshop.offline.add(stock);
        open();
        previewFirstTarget();
        when(workshop.player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(false);
        actions.click(buttons, 21, LEFT);
        verify(workshop.player).closeInventory();
        when(workshop.player.hasPermission(FoliaItemBrowser.RECIPE_PERMISSION)).thenReturn(true);
        open();
        previewFirstTarget();
        var revoked = WorkshopFixture.await(services.craft.revoke(hub, workshop.actor, UUID.randomUUID(),
                workshop.revision(hub), workshop.loadEpoch(hub), id));
        assertEquals(Transfer.Status.COMMITTED, revoked.status());
        register(fertilizer);
        actions.click(buttons, 21, LEFT);
        assertFalse(buttons.containsKey(19) && actions.icon(buttons, 19).getType() == Material.GUNPOWDER,
                "重登同一配方后，旧格不能自动换到新登记号。");
    }

    /** 用两条同产物的有效登记和一条更早的做法，验证手选来源后只查一步。 */
    @Test
    void choosingBetweenTwoSourcesDoesNotOfferAnotherLevelOfRecipes() throws Exception {
        var redstone = StackSample.of(ItemStack.of(Material.REDSTONE));
        var alternative = new Pattern("test:alternative", 1, List.of(redstone), fertilizer.output(), 1);
        var earlier = new Pattern("test:earlier", 1, List.of(fertilizer.inputs().getFirst()), redstone, 1);
        register(spruce);
        register(fertilizer);
        for (var extra : List.of(alternative, earlier)) {
            when(recipes.permits(extra, extra.inputs())).thenReturn(true);
            register(extra);
        }
        when(recipes.choices()).thenReturn(List.of(spruce, fertilizer, alternative, earlier));
        silo(1, SiloStock.EMPTY);
        silo(2, SiloStock.EMPTY);
        open();
        previewFirstTarget();
        actions.click(buttons, 21, LEFT);
        actions.click(buttons, 10, LEFT);
        assertEquals(Material.REDSTONE, actions.icon(buttons, 19).getType());
        actions.click(buttons, 10, LEFT);
        var blocked = buttons;
        actions.click(blocked, 19, LEFT);
        assertSame(blocked, buttons, "来源预览不再追查更早的做法。");
        assertFalse(buttons.containsKey(43));
    }

    /** 未决停写会同步关闭操作权，不能把原号待核提示换成无权，也不能泄漏原预览的物料或位置。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void isolationOrRefusedLookupReportsOnlyTheOriginalOperation(boolean refused) throws Exception {
        workshop.data.get(hub).put(LogisticsRecords.PATTERNS, new HubPatterns(Map.of(UUID.randomUUID(), fertilizer)));
        silo(1, SiloStock.EMPTY);
        silo(2, new SiloStock(fertilizer.inputs().getFirst(), 1, null));
        silo(3, new SiloStock(fertilizer.inputs().getLast(), 1, null));
        open();
        previewFirstTarget();
        actions.click(buttons, 43, LEFT);
        doAnswer(call -> {
            var plan = call.getArgument(1, HubCraft.Plan.class);
            workshop.permitted = false;
            return refused ? failedFuture(new RejectedExecutionException("未获查询资格"))
                    : completedFuture(new Transfer(plan.opId(), 0, Transfer.Status.UNCERTAIN));
        }).when(services.craft).craft(eq(workshop.actor), any());
        actions.click(buttons, 50, LEFT);
        var plan = ArgumentCaptor.forClass(HubCraft.Plan.class);
        verify(services.craft).craft(eq(workshop.actor), plan.capture());
        var message = ArgumentCaptor.forClass(Component.class);
        verify(workshop.player).sendMessage(message.capture());
        assertEquals(services.labels.render("hub.teaneko.pattern.uncertain",
                Map.of("operation", plan.getValue().opId())).color(RED), message.getValue());
    }

    /** 让空仓排在最前，两个火药仓均足够开工，只有重看才能改用另一仓。 */
    @Test
    void aRefreshCannotSilentlyReplaceAnUnavailableSourceOrRepeatAConfirmedBatch() throws Exception {
        var target = silo(1, SiloStock.EMPTY);
        var powder = new SiloStock(fertilizer.inputs().getFirst(), 2, null);
        var first = silo(2, powder);
        var reserve = silo(3, powder);
        var bone = silo(4, new SiloStock(fertilizer.inputs().getLast(), 2, null));
        open();
        actions.click(buttons, 2, LEFT);
        actions.click(buttons, 37, LEFT);
        actions.click(buttons, 50, LEFT);
        previewFirstTarget();
        actions.click(buttons, 43, LEFT);
        var plain = PlainTextComponentSerializer.plainText();
        var firstDeposit = services.labels.messages.text("hub.teaneko.pattern.first");
        assertTrue(actions.icon(buttons, 25).getItemMeta().lore().stream().map(plain::serialize)
                .anyMatch(firstDeposit::equals), "预览须明确提醒空仓将首次定品。");
        var previous = buttons;
        workshop.offline.add(first);
        buttons = redraw.apply(workshop.player);
        assertFalse(buttons.containsKey(50));
        workshop.offline.remove(first);
        assertFalse(redraw.apply(workshop.player).containsKey(50), "失效的预览不能因原仓重新上线自动恢复。");
        workshop.offline.add(first);
        actions.click(previous, 50, LEFT);
        assertEquals(SiloStock.EMPTY, workshop.settings.stock(target));
        assertEquals(powder, workshop.settings.stock(reserve));
        assertEquals(2, workshop.settings.stock(bone).amount());

        open();
        previewFirstTarget();
        actions.click(buttons, 43, LEFT);
        // 原先排在前面的仓重新上线，没有参与新报价，不得改扣该仓或撤掉现有确认。
        workshop.offline.remove(first);
        workshop.epochs.put(first, 1L);
        var fresh = redraw.apply(workshop.player);
        actions.click(fresh, 50, RIGHT);
        assertEquals(SiloStock.EMPTY, workshop.settings.stock(target));
        clearInvocations(workshop.player);
        actions.click(fresh, 50, LEFT);
        var location = services.labels.render("logistics.teaneko.location",
                Map.of("world", "world", "x", 1, "y", 65, "z", 0));
        var delivered = services.labels.render("hub.teaneko.pattern.crafted", Map.of(
                "product", fertilizer.output().item(1).effectiveName(), "amount", 3, "location", location));
        verify(workshop.player).sendMessage(delivered.color(GREEN));
        actions.click(fresh, 50, LEFT);
        assertEquals(new SiloStock(fertilizer.output(), 3, null), workshop.settings.stock(target));
        assertEquals(powder, workshop.settings.stock(first));
        assertEquals(1, workshop.settings.stock(reserve).amount());
        assertEquals(1, workshop.settings.stock(bone).amount());
    }

    private void previewFirstTarget() throws Exception {
        actions.click(buttons, 9, LEFT);
    }
}
