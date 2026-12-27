package org.zexnocs.teaneko.client.menu;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.ILargeMenuPacket;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Challenge;
import org.zexnocs.teaneko.view.ILargeMenuPacket.End;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Frame;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Hello;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Offer;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Ready;
import org.zexnocs.teaneko.view.LargeMenuCodec;
import org.zexnocs.teaneko.view.MenuHighlights;

import java.util.UUID;

/**
 * 巨型箱子的独立连接协商。客户端线程只在当前连接的真实窗口上比对导航书，不依赖世界渲染的启停。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public final class LargeMenuClient {
    private static final int OFFER_TICKS = 60;
    private static @Nullable ClientPacketListener owner;
    private static @Nullable UUID nonce;
    private static @Nullable UUID capability;
    private static @Nullable Offer offer;
    private static int remaining;

    private LargeMenuClient() {
    }

    /** 在初始化阶段登记一次通道。断线回调可能排队到下一次进服之后，必须核对原连接。 */
    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(LargeMenuPayload.TYPE, LargeMenuPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LargeMenuPayload.TYPE, LargeMenuPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(LargeMenuPayload.TYPE, (payload, context) -> {
            if (context.player() == context.client().player && context.player().connection == owner) {
                receive(context.client(), payload);
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> client.execute(() -> {
            if (owner == connection) {
                clear(client, true);
            }
        }));
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear(client, false));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> clear(client, true));
        ClientTickEvents.END_CLIENT_TICK.register(LargeMenuClient::tick);
    }

    /**
     * 这里只替换原版的初始界面对象。收到完整增强帧之前保留原版绘制，不二次开窗。
     *
     * @param original 原版为本次开窗创建的界面
     * @return 当前玩家的已协商插件箱子视图，其他情况原样返回
     */
    public static Screen view(Screen original) {
        if (capability == null || original.getClass() != ContainerScreen.class
                || !MenuHighlights.TITLE_INSERTION.equals(original.getTitle().getStyle().getInsertion())) {
            return original;
        }
        var client = Minecraft.getInstance();
        var menu = ((ContainerScreen) original).getMenu();
        if (owner != client.getConnection() || client.player == null || client.player.containerMenu != menu) {
            return original;
        }
        return new LargeChestScreen(menu, client.player.getInventory(), original.getTitle(), LargeMenuClient::send);
    }

    /** 只在支持通道的本次连接发起一次握手。导航书可随原版槽位同步稍晚到达。 */
    private static void tick(Minecraft client) {
        var connection = client.getConnection();
        if (owner != null && (connection != owner || !owner.isAcceptingMessages()
                || !ClientPlayNetworking.canSend(LargeMenuPayload.TYPE))) {
            clear(client, true);
        }
        if (client.level == null || client.player == null || connection == null || !connection.isAcceptingMessages()) {
            return;
        }
        if (owner == null && ClientPlayNetworking.canSend(LargeMenuPayload.TYPE)) {
            owner = connection;
            nonce = UUID.randomUUID();
            send(new Hello(nonce));
        }
        if (offer == null) {
            return;
        }
        if (--remaining <= 0) {
            offer = null;
        } else if (client.gui.screen() instanceof LargeChestScreen screen
                && screen.getMenu() == client.player.containerMenu && marked(screen, offer)) {
            var matched = offer;
            offer = null;
            screen.attach(matched);
        }
    }

    /** @return 必须同时匹配上栏、书的材质和本次会话修订，不能把玩家背包里的书当成标记 */
    private static boolean marked(LargeChestScreen screen, Offer candidate) {
        var menu = screen.getMenu();
        if (candidate.markerSlot() < 0 || candidate.markerSlot() >= menu.getRowCount() * 9) {
            return false;
        }
        var item = menu.getSlot(candidate.markerSlot()).getItem();
        var data = item.get(DataComponents.CUSTOM_DATA);
        if (!item.is(Items.BOOK) || data == null) {
            return false;
        }
        var values = new CompoundTag();
        values.putString(ILargeMenuPacket.MARKER_KEY, candidate.marker());
        var tag = new CompoundTag();
        tag.put("PublicBukkitValues", values);
        return data.matchedBy(tag);
    }

    /** 过期连接或窗口的响应不能更新新界面，协议无效则只撤除本次增强。 */
    private static void receive(Minecraft client, LargeMenuPayload payload) {
        var screen = client.gui.screen() instanceof LargeChestScreen current
                && client.player != null && client.player.containerMenu == current.getMenu() ? current : null;
        try {
            switch (LargeMenuCodec.decodeServer(payload.data())) {
                case Challenge challenge -> {
                    if (challenge.nonce().equals(nonce)) {
                        nonce = null;
                        capability = challenge.capability();
                        send(new Ready(capability));
                    }
                }
                case Offer candidate -> {
                    if (candidate.capability().equals(capability)) {
                        offer = candidate;
                        remaining = OFFER_TICKS;
                    }
                }
                case Frame part -> {
                    if (screen != null) {
                        screen.receive(part);
                    }
                }
                case End end -> {
                    if (offer != null && offer.capability().equals(end.capability())
                            && offer.session().equals(end.session()) && offer.revision() <= end.revision()) {
                        offer = null;
                    }
                    if (screen != null) {
                        screen.end(end);
                    }
                }
                default -> throw new IllegalArgumentException("收到了方向不符的巨型箱子消息。");
            }
        } catch (IllegalArgumentException invalid) {
            offer = null;
            if (screen != null) {
                screen.fallback(true);
            }
        }
    }

    /** @return 发送时通道与连接仍有效，失效时不得将请求转交新连接 */
    private static boolean send(ILargeMenuPacket packet) {
        if (owner == null || owner != Minecraft.getInstance().getConnection() || !owner.isAcceptingMessages()
                || !ClientPlayNetworking.canSend(LargeMenuPayload.TYPE)) {
            return false;
        }
        ClientPlayNetworking.send(new LargeMenuPayload(LargeMenuCodec.encode(packet)));
        return true;
    }

    private static void clear(Minecraft client, boolean disconnect) {
        offer = null;
        if (client.gui.screen() instanceof LargeChestScreen screen) {
            screen.fallback(!disconnect);
        }
        if (disconnect) {
            owner = null;
            nonce = null;
            capability = null;
        }
    }
}
