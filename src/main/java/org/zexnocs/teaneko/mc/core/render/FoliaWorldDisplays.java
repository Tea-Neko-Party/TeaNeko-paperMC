package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 无启动组件时的真实展示。只索引自己创建的 UUID，区域内通过标识直接寻址，不逐格搜索附近实体。
 * 展示不持久化，退出区块时世界负责销毁。全局关闭回调只丢弃句柄。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
final class FoliaWorldDisplays implements IFoliaDisplayOutput {
    private static final NamespacedKey OWNER = new NamespacedKey("teaneko", "render/owner");
    private final String owner = UUID.randomUUID().toString();
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaDisplayKey, Handle>> chunks = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * 实体身份和最后成功写入的画面，不保留 Bukkit 活对象。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    private record Handle(UUID id, FoliaDisplayImage image) {
    }

    /** 相同画面只复核显示是否还在，纯摆动不重复发送物品。 */
    @Override
    public void put(Block block, FoliaDisplayKey key, FoliaDisplayImage image) {
        if (closed) {
            return;
        }
        var world = block.getWorld();
        var bucket = chunks.computeIfAbsent(FoliaViewChunk.of(key.origin()), ignored -> new HashMap<>());
        var previous = bucket.get(key);
        var current = previous == null ? null : resolve(world, previous.id());
        if (current == null) {
            var center = new Location(world, key.x(), key.y(), key.z());
            current = world.spawn(center, ItemDisplay.class, display -> {
                display.setPersistent(false);
                display.setInvulnerable(true);
                display.setGravity(false);
                display.setBillboard(Display.Billboard.FIXED);
                display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                display.setViewRange(key.range());
                display.setDisplayWidth(key.bounds());
                display.setDisplayHeight(1.5f);
                display.getPersistentDataContainer().set(OWNER, PersistentDataType.STRING, owner);
                display.setItemStack(image.stack());
                display.setTransformationMatrix(image.matrix(key));
            });
        } else {
            var old = previous.image();
            if (old.equals(image)) {
                return;
            }
            if (!old.sameItem(image)) {
                current.setItemStack(image.stack());
            }
            if (old.ticks() != image.ticks() || image.ticks() != 0) {
                current.setInterpolationDuration(image.ticks());
                current.setInterpolationDelay(0);
            }
            if (!old.samePose(image)) {
                current.setTransformationMatrix(image.matrix(key));
            }
        }
        bucket.put(key, new Handle(current.getUniqueId(), image));
    }

    /** 已经移除或在卸载边界失效的显示不再复用。 */
    private @Nullable ItemDisplay resolve(World world, UUID id) {
        if (world.getEntity(id) instanceof ItemDisplay display && Bukkit.isOwnedByCurrentRegion(display)
                && owner.equals(display.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING))) {
            return display;
        }
        return null;
    }

    /** 只销毁当前会话在本区块创建的展示。 */
    @Override
    public void remove(Block block, FoliaDisplayKey key) {
        var chunk = FoliaViewChunk.of(key.origin());
        var bucket = chunks.get(chunk);
        if (bucket == null) {
            return;
        }
        var old = bucket.get(key);
        if (old != null) {
            var display = resolve(block.getWorld(), old.id());
            if (display != null) {
                display.remove();
            }
            bucket.remove(key);
        }
        if (bucket.isEmpty()) {
            chunks.remove(chunk, bucket);
        }
    }

    @Override
    public void unload(FoliaViewChunk chunk) {
        chunks.remove(chunk);
    }

    /** 停止新的显示操作，避免在 Global 访问区域实体。 */
    @Override
    public void close() {
        closed = true;
        chunks.clear();
    }
}
