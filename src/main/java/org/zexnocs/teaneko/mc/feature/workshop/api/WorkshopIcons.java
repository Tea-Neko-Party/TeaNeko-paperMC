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
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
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
        "teaneko:machines/panel/state/slots_full"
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
