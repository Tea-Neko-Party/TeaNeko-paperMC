package org.zexnocs.folia;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.GameType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.bridge.FoliaNpcTrack;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一条连接的原生人形跟踪。仅在 Netty 事件循环读写，以发往本人的实际数据为准。
 * 原生配对可以早于插件订阅或资源确认。保留身份及原始标志，不缓存实体、整包或档案。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaMannequins {
    private static final EntityDataAccessor<Byte> FLAGS =
            FoliaDisplayTransport.field(Entity.class, "DATA_SHARED_FLAGS_ID", EntityDataSerializers.BYTE);
    private static final int INVISIBLE = 1 << Entity.FLAG_INVISIBLE;
    private final Map<Integer, Pairing> tracked = new HashMap<>();
    private final Map<String, String> teams = new HashMap<>();
    private final ChannelHandlerContext context;
    private volatile @Nullable IFoliaViewObserver requested;
    private @Nullable IFoliaViewObserver viewer;
    private boolean spectator = true;
    private long generation;

    FoliaMannequins(ChannelHandlerContext context) {
        this.context = context;
    }

    /**
     * 原生编号再次生成就替换整项。票据只在原生包成功写入且允许投影期间有效。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private static final class Pairing {
        final int id;
        final UUID uuid;
        byte flags;
        boolean sent;
        @Nullable FoliaNpcTrack ticket;
        int display;

        Pairing(ClientboundAddEntityPacket spawn) {
            id = spawn.getId();
            uuid = spawn.getUUID();
        }

        ClientboundSetEntityDataPacket visibility(boolean hide) {
            return new ClientboundSetEntityDataPacket(id, List.of(
                    DataValue.create(FLAGS, hide ? (byte) (flags | INVISIBLE) : flags)));
        }
    }

    /** 订阅切换和资源回执都与出站包串行。解绑时不能依赖玩家调度仍在运行。 */
    void bind(@Nullable IFoliaViewObserver next) {
        requested = next;
        if (!context.executor().inEventLoop()) {
            context.executor().execute(this::applyBinding);
        } else {
            applyBinding();
        }
    }

    /** 玩家域提交的登记可能晚于网络端撤销任务执行，始终取最后请求。 */
    private void applyBinding() {
        var next = requested;
        if (viewer == next) {
            return;
        }
        if (viewer != null) {
            tracked.values().forEach(pair -> revoke(pair, true));
        }
        viewer = next;
        if (next != null) {
            tracked.values().forEach(this::refresh);
        }
    }

    /** 不同世界的原生配对随旧世界销毁，同世界重生则保留实际跟踪关系供重新绑定。 */
    void reset(boolean changedWorld, @Nullable GameType mode) {
        if (changedWorld) {
            tracked.clear();
        }
        bind(null);
        spectator = mode == null || mode == GameType.SPECTATOR;
    }

    /** 断开后不再写包。 */
    void close() {
        tracked.clear();
        teams.clear();
        requested = null;
        viewer = null;
    }

    /** 旁观、真实隐身、发光轮廓、着火及可能共享队伍可见性均保留原生绘制。 */
    private void refresh(Pairing pair) {
        if (viewer == null || !pair.sent || spectator || (pair.flags & (INVISIBLE | 0x40 | 1)) != 0
                || teams.containsKey(pair.uuid.toString())) {
            revoke(pair, true);
        } else if (pair.ticket == null) {
            pair.ticket = new FoliaNpcTrack(pair.id, pair.uuid, ++generation);
            viewer.mannequin(pair.ticket, true);
        }
    }

    /** 有效配对仍在才恢复最新原值。已离场或已复用的编号不得再收到旧元数据。 */
    private void revoke(Pairing pair, boolean restore) {
        if (pair.ticket != null && viewer != null) {
            viewer.mannequin(pair.ticket, false);
            pair.ticket = null;
        }
        if (pair.display != 0) {
            withdraw(pair, restore);
        }
    }

    private void withdraw(Pairing pair, boolean restore) {
        var remove = new ClientboundRemoveEntitiesPacket(pair.display);
        pair.display = 0;
        context.writeAndFlush(restore ? new ClientboundBundlePacket(List.of(pair.visibility(false), remove)) : remove);
    }

    /** 玩家域只移交已准备好的私有包，最终交接与原生元数据修改均由同一事件循环执行。 */
    void project(FoliaNpcTrack ticket, int id, List<Packet<? super ClientGamePacketListener>> packets) {
        context.executor().execute(() -> {
            var pair = tracked.get(ticket.entityId());
            if (viewer != requested || pair == null || !ticket.equals(pair.ticket)
                    || pair.display != 0 && pair.display != id) {
                return;
            }
            if (packets.isEmpty()) {
                if (pair.display != 0) {
                    withdraw(pair, true);
                }
                return;
            }
            var batch = packets;
            if (pair.display == 0) {
                batch = new ArrayList<>(packets);
                batch.add(pair.visibility(true));
                pair.display = id;
            }
            context.writeAndFlush(new ClientboundBundlePacket(batch)).addListener(result -> {
                if (!result.isSuccess() && ticket.equals(pair.ticket) && pair.display == id) {
                    pair.sent = false;
                    revoke(pair, true);
                }
            });
        });
    }

    /** 保留组合包的先后次序，只有命中本连接正在遮蔽的标志才重建投递副本。 */
    Object outbound(Object message, ChannelPromise promise) {
        if (message instanceof ClientboundBundlePacket bundle) {
            var updates = new ArrayList<Packet<? super ClientGamePacketListener>>();
            boolean changed = false;
            for (var packet : bundle.subPackets()) {
                var replacement = inspect(packet, promise);
                changed |= replacement != null;
                updates.add(replacement == null ? packet : replacement);
            }
            return changed ? new ClientboundBundlePacket(updates) : message;
        }
        var replacement = inspect(message, promise);
        return replacement == null ? message : replacement;
    }

    /**
     * 配对先登记为在途，以便捕获同一批的非默认元数据。写成功后才向观察者发票。
     * 档案和其余元数据始终原样透传，回退时无需重放旧档案。
     */
    private @Nullable ClientboundSetEntityDataPacket inspect(Object packet, ChannelPromise promise) {
        if (packet instanceof ClientboundAddEntityPacket spawn) {
            var old = tracked.remove(spawn.getId());
            if (old != null) {
                revoke(old, false);
            }
            if (spawn.getType() == EntityTypes.MANNEQUIN) {
                var pair = new Pairing(spawn);
                tracked.put(pair.id, pair);
                promise.addListener(result -> {
                    if (!result.isSuccess()) {
                        tracked.remove(pair.id, pair);
                    } else if (tracked.get(pair.id) == pair) {
                        pair.sent = true;
                        refresh(pair);
                    }
                });
            }
        } else if (packet instanceof ClientboundRemoveEntitiesPacket removed && !tracked.isEmpty()) {
            for (int id : removed.entityIds()) {
                var old = tracked.remove(id);
                if (old != null) {
                    revoke(old, false);
                }
            }
        } else if (packet instanceof ClientboundSetEntityDataPacket data && !tracked.isEmpty()) {
            var pair = tracked.get(data.id());
            if (pair != null) {
                var values = data.packedItems();
                for (int i = 0; i < values.size(); i++) {
                    var value = values.get(i);
                    if (value.id() == FLAGS.id()) {
                        if (value.serializer() != FLAGS.serializer() || !(value.value() instanceof Byte flags)) {
                            tracked.remove(pair.id);
                            revoke(pair, true);
                            return null;
                        }
                        pair.flags = flags;
                        refresh(pair);
                        if (pair.display != 0) {
                            var copy = new ArrayList<>(values);
                            copy.set(i, DataValue.create(FLAGS, (byte) (flags | INVISIBLE)));
                            return new ClientboundSetEntityDataPacket(pair.id, copy);
                        }
                        break;
                    }
                }
            }
        } else if (packet instanceof ClientboundGameEventPacket event
                && event.getEvent() == ClientboundGameEventPacket.CHANGE_GAME_MODE) {
            spectator = (int) event.getParam() == GameType.SPECTATOR.getId();
            tracked.values().forEach(this::refresh);
        } else if (packet instanceof ClientboundSetPlayerTeamPacket team) {
            // 客户端按实体 UUID 字符串查非玩家队伍。保守保留所有入队人形，避免同队穿透隐身。
            if (team.getTeamAction() == ClientboundSetPlayerTeamPacket.Action.REMOVE) {
                teams.values().removeIf(team.getName()::equals);
            } else if (team.getPlayerAction() != null) {
                for (var member : team.getPlayers()) {
                    if (member.length() == 36) {
                        if (team.getPlayerAction() == ClientboundSetPlayerTeamPacket.Action.ADD) {
                            teams.put(member, team.getName());
                        } else {
                            teams.remove(member, team.getName());
                        }
                    }
                }
            }
            tracked.values().forEach(this::refresh);
        }
        return null;
    }
}
