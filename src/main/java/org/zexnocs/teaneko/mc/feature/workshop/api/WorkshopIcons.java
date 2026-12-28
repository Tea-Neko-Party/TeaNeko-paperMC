package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.item.api.FoliaMenuIcons;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工坊专用菜单图标。构建与运行共用同一份声明，随单例创建一次性建立索引。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
@Component
@FoliaMenuIcons({
        "teaneko:machines/panel/action/start",
        "teaneko:machines/panel/action/accept",
        "teaneko:machines/panel/action/repeat",
        "teaneko:machines/panel/action/stop_later",
        "teaneko:machines/panel/action/stop",
        "teaneko:machines/panel/action/end_take",
        "teaneko:machines/panel/adjust/minus",
        "teaneko:machines/panel/adjust/plus",
        "teaneko:machines/panel/adjust/reserve",
        "teaneko:machines/panel/adjust/filter",
        "teaneko:machines/panel/adjust/quota",
        "teaneko:machines/panel/state/idle",
        "teaneko:machines/panel/state/running",
        "teaneko:machines/panel/state/completed",
        "teaneko:machines/panel/state/paused",
        "teaneko:machines/panel/state/stopped",
        "teaneko:machines/panel/state/product_full",
        "teaneko:machines/panel/state/sink_full",
        "teaneko:machines/panel/state/seed_low",
        "teaneko:machines/panel/state/supply_low",
        "teaneko:machines/panel/state/mismatch",
        "teaneko:machines/panel/state/online",
        "teaneko:machines/panel/state/offline",
        "teaneko:machines/panel/state/unassigned",
        "teaneko:machines/panel/state/denied",
        "teaneko:machines/panel/state/assigned",
        "teaneko:machines/panel/state/no_container",
        "teaneko:machines/panel/state/out_of_range",
        "teaneko:machines/panel/farm/load_seed",
        "teaneko:machines/panel/farm/return_seed",
        "teaneko:machines/panel/farm/socket",
        "teaneko:machines/panel/farm/eject",
        "teaneko:machines/panel/farm/feed",
        "teaneko:machines/panel/farm/rounds",
        "teaneko:machines/panel/meter/gauge_0",
        "teaneko:machines/panel/meter/gauge_1",
        "teaneko:machines/panel/meter/gauge_2",
        "teaneko:machines/panel/meter/gauge_3",
        "teaneko:machines/panel/meter/gauge_4",
        "teaneko:machines/panel/action/enabled",
        "teaneko:machines/panel/action/disabled",
        "teaneko:machines/panel/state/weeds",
        "teaneko:machines/panel/state/untreated",
        "teaneko:machines/panel/state/withered",
        "teaneko:machines/panel/state/space_low",
        "teaneko:machines/panel/farm/fert_wait",
        "teaneko:machines/panel/farm/fert_skip",
        "teaneko:machines/panel/farm/give_up",
        "teaneko:machines/panel/utility/gear",
        "teaneko:machines/panel/utility/inspect",
        "teaneko:machines/panel/utility/view",
        "teaneko:machines/panel/store/deposit",
        "teaneko:machines/panel/store/withdraw",
        "teaneko:machines/panel/store/collect_all",
        "teaneko:machines/panel/store/stock",
        "teaneko:machines/panel/store/free_room",
        "teaneko:machines/panel/store/change_kind",
        "teaneko:machines/panel/routing/range",
        "teaneko:machines/panel/routing/local",
        "teaneko:machines/panel/routing/network",
        "teaneko:machines/panel/routing/flow",
        "teaneko:machines/panel/routing/deliver",
        "teaneko:machines/panel/routing/cable_link",
        "teaneko:machines/panel/routing/disconnect",
        "teaneko:machines/panel/routing/east",
        "teaneko:machines/panel/routing/west",
        "teaneko:machines/panel/routing/north",
        "teaneko:machines/panel/routing/south",
        "teaneko:machines/panel/state/quota_done",
        "teaneko:machines/panel/state/untyped",
        "teaneko:machines/panel/state/typed_empty",
        "teaneko:machines/panel/state/no_silo",
        "teaneko:machines/panel/state/revoked",
        "teaneko:machines/panel/state/detached",
        "teaneko:machines/panel/state/unloaded",
        "teaneko:machines/panel/state/pending",
        "teaneko:machines/panel/state/slots_full",
        "teaneko:machines/panel/live/blocked",
        "teaneko:machines/panel/live/button_assign",
        "teaneko:machines/panel/live/button_flow",
        "teaneko:machines/panel/live/button_back",
        "teaneko:machines/panel/live/button_cancel",
        "teaneko:machines/panel/live/button_craft",
        "teaneko:machines/panel/live/button_default",
        "teaneko:machines/panel/live/button_discard",
        "teaneko:machines/panel/live/button_forget",
        "teaneko:machines/panel/live/button_minus_1",
        "teaneko:machines/panel/live/button_minus_64",
        "teaneko:machines/panel/live/button_minus_8",
        "teaneko:machines/panel/live/button_mode",
        "teaneko:machines/panel/live/button_plus_1",
        "teaneko:machines/panel/live/button_plus_64",
        "teaneko:machines/panel/live/button_plus_8",
        "teaneko:machines/panel/live/button_register",
        "teaneko:machines/panel/live/button_reset",
        "teaneko:machines/panel/live/button_return",
        "teaneko:machines/panel/live/button_same",
        "teaneko:machines/panel/live/button_save",
        "teaneko:machines/panel/live/button_silo",
        "teaneko:machines/panel/live/button_sort_count",
        "teaneko:machines/panel/live/button_sort_silo",
        "teaneko:machines/panel/live/button_trial_store",
        "teaneko:machines/panel/live/button_trial",
        "teaneko:machines/panel/live/button_unassign",
        "teaneko:machines/panel/live/button_unlock",
        "teaneko:machines/panel/live/dial_idle",
        "teaneko:machines/panel/live/extractor_0",
        "teaneko:machines/panel/live/extractor_1",
        "teaneko:machines/panel/live/extractor_2",
        "teaneko:machines/panel/live/extractor_3",
        "teaneko:machines/panel/live/extractor_4",
        "teaneko:machines/panel/live/extractor_5",
        "teaneko:machines/panel/live/extractor_6",
        "teaneko:machines/panel/live/extractor_7",
        "teaneko:machines/panel/live/extractor_8",
        "teaneko:machines/panel/live/ghost_extractor",
        "teaneko:machines/panel/live/ghost_grinder",
        "teaneko:machines/panel/live/ghost_module",
        "teaneko:machines/panel/live/ghost_recycler",
        "teaneko:machines/panel/live/ghost_seed",
        "teaneko:machines/panel/live/ghost_storage",
        "teaneko:machines/panel/live/ghost_supply",
        "teaneko:machines/panel/live/grinder_0",
        "teaneko:machines/panel/live/grinder_1",
        "teaneko:machines/panel/live/grinder_2",
        "teaneko:machines/panel/live/grinder_3",
        "teaneko:machines/panel/live/grinder_4",
        "teaneko:machines/panel/live/grinder_5",
        "teaneko:machines/panel/live/grinder_6",
        "teaneko:machines/panel/live/grinder_7",
        "teaneko:machines/panel/live/grinder_8",
        "teaneko:machines/panel/live/inlet_storage",
        "teaneko:machines/panel/live/planter_0",
        "teaneko:machines/panel/live/planter_1",
        "teaneko:machines/panel/live/planter_2",
        "teaneko:machines/panel/live/planter_3",
        "teaneko:machines/panel/live/planter_4",
        "teaneko:machines/panel/live/planter_5",
        "teaneko:machines/panel/live/planter_6",
        "teaneko:machines/panel/live/planter_7",
        "teaneko:machines/panel/live/planter_8",
        "teaneko:machines/panel/live/read_blocked",
        "teaneko:machines/panel/live/read_receipt",
        "teaneko:machines/panel/live/receipt",
        "teaneko:machines/panel/live/recycler_0",
        "teaneko:machines/panel/live/recycler_1",
        "teaneko:machines/panel/live/recycler_2",
        "teaneko:machines/panel/live/recycler_3",
        "teaneko:machines/panel/live/recycler_4",
        "teaneko:machines/panel/live/recycler_5",
        "teaneko:machines/panel/live/recycler_6",
        "teaneko:machines/panel/live/recycler_7",
        "teaneko:machines/panel/live/recycler_8",
        "teaneko:machines/panel/live/return_input",
        "teaneko:machines/panel/live/same_item",
        "teaneko:machines/panel/live/sort_count",
        "teaneko:machines/panel/live/sort_silo",
        "teaneko:machines/panel/live/sum",
        "teaneko:machines/panel/live/working"
})
public final class WorkshopIcons {
    private static final Map<String, NamespacedKey> MODELS = Arrays.stream(
                    WorkshopIcons.class.getDeclaredAnnotation(FoliaMenuIcons.class).value())
            .map(name -> FoliaItemModelUtils.parse(name, "工坊图标"))
            .collect(Collectors.toUnmodifiableMap(key -> key.value().substring(key.value().lastIndexOf('/') + 1),
                    Function.identity()));

    /**
     * 在当前玩家域为一个按钮创建独立物品，无包时保留原版图标。
     *
     * @param name 清单短名或完整资源路径
     * @param fallback 未加载资源包时的原版材料
     * @param textured 是否已加载配套包
     * @return 不含实物身份的图标
     */
    public static ItemStack icon(String name, Material fallback, boolean textured) {
        if (!textured) {
            return new ItemStack(fallback);
        }
        var key = MODELS.get(name.substring(name.lastIndexOf('/') + 1));
        if (key == null || name.contains("/") && !key.value().equals(name) && !key.asString().equals(name)) {
            throw new IllegalArgumentException("未声明的工坊图标：" + name);
        }
        var item = new ItemStack(Material.PAPER);
        item.editMeta(meta -> meta.setItemModel(FoliaItemModelUtils.menuIcon(key, false)));
        return item;
    }
}
