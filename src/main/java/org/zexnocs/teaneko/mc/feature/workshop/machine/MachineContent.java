package org.zexnocs.teaneko.mc.feature.workshop.machine;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModels;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static java.util.Map.entry;
import static org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation.BACK;

/**
 * 按机型一次声明背包图标、静态机身和可拆部件。装配时同一实例同时贡献物品与方块。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Service
final class MachineContent implements IFoliaContentModule {
    private static final String CATEGORY = "neko_tech";
    private static final String MODELS = "teaneko:machines/";
    static final Map<NamespacedKey, Function<MachineShell.Assembly, MachineShell>> TYPES = Map.ofEntries(
            entry(new NamespacedKey("teaneko", "seed_cabinet"), SeedCabinet::new),
            entry(new NamespacedKey("teaneko", "transporter"), Transporter::new),
            entry(new NamespacedKey("teaneko", "storage_interface"), StorageInterface::new),
            entry(new NamespacedKey("teaneko", "relay_post"), RelayPost::new),
            entry(new NamespacedKey("teaneko", "power_furnace"), PowerFurnace::new),
            entry(new NamespacedKey("teaneko", "smelter"), Smelter::new),
            entry(new NamespacedKey("teaneko", "energy_box"), EnergyBox::new),
            entry(new NamespacedKey("teaneko", "stone_generator"), StoneGenerator::new),
            entry(new NamespacedKey("teaneko", "press"), Press::new),
            entry(new NamespacedKey("teaneko", "order_desk"), OrderDesk::new),
            entry(new NamespacedKey("teaneko", "assembler"), Assembler::new),
            entry(new NamespacedKey("teaneko", "seedling_sorter"), SeedlingSorter::new),
            entry(new NamespacedKey("teaneko", "powered_planter"), PoweredPlanter::new),
            entry(new NamespacedKey("teaneko", "auto_planter"), AutoPlanter::new));
    private final List<MachineShell> machines;

    MachineContent(IWorkshop workshop, FoliaExecutionService execution,
                   @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        var messages = FoliaMessages.load(Path.of(dataDirectory), "workshop-machines");
        machines = TYPES.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(type -> type.getValue().apply(new MachineShell.Assembly(
                        type.getKey(), workshop, execution, messages))).toList();
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("teaneko", "workshop_machines");
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        return List.copyOf(machines);
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaBlockDefinition> blocks() {
        return List.copyOf(machines);
    }

    /**
     * 种柜的机身及物品图标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "seed_cabinet", variants = MODELS + "seed_cabinet/block",
            category = CATEGORY, menuFallback = Material.BARREL)
    @FoliaViewModel(value = MODELS + "seed_cabinet/block", rotations = BACK)
    private static final class SeedCabinet extends MachineShell {
        SeedCabinet(Assembly assembly) {
            super(assembly, MODELS + "seed_cabinet/block");
        }
    }

    /**
     * 转运器的机身及物品图标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "transporter", variants = MODELS + "transporter/block",
            category = CATEGORY, menuFallback = Material.HOPPER)
    @FoliaViewModel(value = MODELS + "transporter/block", rotations = BACK)
    private static final class Transporter extends MachineShell {
        Transporter(Assembly assembly) {
            super(assembly, MODELS + "transporter/block");
        }
    }

    /**
     * 仓储接口的机身及物品图标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "storage_interface", variants = MODELS + "storage_interface/block",
            category = CATEGORY, menuFallback = Material.CHEST)
    @FoliaViewModel(value = MODELS + "storage_interface/block", rotations = BACK)
    private static final class StorageInterface extends MachineShell {
        StorageInterface(Assembly assembly) {
            super(assembly, MODELS + "storage_interface/block");
        }
    }

    /**
     * 中继桩的机身及物品图标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "relay_post", variants = MODELS + "relay_post/block",
            category = CATEGORY, menuFallback = Material.LIGHTNING_ROD)
    @FoliaViewModel(value = MODELS + "relay_post/block", rotations = BACK)
    private static final class RelayPost extends MachineShell {
        RelayPost(Assembly assembly) {
            super(assembly, MODELS + "relay_post/block");
        }
    }

    /**
     * 动力炉的机身与独立状态部件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "power_furnace",
            variants = {MODELS + "power_furnace/block", MODELS + "power_furnace/burning"},
            category = CATEGORY, menuFallback = Material.FURNACE)
    @FoliaViewModels({
            @FoliaViewModel(value = MODELS + "power_furnace/block", rotations = BACK),
            @FoliaViewModel(value = MODELS + "power_furnace/burning", rotations = BACK, detail = true)
    })
    private static final class PowerFurnace extends MachineShell {
        PowerFurnace(Assembly assembly) {
            super(assembly, MODELS + "power_furnace/block");
        }
    }

    /**
     * 烧制炉的机身与独立状态部件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "smelter",
            variants = {MODELS + "smelter/block", MODELS + "smelter/burning"},
            category = CATEGORY, menuFallback = Material.BLAST_FURNACE)
    @FoliaViewModels({
            @FoliaViewModel(value = MODELS + "smelter/block", rotations = BACK),
            @FoliaViewModel(value = MODELS + "smelter/burning", rotations = BACK, detail = true)
    })
    private static final class Smelter extends MachineShell {
        Smelter(Assembly assembly) {
            super(assembly, MODELS + "smelter/block");
        }
    }

    /**
     * 蓄能箱的机身与独立状态部件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "energy_box",
            variants = {MODELS + "energy_box/block", MODELS + "energy_box/charged"},
            category = CATEGORY, menuFallback = Material.REDSTONE_BLOCK)
    @FoliaViewModels({
            @FoliaViewModel(value = MODELS + "energy_box/block", rotations = BACK),
            @FoliaViewModel(value = MODELS + "energy_box/charged", rotations = BACK, detail = true)
    })
    private static final class EnergyBox extends MachineShell {
        EnergyBox(Assembly assembly) {
            super(assembly, MODELS + "energy_box/block");
        }
    }

    /**
     * 造石机的机身与独立状态部件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "stone_generator",
            variants = {MODELS + "stone_generator/block", MODELS + "stone_generator/filled"},
            category = CATEGORY, menuFallback = Material.COBBLESTONE)
    @FoliaViewModels({
            @FoliaViewModel(value = MODELS + "stone_generator/block", rotations = BACK),
            @FoliaViewModel(value = MODELS + "stone_generator/filled", rotations = BACK, detail = true)
    })
    private static final class StoneGenerator extends MachineShell {
        StoneGenerator(Assembly assembly) {
            super(assembly, MODELS + "stone_generator/block");
        }
    }

    /**
     * 压合机的机身与独立状态部件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "press",
            variants = {MODELS + "press/block", MODELS + "press/plate"},
            category = CATEGORY, menuFallback = Material.PISTON)
    @FoliaViewModels({
            @FoliaViewModel(value = MODELS + "press/block", rotations = BACK),
            @FoliaViewModel(value = MODELS + "press/plate", rotations = BACK, detail = true)
    })
    private static final class Press extends MachineShell {
        Press(Assembly assembly) {
            super(assembly, MODELS + "press/block");
        }
    }

    /**
     * 工单台的机身与独立状态部件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "order_desk",
            variants = {MODELS + "order_desk/block", MODELS + "order_desk/order"},
            category = CATEGORY, menuFallback = Material.LECTERN)
    @FoliaViewModels({
            @FoliaViewModel(value = MODELS + "order_desk/block", rotations = BACK),
            @FoliaViewModel(value = MODELS + "order_desk/order", rotations = BACK, detail = true)
    })
    private static final class OrderDesk extends MachineShell {
        OrderDesk(Assembly assembly) {
            super(assembly, MODELS + "order_desk/block");
        }
    }

    /**
     * 装配机的机身与独立状态部件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "assembler",
            variants = {MODELS + "assembler/block", MODELS + "assembler/workpiece"},
            category = CATEGORY, menuFallback = Material.CRAFTING_TABLE)
    @FoliaViewModels({
            @FoliaViewModel(value = MODELS + "assembler/block", rotations = BACK),
            @FoliaViewModel(value = MODELS + "assembler/workpiece", rotations = BACK, detail = true)
    })
    private static final class Assembler extends MachineShell {
        Assembler(Assembly assembly) {
            super(assembly, MODELS + "assembler/block");
        }
    }

    /**
     * 筛苗机的机身与独立状态部件。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "seedling_sorter",
            variants = {MODELS + "seedling_sorter/block", MODELS + "seedling_sorter/lens"},
            category = CATEGORY, menuFallback = Material.SPYGLASS)
    @FoliaViewModels({
            @FoliaViewModel(value = MODELS + "seedling_sorter/block", rotations = BACK),
            @FoliaViewModel(value = MODELS + "seedling_sorter/lens", rotations = BACK, detail = true)
    })
    private static final class SeedlingSorter extends MachineShell {
        SeedlingSorter(Assembly assembly) {
            super(assembly, MODELS + "seedling_sorter/block");
        }
    }

    /**
     * 进阶盆的机身及物品图标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "powered_planter", variants = MODELS + "powered_planter/block",
            category = CATEGORY, menuFallback = Material.FLOWER_POT)
    @FoliaViewModel(value = MODELS + "powered_planter/block", rotations = BACK)
    private static final class PoweredPlanter extends MachineShell {
        PoweredPlanter(Assembly assembly) {
            super(assembly, MODELS + "powered_planter/block");
        }
    }

    /**
     * 高级盆的机身及物品图标。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    @FoliaItemModel(value = MODELS + "auto_planter", variants = MODELS + "auto_planter/block",
            category = CATEGORY, menuFallback = Material.COMPOSTER)
    @FoliaViewModel(value = MODELS + "auto_planter/block", rotations = BACK)
    private static final class AutoPlanter extends MachineShell {
        AutoPlanter(Assembly assembly) {
            super(assembly, MODELS + "auto_planter/block");
        }
    }
}
