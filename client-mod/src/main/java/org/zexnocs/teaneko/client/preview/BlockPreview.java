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

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 每条连接只持有当前一批短期虚影。客户端只核对瞄准和双手，不预测放置结果，也不向服务端回传位置。
 * 接收、失效和画面收集均在客户端线程执行。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public final class BlockPreview {
    private static final Logger LOGGER = LoggerFactory.getLogger("TeaNeko Render");
    private final BooleanSupplier enabled;
    private @Nullable ClientPacketListener owner;
    private long sequence;
    private int remaining;
    private @Nullable Plan current;

    /** @param enabled 当前是否允许本地绘制 */
    public BlockPreview(BooleanSupplier enabled) {
        this.enabled = enabled;
    }

    /** 只登记下行消息。退出通知可来自网络线程，排队期间旧连接不能撤销新连接的计划。 */
    public void register() {
        PayloadTypeRegistry.clientboundPlay().register(PreviewPayload.TYPE, PreviewPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(PreviewPayload.TYPE, (payload, context) -> {
            var client = context.client();
            var connection = client.getConnection();
            if (connection != null && connection.isAcceptingMessages()
                    && context.responseSender() == ClientPlayNetworking.getSender()) {
                receive(connection, client, payload.data());
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> client.execute(() -> {
            if (owner == connection) {
                clear();
                owner = null;
            }
        }));
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear());
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            var plan = current;
            if (plan != null && level == Minecraft.getInstance().level && plan.containsChunk(chunk.getPos().x(),
                    chunk.getPos().z())) {
                clear();
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> clear());
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var plan = current;
            if (plan != null && (--remaining <= 0 || !valid(client, plan))) {
                clear();
            }
        });
        LevelRenderEvents.COLLECT_SUBMITS.register(this::collect);
    }

    /** 清除借用的模型和所有坐标。保留本连接的序号，迟到帧不能恢复已撤销的预览。 */
    public void clear() {
        current = null;
        remaining = 0;
    }

    /** 完整解码后整批替换。相同心跳只续期，不重新解析模型。 */
    private void receive(ClientPacketListener connection, Minecraft client, byte[] data) {
        if (owner != connection) {
            clear();
            owner = connection;
            sequence = 0;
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

    /** 准星必须仍指向同一实物的同一面。 */
    private static boolean matches(Minecraft client, ClientLevel level, Scene scene, BlockPos anchor) {
        var player = client.player;
        if (player == null || player != client.getCameraEntity() || !player.isAlive() || player.isSpectator()
                || client.gui.screen() != null || client.gui.overlay() != null
                || !level.dimension().identifier().toString().equals(scene.world())
                || !(client.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                || hit.isWorldBorderHit() || hit.isInside() || !anchor.equals(hit.getBlockPos())
                || !hit.getDirection().name().equals(scene.face())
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

    /** 原版收集本帧几何时再核对一次，避免两次客户端刻之间的准星移动留下旧画面。 */
    private void collect(LevelRenderContext context) {
        var plan = current;
        if (plan == null) {
            return;
        }
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level == null || !valid(client, plan)) {
            clear();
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
