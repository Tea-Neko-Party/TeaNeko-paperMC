package org.zexnocs.teaneko.mc.feature.workshop.machine;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopSites;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;

/**
 * 从管理员物品目录到工坊实物，核对未开放机器的身份、外观、拆回和授权提示。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class MachineContentTest {
    private static final Set<NamespacedKey> MACHINES = Stream.of(
            "seed_cabinet", "transporter", "storage_interface", "relay_post",
            "power_furnace", "smelter", "energy_box", "stone_generator", "press", "order_desk", "assembler",
            "seedling_sorter", "powered_planter", "auto_planter")
            .map(id -> new NamespacedKey("teaneko", id)).collect(Collectors.toUnmodifiableSet());

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        for (var material : List.of(Material.GLASS, Material.BARREL,
                Material.HOPPER, Material.CHEST, Material.LIGHTNING_ROD, Material.FURNACE, Material.BLAST_FURNACE,
                Material.REDSTONE_BLOCK, Material.COBBLESTONE, Material.PISTON, Material.LECTERN,
                Material.CRAFTING_TABLE, Material.SPYGLASS, Material.FLOWER_POT, Material.COMPOSTER)) {
            doReturn(mock(ItemType.class)).when(Registry.ITEM).get(material.getKey());
        }
    }

    @Test
    void eachMachineHasOneItemOneBodyAndOneDropWithoutRecipes(@TempDir Path directory) {
        var module = new MachineContent(mock(IWorkshop.class), mock(FoliaExecutionService.class), directory.toString());
        var labels = FoliaMessages.bundled("workshop-machines");
        var records = new MachineRecords();
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        var stacks = new FoliaItemStackFixture();
        try (var content = catalog(module);
             var region = new FoliaChunkDataFixture(0, 0);
             var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            var block = region.block(3, 64, 5, Material.GLASS);
            var bodies = content.blockDefinitions().stream()
                    .collect(Collectors.toMap(IFoliaBlockDefinition::key, Function.identity()));
            assertEquals(MACHINES, bodies.keySet());
            assertEquals(MACHINES, records.machines());
            var items = new FoliaItemService(content);
            var recipes = new FoliaRecipeService(content, items);
            try {
                items.initialize(plugin);
                recipes.initialize(plugin);
                assertTrue(recipes.entries().isEmpty());
                assertEquals(MACHINES, items.keys());
                assertEquals(MACHINES, items.modelCategories().keySet());
                assertTrue(items.recipeCategories().isEmpty());
                for (var key : MACHINES) {
                    var machine = assertInstanceOf(WorkshopMachine.class, bodies.get(key));
                    assertEquals(Material.GLASS, machine.carrier());
                    assertTrue(records.fields(key).isEmpty(), key.asString());
                    var instance = new FoliaBlockInstance(key, UUID.randomUUID(), machine.carrier());
                    var model = "machines/" + key.getKey();
                    var body = new NamespacedKey("teaneko", model + "/block");
                    var view = new FoliaBlockView(instance.instanceId(), body, FoliaViewRotation.BACK, null, true);
                    assertEquals(view, machine.view(block, instance));
                    var drops = machine.drops(block, instance, () -> items.create(key, 1));
                    assertEquals(1, drops.size(), key.asString());
                    var stack = drops.getFirst();
                    assertEquals(1, stack.getAmount());
                    assertEquals(key, items.keyOf(stack).orElseThrow());
                    assertEquals(machine.carrier(), stack.getType());
                    assertEquals("neko_tech", items.modelCategories().get(key));
                    assertFalse(items.recipeCategories().containsKey(key));
                    var meta = stack.getItemMeta();
                    assertEquals(new NamespacedKey("teaneko", model), meta.getItemModel());
                    String prefix = "item.teaneko." + key.getKey();
                    var name = assertInstanceOf(TextComponent.class, meta.itemName());
                    assertEquals(labels.text(prefix + ".name"), name.content());
                    var lore = meta.lore().stream()
                            .map(line -> assertInstanceOf(TextComponent.class, line).content()).toList();
                    assertEquals(List.of(labels.text(prefix + ".story"),
                            labels.text("item.teaneko.machine.unavailable")), lore);
                }
            } finally {
                recipes.close();
                items.close();
            }
        }
    }

    @Test
    void onlyAuthorizedClicksShowTheNoticeAndNeverAcceptItems(@TempDir Path directory) {
        var workshop = mock(IWorkshop.class);
        var sites = mock(IWorkshopSites.class);
        when(workshop.sites()).thenReturn(sites);
        var execution = mock(FoliaExecutionService.class);
        var module = new MachineContent(workshop, execution, directory.toString());
        var player = mock(Player.class);
        var actor = new FoliaOnlinePlayerRef(UUID.randomUUID(), "玩家", UUID.randomUUID());
        when(execution.visitOwnedPlayer(eq(actor), any())).thenAnswer(call -> {
            BiConsumer<FoliaOnlinePlayerRef, Player> action = call.getArgument(1);
            action.accept(actor, player);
            return true;
        });
        try (var region = new FoliaChunkDataFixture(0, 0)) {
            var block = region.block(2, 64, 7, Material.GLASS);
            var machine = assertInstanceOf(WorkshopMachine.class, module.blocks().getFirst());
            var instance = new FoliaBlockInstance(machine.key(), UUID.randomUUID(), machine.carrier());
            var ref = new MachineRef(FoliaBlockPosition.capture(block), machine.key(),
                    instance.instanceId(), actor.uuid());
            when(workshop.at(ref.position())).thenReturn(ref);
            assertTrue(machine.onInteract(block, instance, new FoliaBlockInteraction(actor, false)));
            verifyNoInteractions(execution, player);

            when(sites.actor(ref, actor)).thenReturn(actor);
            assertTrue(machine.onInteract(block, instance, new FoliaBlockInteraction(actor, false)));
            assertTrue(machine.onInteract(block, instance, new FoliaBlockInteraction(actor, true)));
            var text = FoliaMessages.bundled("workshop-machines").text("workshop.teaneko.machine.unavailable");
            verify(player, times(2)).sendMessage(Component.text(text));
            verify(player, never()).getInventory();
            verify(workshop, never()).submit(any(), any(), any(), any());
            assertTrue(machine.removable(ref));
        }
    }
}
