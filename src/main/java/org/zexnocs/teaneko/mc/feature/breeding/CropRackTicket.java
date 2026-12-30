package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Base64;
import java.util.UUID;

/**
 * 田架同块保存的原始凭据。玩家回执逐字匹配原文，结案时间只追加到区块标记，
 * 使回读途中再次保存或重启仍能辨认同一后像。恢复不反序列化或补发票上的物品。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.14.0
 */
record CropRackTicket(UUID id, FoliaBlockPosition position, FoliaBlockInstance field, FoliaBlockInstance rack,
                      String original, int slot, byte[] before, String payload, long settled) {
    static final String PREFIX = "rack1|";
    static final FoliaBlockField<String> MARKER = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "crop/rack_transfer"), PersistentDataType.STRING);

    /** 田和架仅共用下格的一份持久标记。 */
    static boolean pending(Block soil) {
        return MARKER.read(soil.getChunk(), FoliaBlockPosition.capture(soil)).isPresent();
    }

    /** 原件和工具按原槽整叠入票，拆回只绑定一件交付物。 */
    static CropRackTicket create(Block soil, FoliaBlockInstance field, FoliaBlockInstance rack, UUID owner,
                                 String original, int slot, ItemStack stack, int toolSlot, @Nullable ItemStack tool,
                                 boolean first, byte[] before) {
        var id = UUID.randomUUID();
        var pos = FoliaBlockPosition.capture(soil);
        var encoder = Base64.getEncoder();
        var payload = PREFIX + id + "|" + pos.worldId() + "|" + pos.x() + "|" + pos.y() + "|" + pos.z()
                + "|" + field.instanceId() + "|" + rack.instanceId() + "|" + rack.carrier() + "|" + owner
                + "|" + slot + "|" + original + "|" + encoder.encodeToString(stack.serializeAsBytes())
                + "|" + toolSlot + "|" + (tool == null || tool.isEmpty() ? "" : encoder.encodeToString(tool.serializeAsBytes()))
                + "|" + first + "|" + encoder.encodeToString(before);
        if (payload.length() > 65_500 || original.contains("|")) {
            throw new IllegalArgumentException("杂交架的放置前态或原槽物品无法保存在单格凭据中。");
        }
        return new CropRackTicket(id, pos, field, rack, original, slot, before, payload, 0);
    }

    /** 限定原世界、原田和原架。上格若已撤销，仍须通过后像和同号玩家回执复核。 */
    static CropRackTicket parse(FoliaBlockPosition position, FoliaBlockInstance field, String value) {
        var parts = value.split("\\|", -1);
        if (!value.startsWith(PREFIX) || parts.length != 17 && parts.length != 18
                || !position.worldId().toString().equals(parts[2]) || position.x() != Integer.parseInt(parts[3])
                || position.y() != Integer.parseInt(parts[4]) || position.z() != Integer.parseInt(parts[5])
                || !field.type().equals(NekoCrops.FIELD) || field.carrier() != Material.FARMLAND
                || !field.instanceId().toString().equals(parts[6])) {
            throw new IllegalStateException("杂交架待办位置或原田不符。");
        }
        var id = UUID.fromString(parts[1]);
        var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.fromString(parts[7]), Material.valueOf(parts[8]));
        int slot = Integer.parseInt(parts[10]);
        long settled = parts.length == 18 ? Long.parseLong(parts[17]) : 0;
        if (!id.toString().equals(parts[1]) || !rack.instanceId().toString().equals(parts[7])
                || !UUID.fromString(parts[9]).toString().equals(parts[9])
                || rack.carrier() != Material.LIGHT && rack.carrier() != Material.OAK_FENCE_GATE
                || slot != 40 && (slot < -1 || slot > 8) || parts[11].isEmpty() || parts[12].isEmpty()
                || parts.length == 18 && (settled == 0 || settled == Long.MIN_VALUE)) {
            throw new IllegalArgumentException("杂交架待办的载体、原件或操作号无效。");
        }
        var payload = parts.length == 17 ? value : value.substring(0, value.lastIndexOf('|'));
        return new CropRackTicket(id, position, field, rack, parts[11], slot,
                Base64.getDecoder().decode(parts[16]), payload, settled);
    }

    /** 同一时刻和同一原田只能推导出一种结案后像，拆回保留原株的品系、身份和生长进度。 */
    byte[] after(CropFieldState plot, long time) {
        if (plot.element() != null || plot.harvest() != null || plot.supported() != (slot == -1) || slot != -1 && plot.plant() != null) {
            throw new IllegalStateException("杂交架待办与原田状态不符。");
        }
        if (slot != -1) {
            return CropData.field(CropFieldState.rack(time));
        }
        var plant = plot.plant();
        return CropData.field(plant == null ? CropFieldState.empty(time)
                : CropFieldState.empty(plot.emptySince()).planted(plant));
    }
}
