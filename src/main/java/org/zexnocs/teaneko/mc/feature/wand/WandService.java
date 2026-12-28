package org.zexnocs.teaneko.mc.feature.wand;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.placement.FoliaPlacementService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;
import org.zexnocs.teaneko.mc.core.render.FoliaLocalPreview;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;

import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.zexnocs.teaneko.mc.feature.wand.WandContent.DUSK_BELL_WAND;

/**
 * 手杖点击与预览共用的选面入口。只有同批引导已接管真实玩家输入时，才为本轮物品身份绑定右键。
 * 可选展示端独立订阅，未安装展示能力不改变实际放置及结算。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
@TeaNekoInitializer(dependsOn = {FoliaPlacementService.class, FoliaBlockService.class,
        IFoliaItemRegistry.class, IFoliaBlockDeclarations.class})
final class WandService implements ITeaNekoInitializer {
    private final WandContent content;
    private final IFoliaItemRegistry items;
    private final IFoliaBlockDeclarations blocks;
    private final FoliaPlacementService service;
    private final ILogger logger;
    private final RegistrationSlot<Tools> tools = new RegistrationSlot<>("建筑手杖", Tools::close);

    WandService(WandContent content, IFoliaItemRegistry items, IFoliaBlockDeclarations blocks,
                FoliaPlacementService service, ILogger logger) {
        this.content = content;
        this.items = items;
        this.blocks = blocks;
        this.service = service;
        this.logger = logger;
    }

    /** 仅收集允许玩家放置的非机器项目方块，避免用普通玻璃等载体去猜机器身份。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        var placeable = blocks.blockDefinitions().stream()
                .filter(block -> !block.programmaticOnly() && !(block instanceof WorkshopMachine))
                .map(IFoliaBlockDefinition::key).collect(Collectors.toUnmodifiableSet());
        tools.register(() -> new Tools(service.placement(), placeable), active ->
                active.binding = FoliaPlacementUse.bind(stack -> tools.current() == active && holding(stack),
                        event -> clicked(active, event), (player, reason) -> {
                            if (available(active, player)) {
                                var key = switch (reason) {
                                    case INTERACTION_DENIED -> "wand.teaneko.interaction_denied";
                                    case CHANGED -> "wand.teaneko.changed";
                                };
                                player.sendActionBar(Component.text(content.messages.text(key)));
                            }
                        }));
    }

    /** @return 主手为当前登记的暮铃手杖，损坏标记不能凭外观激活 */
    boolean holding(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getType() != Material.ECHO_SHARD) {
            return false;
        }
        try {
            return items.keyOf(stack).filter(DUSK_BELL_WAND::equals).isPresent();
        } catch (IllegalArgumentException invalidIdentity) {
            return false;
        }
    }

    /** 由本轮实放白名单生成一次声明。只发布真实物品的材料和版本，机器或纯程序放置物不在其中。 */
    FoliaLocalPreview.Definition localRules() {
        var allowed = tools.requireReady().placeable.stream()
                .sorted(Comparator.comparing(NamespacedKey::asString))
                .map(this::identity).toList();
        return new FoliaLocalPreview.Definition(identity(DUSK_BELL_WAND), content.limit, allowed);
    }

    private ILocalPreviewPacket.Item identity(NamespacedKey key) {
        var sample = items.create(key, 1);
        return new ILocalPreviewPacket.Item(key.asString(), items.definitionVersion(key), sample.getType().key().asString());
    }

    /** 只向当前玩家的同步瞄准回调借出本轮计划，禁止将其用于下一次右键。 */
    @Nullable WandPlan preview(Player player, Block anchor, BlockFace face, Vector hit) {
        var active = tools.current();
        return active == null ? null : plan(active, player, anchor, face, hit);
    }

    /** 停止接入新点击，已撤下的回调不能借用下一轮注册表。 */
    @Override
    public void close() {
        tools.close();
    }

    /** 仅向当轮仍在本域的有效操作者反馈，拒绝分支不访问背包。 */
    private boolean available(Tools active, Player player) {
        return tools.current() == active && Bukkit.isOwnedByCurrentRegion(player)
                && player.isOnline() && player.isValid() && !player.isDead()
                && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.CREATIVE);
    }

    /** 入口来自已完成保护裁定的主手命中，绝不复用两刻前的预览计划。 */
    private void clicked(Tools active, PlayerInteractEvent event) {
        var player = event.getPlayer();
        if (!available(active, player)) {
            return;
        }
        try {
            var block = event.getClickedBlock();
            var hit = event.getClickedPosition();
            var face = event.getBlockFace();
            if (block == null || hit == null || !face.isCartesian() || player.getWorld() != block.getWorld()
                    || !holding(player.getInventory().getItemInMainHand())) {
                return;
            }
            var plan = plan(active, player, block, face, hit);
            if (plan == null) {
                player.sendActionBar(Component.text(content.messages.text("wand.teaneko.material")));
                return;
            }
            int placed = plan.place(player, active.placement);
            if (!available(active, player) || player.getWorld() != block.getWorld()) {
                return;
            }
            if (placed == 0) {
                player.sendActionBar(Component.text(content.messages.text(plan.failureKey())));
            } else if (plan.partial(placed)) {
                player.sendActionBar(Component.text(content.messages.format(
                        "wand.teaneko.partial", Map.of("placed", placed))));
            }
        } catch (RuntimeException failure) {
            // 事件内的异常必须终止本批，不能让原版回退到另一次副手使用。
            logger.error("建筑手杖", "执行副手放置失败，已停止余下位置。", failure);
        }
    }

    /** 物品注册表判定插件身份，原生桥判定副手是否具有实际放置入口。 */
    private @Nullable WandPlan plan(Tools active, Player player, Block anchor, BlockFace face, Vector hit) {
        var stack = player.getInventory().getItemInOffHand();
        try {
            var key = items.keyOf(stack);
            if (key.isPresent() && !active.placeable.contains(key.get())) {
                return null;
            }
        } catch (IllegalArgumentException invalidIdentity) {
            return null;
        }
        if (!active.placement.supports(player)) {
            return null;
        }
        return WandPlan.plan(player, anchor, face, hit, content.limit, active.placement);
    }

    /**
     * 一个初始化周期内的材料定义和原生能力。原生事件回调与预览均在玩家实体域现场重验。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private static final class Tools {
        private final IFoliaBlockPlacement placement;
        private final Set<NamespacedKey> placeable;
        private @Nullable FoliaPlacementUse binding;

        Tools(IFoliaBlockPlacement placement, Set<NamespacedKey> placeable) {
            this.placement = placement;
            this.placeable = placeable;
        }

        private void close() {
            if (binding != null) {
                binding.close();
            }
        }
    }
}
