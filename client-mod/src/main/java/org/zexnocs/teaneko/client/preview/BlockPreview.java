package org.zexnocs.teaneko.client.preview;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.zexnocs.teaneko.view.BlockPreviewFrame;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Scene;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;
import org.zexnocs.teaneko.view.LocalPreviewCodec;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 每条连接只绘制一批虚影。新服按已确认的规则在本地选面，旧服仍接收完整场景。
 * 接收、失效和画面收集均在客户端线程执行，不向服务端回传位置。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
public final class BlockPreview {
    private static final Logger LOGGER = LoggerFactory.getLogger("TeaNeko Render");
    private final BooleanSupplier enabled;
    private @Nullable ClientPacketListener owner;
    private @Nullable LocalPreviewSession session;
    private long sequence;
    private int remaining;
    private @Nullable Plan current;

    /** @param enabled 当前是否允许本地绘制 */
    public BlockPreview(BooleanSupplier enabled) {
        this.enabled = enabled;
    }

    /** 退出通知可来自网络线程，排队期间旧连接不能撤销新连接的计划。 */
    public void register() {
        PayloadTypeRegistry.clientboundPlay().register(LocalPreviewPayload.TYPE, LocalPreviewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LocalPreviewPayload.TYPE, LocalPreviewPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(LocalPreviewPayload.TYPE, (payload, context) -> {
            var connection = context.client().getConnection();
            var channel = session;
            if (channel == null || connection == null || owner != connection || !connection.isAcceptingMessages()
                    || context.responseSender() != ClientPlayNetworking.getSender()
                    || !ClientPlayNetworking.canSend(LocalPreviewPayload.TYPE)) {
                return;
            }
            try {
                var response = channel.receive(LocalPreviewCodec.decode(payload.data()));
                if (response != null) {
                    send(response);
                }
            } catch (RuntimeException | LinkageError failure) {
                failed(channel, failure);
            }
        });
        PayloadTypeRegistry.clientboundPlay().register(PreviewPayload.TYPE, PreviewPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(PreviewPayload.TYPE, (payload, context) -> {
            var client = context.client();
            var connection = client.getConnection();
            if (connection != null && connection.isAcceptingMessages() && (owner != connection || session == null)
                    && context.responseSender() == ClientPlayNetworking.getSender()) {
                receive(connection, client, payload.data());
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> client.execute(() -> {
            if (owner == connection) {
                reset(null);
            }
        }));
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear());
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            var plan = current;
            if (level == Minecraft.getInstance().level && (session != null
                    || plan != null && plan.containsChunk(chunk.getPos().x(), chunk.getPos().z()))) {
                clear();
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> reset(null));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        LevelRenderEvents.COLLECT_SUBMITS.register(this::collect);
    }

    /** 清除借用的模型和所有坐标。保留本连接的序号，迟到帧不能恢复已撤销的预览。 */
    public void clear() {
        current = null;
        remaining = 0;
        var local = session == null ? null : session.active();
        if (local != null) {
            local.clear();
        }
    }

    /** 连接更换后两个协议的代次都必须作废。 */
    private void reset(@Nullable ClientPacketListener connection) {
        clear();
        owner = connection;
        sequence = 0;
        session = null;
    }

    /** 通道首次可用或主动切换开关时才发起协商。没有 v2 的旧服继续按原寿命核验场景。 */
    private void tick(Minecraft client) {
        var connection = client.getConnection();
        if (connection == null || !connection.isAcceptingMessages()) {
            if (owner != null) {
                reset(null);
            }
            return;
        }
        if (owner != connection) {
            reset(connection);
        }
        if (!ClientPlayNetworking.canSend(LocalPreviewPayload.TYPE)) {
            if (session != null) {
                clear();
                session = null;
            }
            var plan = current;
            if (plan != null && (--remaining <= 0 || !valid(client, plan))) {
                clear();
            }
            return;
        }
        if (client.player == null || client.level == null) {
            clear();
            return;
        }
        boolean show = enabled.getAsBoolean();
        var channel = session;
        ILocalPreviewPacket outgoing;
        if (channel == null || channel.hello.enabled() != show) {
            clear();
            channel = new LocalPreviewSession(show);
            session = channel;
            outgoing = channel.hello;
        } else {
            outgoing = channel.tick();
        }
        if (outgoing != null) {
            try {
                send(outgoing);
            } catch (RuntimeException | LinkageError failure) {
                failed(channel, failure);
            }
        }
    }

    private static void send(ILocalPreviewPacket packet) {
        ClientPlayNetworking.send(new LocalPreviewPayload(LocalPreviewCodec.encode(packet)));
    }

    /** 先使本地能力失效，再通知原连接。即便发送失败也不能继续绘制旧规则。 */
    private void failed(LocalPreviewSession channel, Throwable failure) {
        var revoke = channel.revoke();
        if (revoke != null && session == channel && owner != null && owner.isAcceptingMessages()
                && owner == Minecraft.getInstance().getConnection()
                && ClientPlayNetworking.canSend(LocalPreviewPayload.TYPE)) {
            try {
                send(revoke);
            } catch (RuntimeException | LinkageError sending) {
                failure.addSuppressed(sending);
            }
        }
        LOGGER.warn("本地预览已停止，保留服务端判定。", failure);
    }

    /** 完整解码后整批替换。相同心跳只续期，不重新解析模型。 */
    private void receive(ClientPacketListener connection, Minecraft client, byte[] data) {
        if (owner != connection) {
            reset(connection);
        }
        try {
            var frame = BlockPreviewFrame.decode(data);
            if (frame.sequence() <= sequence) {
                return;
            }
            sequence = frame.sequence();
            var scene = frame.scene().orElse(null);
            var level = client.level;
            var player = client.player;
            if (scene == null || level == null || player == null || !enabled.getAsBoolean()) {
                clear();
                return;
            }
            var plan = current;
            if (plan == null || !plan.scene.equals(scene)) {
                clear();
                var hit = scene.anchor();
                var anchor = new BlockPos(hit.x(), hit.y(), hit.z());
                var identity = new CompoundTag();
                identity.putString("teanekomc:item/type", scene.tool());
                var tool = new CompoundTag();
                tool.put("PublicBukkitValues", identity);
                var main = player.getMainHandItem();
                var offhand = player.getOffhandItem();
                var dataTag = main.get(DataComponents.CUSTOM_DATA);
                if (!matches(client, level, scene, anchor) || dataTag == null || !dataTag.matchedBy(tool)
                        || main.getCount() != scene.count() || offhand.getCount() != scene.amount()
                        || !BuiltInRegistries.ITEM.getKey(offhand.getItem()).toString().equals(scene.item())) {
                    return;
                }
                var ghosts = BlockGhost.bake(client, level, scene);
                if (ghosts.isEmpty()) {
                    return;
                }
                plan = new Plan(scene, anchor, level.getBlockState(anchor), main.copy(), offhand.copy(), ghosts);
            } else if (!valid(client, plan)) {
                clear();
                return;
            }
            current = plan;
            remaining = BlockPreviewFrame.LIFETIME_TICKS;
        } catch (IllegalArgumentException failure) {
            clear();
            LOGGER.debug("已忽略当前版本无法读取的方块预览。", failure);
        }
    }

    /** 检查计划能否保留。服务端按玩家刻取样，帧抵达时客户端可能已短暂移开准星。 */
    private static boolean matches(Minecraft client, ClientLevel level, Scene scene, BlockPos anchor) {
        var player = client.player;
        if (player == null || player != client.getCameraEntity() || !player.isAlive() || player.isSpectator()
                || client.gui.screen() != null || client.gui.overlay() != null
                || !level.dimension().identifier().toString().equals(scene.world())
                || !level.hasChunk(anchor.getX() >> 4, anchor.getZ() >> 4)) {
            return false;
        }
        return player.getInventory().getSelectedSlot() == scene.slot() && !level.getBlockState(anchor).isAir();
    }

    /** 方块更新可早于服务端撤销消息，任意目标变动都撤销整批，防止新旧计划拼接。 */
    private boolean valid(Minecraft client, Plan plan) {
        var level = client.level;
        var player = client.player;
        if (level == null || player == null || owner == null || owner != client.getConnection()
                || !owner.isAcceptingMessages() || !enabled.getAsBoolean() || !matches(client, level, plan.scene, plan.anchor)
                || !ItemStack.matches(player.getMainHandItem(), plan.main)
                || !ItemStack.matches(player.getOffhandItem(), plan.offhand)
                || level.getBlockState(plan.anchor) != plan.support) {
            return false;
        }
        for (var ghost : plan.ghosts) {
            var pos = ghost.pos();
            if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4) || level.getBlockState(pos) != ghost.original()) {
                return false;
            }
        }
        return true;
    }

    /** 新服随当前命中立即选面。旧服暂时偏离只跳过绘制，不延长租约。 */
    private void collect(LevelRenderContext context) {
        var client = Minecraft.getInstance();
        var level = client.level;
        var channel = session;
        if (channel != null) {
            var local = channel.active();
            if (local == null) {
                return;
            }
            var player = client.player;
            if (owner == null || owner != client.getConnection() || !owner.isAcceptingMessages()
                    || !enabled.getAsBoolean() || level == null || player == null || player != client.getCameraEntity()
                    || !player.isAlive() || client.gui.screen() != null || client.gui.overlay() != null
                    || !(client.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                    || hit.isWorldBorderHit() || hit.isInside()) {
                local.clear();
                return;
            }
            try {
                var material = local.material(player.getMainHandItem(), player.getOffhandItem());
                if (material == null) {
                    local.clear();
                } else {
                    local.submit(context, client, level, player, hit, material);
                }
            } catch (RuntimeException | LinkageError failure) {
                failed(channel, failure);
            }
            return;
        }
        var plan = current;
        if (plan == null) {
            return;
        }
        if (level == null || !valid(client, plan)) {
            clear();
            return;
        }
        if (!(client.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                || hit.isWorldBorderHit() || hit.isInside() || !plan.anchor.equals(hit.getBlockPos())
                || !hit.getDirection().name().equals(plan.scene.face())) {
            return;
        }
        for (var ghost : plan.ghosts) {
            ghost.submit(context, level);
        }
    }

    /**
     * 当前计划及首次收集时的真实方块。原版方块状态按实例共享，不保留世界对象。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Plan(Scene scene, BlockPos anchor, BlockState support, ItemStack main, ItemStack offhand,
                        List<BlockGhost> ghosts) {
        boolean containsChunk(int x, int z) {
            if (anchor.getX() >> 4 == x && anchor.getZ() >> 4 == z) {
                return true;
            }
            for (var ghost : ghosts) {
                if (ghost.pos().getX() >> 4 == x && ghost.pos().getZ() >> 4 == z) {
                    return true;
                }
            }
            return false;
        }
    }
}
