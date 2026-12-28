package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModels;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;

import static org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;

/**
 * 物流机器共用同一套属主入口和拆网确认。公开模型只依据实物状态，库存牌另走授权通道。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
abstract sealed class LogisticsBlock extends WorkshopMachine {
    private final LogisticsPanel panel;
    final LogisticsSettings settings;

    LogisticsBlock(IWorkshop workshop, NamespacedKey key, LogisticsPanel panel, LogisticsSettings settings) {
        super(workshop, key);
        this.panel = panel;
        this.settings = settings;
    }

    /** {@inheritDoc} */
    @Override
    public final void open(MachineRef ref, FoliaOnlinePlayerRef player, boolean sneaking) {
        panel.open(ref, player, null);
    }

    /** {@inheritDoc} */
    @Override
    public final boolean removable(MachineRef ref) {
        return settings.removable(ref);
    }

    /** 从本轮在线目录核对实物身份，未完成恢复时只能显示中性外观。 */
    final @Nullable MachineRef active(FoliaBlockInstance instance) {
        var ref = workshop.find(instance.instanceId());
        return ref != null && workshop.online(ref) && !workshop.pending(ref) ? ref : null;
    }

    /**
     * 单机箭头跟随已确认的相邻收货处。模型原稿正面为南，物品展示在游戏中另有半周的初始旋转。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @Component
    @FoliaViewModel(value = COLLECTOR_MODEL, rotations = {NONE, RIGHT, BACK, LEFT})
    static final class CollectorBlock extends LogisticsBlock {
        private static final NamespacedKey MODEL = NamespacedKey.fromString(COLLECTOR_MODEL);

        CollectorBlock(IWorkshop workshop, LogisticsPanel panel, LogisticsSettings settings) {
            super(workshop, COLLECTOR, panel, settings);
        }

        /** {@inheritDoc} */
        @Override
        public FoliaBlockView view(Block block, FoliaBlockInstance instance) {
            var ref = active(instance);
            FoliaViewRotation facing = BACK;
            if (ref != null) {
                var route = workshop.read(ref, NetworkRoutes.KEY, NetworkRoutes.Collector.class,
                        NetworkRoutes.Collector.EMPTY);
                var silo = route.silo() == null ? null : workshop.find(route.silo());
                FoliaBlockPosition target = route.container() != null ? route.container().position()
                        : silo == null ? null : silo.position();
                if (target != null && NetworkRoutes.touches(ref, target)) {
                    if (target.x() != ref.position().x()) {
                        facing = target.x() > ref.position().x() ? RIGHT : LEFT;
                    } else {
                        facing = target.z() > ref.position().z() ? BACK : NONE;
                    }
                }
            }
            return new FoliaBlockView(instance.instanceId(), MODEL, facing, null, true);
        }
    }

    /**
     * 转运器原稿的送出端在东面，物品展示初始旋转半周。未绑定沿用旧机壳外观，暂停保留已选方向。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    @Component
    @FoliaViewModel(value = TRANSPORTER_MODEL, rotations = {NONE, RIGHT, BACK, LEFT})
    static final class TransporterBlock extends LogisticsBlock {
        private static final NamespacedKey MODEL = NamespacedKey.fromString(TRANSPORTER_MODEL);

        TransporterBlock(IWorkshop workshop, LogisticsPanel panel, LogisticsSettings settings) {
            super(workshop, TRANSPORTER, panel, settings);
        }

        /** {@inheritDoc} */
        @Override
        public FoliaBlockView view(Block block, FoliaBlockInstance instance) {
            var ref = active(instance);
            FoliaViewRotation facing = BACK;
            if (ref != null) {
                var permits = new NetworkRoutes(workshop, ref).supplies(ref);
                if (permits.size() == 1) {
                    var target = permits.getFirst().route().target().position();
                    if (NetworkRoutes.touches(ref, target)) {
                        if (target.x() != ref.position().x()) {
                            facing = target.x() > ref.position().x() ? BACK : NONE;
                        } else {
                            facing = target.z() > ref.position().z() ? LEFT : RIGHT;
                        }
                    }
                }
            }
            return new FoliaBlockView(instance.instanceId(), MODEL, facing, null, true);
        }
    }

    /**
     * 仓身的空牌对外公开，私牌只传图标外观与实存。取空仍显示样品和零。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @Component
    @FoliaViewModel(value = SILO_MODEL, rotations = BACK)
    static final class SiloBlock extends LogisticsBlock {
        private static final NamespacedKey MODEL = NamespacedKey.fromString(SILO_MODEL);
        private static final FoliaPrivateLabel.Layout LABEL =
                new FoliaPrivateLabel.Layout(4.74f, 10.3f, 8f, 15.85f, 4.64f, 6.03f);

        SiloBlock(IWorkshop workshop, LogisticsPanel panel, LogisticsSettings settings) {
            super(workshop, SILO, panel, settings);
        }

        /** {@inheritDoc} */
        @Override
        public FoliaBlockView view(Block block, FoliaBlockInstance instance) {
            return new FoliaBlockView(instance.instanceId(), MODEL, BACK, null, true);
        }

        /** {@inheritDoc} */
        @Override
        public @Nullable FoliaPrivateLabel label(Block block, FoliaBlockInstance instance) {
            var ref = active(instance);
            if (ref == null) {
                return null;
            }
            var stock = settings.stock(ref);
            if (stock.sample() == null) {
                return null;
            }
            var icon = stock.sample().item(1);
            var meta = icon.getItemMeta();
            var model = meta.hasItemModel() ? meta.getItemModel() : null;
            return new FoliaPrivateLabel(ref.ownerId(), viewer -> viewer.getUniqueId().equals(ref.ownerId())
                    && viewer.getGameMode() != GameMode.SPECTATOR
                    && ref.equals(workshop.find(ref.instanceId())) && workshop.online(ref) && !workshop.pending(ref),
                    icon.getType(), model, stock.amount(), LABEL);
        }
    }

    /**
     * 中枢上线显示独立屏幕部件，手动模式也能够接收货物。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @Component
    @FoliaViewModels({
            @FoliaViewModel(value = HUB_MODEL, rotations = BACK),
            @FoliaViewModel(value = HUB_ONLINE, rotations = BACK, detail = true)
    })
    static final class HubBlock extends LogisticsBlock {
        private static final NamespacedKey MODEL = NamespacedKey.fromString(HUB_MODEL);
        private static final NamespacedKey ONLINE = NamespacedKey.fromString(HUB_ONLINE);

        HubBlock(IWorkshop workshop, LogisticsPanel panel, LogisticsSettings settings) {
            super(workshop, HUB, panel, settings);
        }

        /** {@inheritDoc} */
        @Override
        public FoliaBlockView view(Block block, FoliaBlockInstance instance) {
            var detail = active(instance) == null ? null
                    : new FoliaBlockView.Detail(instance.instanceId(), ONLINE, null, BACK);
            return new FoliaBlockView(instance.instanceId(), MODEL, BACK, detail, true);
        }
    }
}
