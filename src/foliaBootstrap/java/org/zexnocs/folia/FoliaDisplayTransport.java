package org.zexnocs.folia;

import io.netty.channel.Channel;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.bridge.FoliaNpcFrame;
import org.zexnocs.teaneko.mc.core.render.bridge.FoliaNpcTrack;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaBundledPackTransport;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaNpcConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;

import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;

/**
 * Folia 26.3 Build 31 原版连接适配。只有实体执行域内的同步调用会读取玩家。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.3.2
 * @version MC-1.10.0
 */
public final class FoliaDisplayTransport implements IFoliaBundledPackTransport {
    private static final EntityDataAccessor<Integer> DELAY = field(Display.class,
            "DATA_TRANSFORMATION_INTERPOLATION_START_DELTA_TICKS_ID", EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DURATION = field(Display.class,
            "DATA_TRANSFORMATION_INTERPOLATION_DURATION_ID", EntityDataSerializers.INT);
    private static final EntityDataAccessor<Vector3fc> TRANSLATION = field(Display.class,
            "DATA_TRANSLATION_ID", EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Vector3fc> SCALE = field(Display.class,
            "DATA_SCALE_ID", EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Quaternionfc> ROTATION = field(Display.class,
            "DATA_LEFT_ROTATION_ID", EntityDataSerializers.QUATERNION);
    private static final EntityDataAccessor<Float> RANGE = field(Display.class,
            "DATA_VIEW_RANGE_ID", EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> WIDTH = field(Display.class,
            "DATA_WIDTH_ID", EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> HEIGHT = field(Display.class,
            "DATA_HEIGHT_ID", EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<net.minecraft.world.item.ItemStack> STACK = field(Display.ItemDisplay.class,
            "DATA_ITEM_STACK_ID", EntityDataSerializers.ITEM_STACK);

    /** 原版元数据键为私有字段。仅在连接适配器装入时按名称和序列化器核实，不硬编码协议槽号。 */
    static <T> EntityDataAccessor<T> field(Class<?> type, String name, EntityDataSerializer<T> serializer) {
        try {
            var lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
            var getter = lookup.findStaticGetter(type, name, EntityDataAccessor.class);
            var key = (EntityDataAccessor<?>) getter.invoke();
            if (key.serializer() != serializer) {
                throw new IllegalStateException("原版展示元数据类型已变化：" + name);
            }
            return serializer.createAccessor(key.id());
        } catch (Throwable failure) {
            throw new IllegalStateException("无法核对原版展示元数据：" + name, failure);
        }
    }

    /** {@inheritDoc} */
    @Override
    public AutoCloseable registerPack(UUID pack, String digest, String fingerprint) {
        if (!digest.matches("[0-9a-fA-F]{40}") || !fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("配套资源包摘要或完整资源指纹无效。");
        }
        var registration = new FoliaBundledPack(Objects.requireNonNull(pack), digest.toLowerCase(Locale.ROOT), fingerprint);
        if (!FoliaBundledPack.REGISTERED.compareAndSet(null, registration)) {
            throw new IllegalStateException("已有配套资源包登记。");
        }
        return () -> FoliaBundledPack.REGISTERED.compareAndSet(registration, null);
    }

    /** {@inheritDoc} */
    @Override
    public boolean resourcesAvailable(Player player, UUID pack, String digest) {
        var socket = ((CraftPlayer) player).getHandle().connection.connection.channel;
        var channel = socket.pipeline().get(FoliaRenderChannel.class);
        return channel != null && channel.resourcesAvailable(pack, digest);
    }

    /** {@inheritDoc} */
    @Override
    public IFoliaDisplayConnection observe(Player player, UUID pack, String digest, IFoliaViewObserver observer) {
        var handle = ((CraftPlayer) player).getHandle();
        var socket = handle.connection.connection.channel;
        var channel = socket.pipeline().get(FoliaRenderChannel.class);
        if (channel == null) {
            throw new IllegalStateException("玩家连接缺少方块渲染观察器。");
        }
        var detach = channel.bind(handle.level().dimension().identifier().toString(), pack, digest, observer);
        return new Link(socket, detach, channel.mannequins);
    }

    /**
     * 在观察者实体域准备投递副本。固定朝向的 ItemDisplay 在 NONE 下会绕 Y 轴转半圈，
     * 正前为 −Z 的模型因此直接沿用 Bukkit 朝向。缩放只作用于模型，裁剪尺寸已是世界单位。
     */
    static List<Packet<? super ClientGamePacketListener>> npcPackets(
            int id, @Nullable FoliaNpcFrame old, FoliaNpcFrame frame) {
        var packets = new ArrayList<Packet<? super ClientGamePacketListener>>(2);
        var values = new ArrayList<DataValue<?>>(6);
        if (old == null) {
            packets.add(new ClientboundAddEntityPacket(id, UUID.randomUUID(), frame.x(), frame.y(), frame.z(),
                    0, frame.yaw(), EntityTypes.ITEM_DISPLAY, 0, Vec3.ZERO, frame.yaw()));
            values.add(DataValue.create(Display.DATA_POS_ROT_INTERPOLATION_DURATION_ID, 1));
            values.add(DataValue.create(RANGE, 2.0f));
        } else if (old.x() != frame.x() || old.y() != frame.y() || old.z() != frame.z() || old.yaw() != frame.yaw()) {
            var root = new PositionMoveRotation(new Vec3(frame.x(), frame.y(), frame.z()), Vec3.ZERO, frame.yaw(), 0);
            packets.add(ClientboundTeleportEntityPacket.teleport(id, root, Set.of(), true));
        }
        if (old == null || old.scale() != frame.scale()) {
            values.add(DataValue.create(SCALE, new Vector3f(frame.scale())));
        }
        if (old == null || old.width() != frame.width() || old.height() != frame.height()) {
            values.add(DataValue.create(WIDTH, frame.width()));
            values.add(DataValue.create(HEIGHT, frame.height()));
        }
        if (old == null || !old.itemModel().equals(frame.itemModel())) {
            var item = new net.minecraft.world.item.ItemStack(Items.PAPER);
            item.set(DataComponents.ITEM_MODEL, Identifier.parse(frame.itemModel()));
            values.add(DataValue.create(STACK, item));
        }
        if (!values.isEmpty()) {
            packets.add(new ClientboundSetEntityDataPacket(id, List.copyOf(values)));
        }
        return List.copyOf(packets);
    }

    /**
     * 停服和换世界可能晚于最后一次实体调度。弱引用只用于解绑时向同一个通道撤销已有编号。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.3.2
     * @version MC-1.10.0
     */
    private static final class Link implements IFoliaNpcConnection {
        private final WeakReference<Channel> channel;
        private final IntOpenHashSet ids = new IntOpenHashSet();
        private final Runnable detach;
        private final FoliaMannequins mannequins;
        private boolean closed;

        private Link(Channel channel, Runnable detach, FoliaMannequins mannequins) {
            this.channel = new WeakReference<>(channel);
            this.detach = detach;
            this.mannequins = mannequins;
        }

        /** 编号只交给本次原生跟踪，不能被网格切换的批量移除回收。 */
        @Override
        public synchronized int project(Player player, FoliaNpcTrack track, int displayId,
                                        @Nullable FoliaNpcFrame previous, @Nullable FoliaNpcFrame frame) {
            if (closed) {
                throw new CancellationException("人形展示连接已关闭。");
            }
            if (frame == null) {
                mannequins.project(track, displayId, List.of());
                return 0;
            }
            int id = previous == null ? ((CraftPlayer) player).getHandle().level().getNextEntityId() : displayId;
            mannequins.project(track, id, npcPackets(id, previous, frame));
            return id;
        }

        /** 原有展示沿用原版的单位缩放。 */
        @Override
        public int spawn(Player player, double x, double y, double z, float width, float range,
                         ItemStack item, Matrix4fc pose) {
            return spawnScaled(player, x, y, z, width, range, item, pose, null);
        }

        /** 使用与真实实体相同的全局编号分配器。缩放单独发送，避免污染四元数。 */
        @Override
        public synchronized int spawnScaled(Player player, double x, double y, double z, float width, float range,
                                            ItemStack item, Matrix4fc pose, @Nullable Vector3fc scale) {
            if (closed) {
                throw new CancellationException("虚拟展示连接已关闭。");
            }
            var handle = ((CraftPlayer) player).getHandle();
            int id = handle.level().getNextEntityId();
            var spawn = new ClientboundAddEntityPacket(id, UUID.randomUUID(), x, y, z,
                    0, 0, EntityTypes.ITEM_DISPLAY, 0, Vec3.ZERO, 0);
            // 首次同步时按原版默认的固定朝向和 NONE 物品姿态绘制。
            var values = new ArrayList<DataValue<?>>(7);
            values.add(DataValue.create(TRANSLATION, pose.getTranslation(new Vector3f())));
            values.add(DataValue.create(ROTATION, pose.getNormalizedRotation(new Quaternionf())));
            if (scale != null) {
                values.add(DataValue.create(SCALE, new Vector3f(scale)));
            }
            values.add(DataValue.create(RANGE, range));
            values.add(DataValue.create(WIDTH, width));
            values.add(DataValue.create(HEIGHT, 1.5f));
            values.add(DataValue.create(STACK, CraftItemStack.asNMSCopy(item)));
            var metadata = new ClientboundSetEntityDataPacket(id, values);
            handle.connection.send(spawn);
            try {
                handle.connection.send(metadata);
            } catch (RuntimeException failure) {
                handle.connection.send(new ClientboundRemoveEntitiesPacket(id));
                throw failure;
            }
            ids.add(id);
            return id;
        }

        /** 只改动已有展示需要的字段。回到零角度时仍须发送单位旋转和插值起点。 */
        @Override
        public synchronized void update(Player player, int id, @Nullable ItemStack item, @Nullable Matrix4fc pose, int ticks) {
            if (closed || !ids.contains(id)) {
                throw new CancellationException("虚拟展示已回收。");
            }
            var changes = new ArrayList<DataValue<?>>(5);
            if (item != null) {
                changes.add(DataValue.create(STACK, CraftItemStack.asNMSCopy(item)));
            }
            if (pose != null) {
                changes.add(DataValue.create(DELAY, 0));
                changes.add(DataValue.create(DURATION, ticks));
                changes.add(DataValue.create(TRANSLATION, pose.getTranslation(new Vector3f())));
                changes.add(DataValue.create(ROTATION, pose.getNormalizedRotation(new Quaternionf())));
            }
            if (!changes.isEmpty()) {
                ((CraftPlayer) player).getHandle().connection.send(new ClientboundSetEntityDataPacket(id, changes));
            }
        }

        /** {@inheritDoc} */
        @Override
        public synchronized void remove(Player player, int[] ids) {
            if (closed || ids.length == 0) {
                return;
            }
            for (int id : ids) {
                if (!this.ids.contains(id)) {
                    throw new IllegalArgumentException("展示编号不属于本连接：" + id);
                }
            }
            ((CraftPlayer) player).getHandle().connection.send(new ClientboundRemoveEntitiesPacket(ids));
            for (int id : ids) {
                this.ids.remove(id);
            }
        }

        /** 只写原版移除包。这里不能再调度玩家，也不能从网络线程访问 Bukkit 对象。 */
        @Override
        public void close() {
            int[] remaining;
            synchronized (this) {
                if (closed) {
                    return;
                }
                closed = true;
                remaining = ids.toIntArray();
                ids.clear();
            }
            detach.run();
            var socket = channel.get();
            if (remaining.length != 0 && socket != null && socket.isActive()) {
                socket.writeAndFlush(new ClientboundRemoveEntitiesPacket(remaining));
            }
            channel.clear();
        }
    }
}
