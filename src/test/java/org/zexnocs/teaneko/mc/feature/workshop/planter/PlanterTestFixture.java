package org.zexnocs.teaneko.mc.feature.workshop.planter;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.feature.breeding.CropTestData;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.PlanterCropFixture;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status.*;

/**
 * 在无服务端环境装配育种与栽培盆物品，供规则和菜单测试共用。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
abstract class PlanterTestFixture {
    static final NamespacedKey TWIN = new NamespacedKey("teaneko", "cat_tail");
    static final NamespacedKey REED = new NamespacedKey("teaneko", "reed");
    static final State EMPTY = new State(1, 0, 0, 0, IDLE, null, null, false, Module.NONE,
            null, false, false, 1, 0, null, 0, null, 0);
    final CropBreeding breeding = CropTestData.breeding();
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    final PlanterContent content = new PlanterContent("build/test-classes/planter-defaults");
    MockedStatic<ItemStack> factory;
    FoliaItemService items;
    PlanterCycle cycle;

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        var materials = new HashSet<NamespacedKey>();
        for (var material : List.of(Material.PAPER, Material.SUGAR, Material.OAK_FENCE_GATE, Material.GLASS,
                Material.DIRT, Material.COMPOSTER, Material.FLOWER_POT, Material.COPPER_INGOT, Material.BONE_MEAL,
                Material.SHEARS, Material.WHEAT, Material.GLASS_BOTTLE, Material.REDSTONE_TORCH, Material.STONE_BUTTON,
                Material.FERMENTED_SPIDER_EYE, Material.CHARCOAL, Material.IRON_HOE, Material.CLOCK,
                Material.HONEY_BOTTLE, Material.WHEAT_SEEDS, Material.DANDELION, Material.TORCHFLOWER_SEEDS,
                Material.BEETROOT_SEEDS, Material.PUMPKIN_SEEDS, Material.MELON_SEEDS, Material.CARROT, Material.POTATO,
                Material.MOSS_CARPET, Material.OXEYE_DAISY, Material.PINK_TULIP, Material.GHAST_TEAR,
                Material.BLAZE_POWDER, Material.SLIME_BALL, Material.ROTTEN_FLESH, Material.LEATHER,
                Material.BEETROOT, Material.PUMPKIN, Material.MELON_SLICE, Material.PISTON, Material.HOPPER)) {
            materials.add(material.getKey());
        }
        for (var row : HybridFile.bundled().species().values()) {
            var binding = row.binding();
            if (binding.menuFallback() != null) {
                materials.add(binding.menuFallback());
            }
            var output = binding.product();
            if (output != null && output.menuFallback() != null) {
                materials.add(output.menuFallback());
            }
        }
        for (var key : materials) {
            var item = mock(ItemType.class);
            when(item.translationKey()).thenReturn("item.minecraft." + key.getKey());
            doReturn(item).when(Registry.ITEM).get(key);
        }
    }

    @BeforeEach
    void prepare() {
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> stacks.restore(call.getArgument(0)));
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        factory.when(() -> ItemStack.of(any(Material.class), anyInt()))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), call.getArgument(1), new HashMap<>()));
        var definitions = new ArrayList<>(PlanterCropFixture.ITEMS);
        definitions.addAll(content.items());
        for (var key : List.of(REED, new NamespacedKey("teaneko", "paddle_wheel"),
                new NamespacedKey("teaneko", "bud_amber"))) {
            var part = mock(IFoliaItemDefinition.class);
            when(part.key()).thenReturn(key);
            when(part.version()).thenReturn(1);
            when(part.createStack()).thenAnswer(call -> ItemStack.of(Material.PAPER));
            definitions.add(part);
        }
        items = new FoliaItemService(() -> definitions);
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        items.initialize(plugin);
        cycle = new PlanterCycle(items, breeding, PlanterCropFixture.LABELS);
    }

    @AfterEach
    void release() {
        if (items != null) {
            items.close();
        }
        if (factory != null) {
            factory.close();
        }
    }

    StackSample sample(String key) {
        return StackSample.of(items.create(new NamespacedKey("teaneko", key), 1));
    }

    State seed(CropStrain strain) {
        var item = ICropSeedItem.create(items, breeding.species(strain.species()), strain, 8, PlanterCropFixture.LABELS);
        item.editMeta(meta -> meta.displayName(Component.text("留种")));
        var result = cycle.apply(EMPTY, PUT_SEED, StackSample.of(item), 8, 0);
        assertEquals(1, result.amount());
        assertEquals(strain, cycle.strain(result.state()));
        return result.state();
    }

    State install(State state, String module) {
        var result = cycle.apply(state, PUT_PLUGIN, sample("planter_" + module), 8, state.at());
        assertEquals(1, result.amount());
        return result.state();
    }

    State act(State state, Action action, long now) {
        var result = cycle.apply(state, action, null, 1, now);
        assertEquals(1, result.amount(), action::name);
        return result.state();
    }

}
