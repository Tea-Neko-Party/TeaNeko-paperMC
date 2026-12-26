package org.zexnocs.folia;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.SharedConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.configuration.ServerboundSelectKnownPacks;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer.ServerResourcePackInfo;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.zexnocs.folia.storage.FoliaTestWeaver;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;
import org.zexnocs.teaneko.view.EarlyPack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

/**
 * 通过锁定构建的配置包编解码器和真实连接观察器验证免推送边界，不启动世界或外部连接。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaPackConfigurationTest {
    private static final String HASH = "bc".repeat(20);
    private static final String FINGERPRINT = "ab".repeat(32);
    private static final Identifier CHANNEL = Identifier.parse(EarlyPack.CHANNEL);
    private final UUID pack = UUID.randomUUID();
    private final ServerResourcePackInfo info =
            new ServerResourcePackInfo(pack, "https://example.org/pack.zip", HASH, false, null);
    private final FoliaDisplayTransport transport = new FoliaDisplayTransport();
    private final FoliaRenderChannel views = new FoliaRenderChannel();
    private final EmbeddedChannel channel = new EmbeddedChannel(views);

    @BeforeAll
    static void prepare() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void close() {
        channel.finishAndReleaseAll();
    }

    /** 校验生产注入器和任务队列的实际前后关系，防止升级后错过原版推包位置。 */
    @Test
    void configurationUsesRegistryRoundTripBeforeThePaperTask() throws Throwable {
        var type = ServerConfigurationPacketListenerImpl.class.getName();
        var bytes = FoliaTestWeaver.transform(Map.of(type, "FoliaPackConfigurationMixin")).get(type);
        var node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        var calls = new ArrayList<String>();
        var start = node.methods.stream().filter(m -> m.name.equals("startConfiguration")).findFirst().orElseThrow();
        for (var instruction : start.instructions) {
            if (instruction instanceof MethodInsnNode call) {
                calls.add(call.name.equals("<init>")
                        ? call.owner.substring(call.owner.lastIndexOf('/') + 1) : call.name);
            }
        }
        int optional = calls.indexOf("addOptionalTasks");
        int registry = calls.indexOf("SynchronizeRegistriesTask");
        assertTrue(registry >= 0 && registry < optional);
        assertEquals("PaperConfigurationTask", calls.get(optional + 1));
        assertEquals("add", calls.get(optional + 2));
        assertEquals("returnToWorld", calls.get(optional + 3));
    }

    @Test
    void onlyRegisteredServerPackCanStartNegotiation() throws Exception {
        assertNull(views.offerPack(info));
        assertThrows(IllegalArgumentException.class, () -> transport.registerPack(pack, "", FINGERPRINT));
        assertThrows(IllegalArgumentException.class, () -> transport.registerPack(pack, HASH, HASH));
        try (var registration = transport.registerPack(pack, HASH.toUpperCase(), FINGERPRINT)) {
            assertThrows(IllegalStateException.class, () -> transport.registerPack(pack, HASH, FINGERPRINT));
            assertNull(views.offerPack(new ServerResourcePackInfo(UUID.randomUUID(), info.url(), HASH, false, null)));
            assertNull(views.offerPack(new ServerResourcePackInfo(pack, info.url(), "01".repeat(20), false, null)));
            var nonce = offer(views);
            send(channel, new EarlyPack(nonce, 0, FINGERPRINT));
            assertFalse(views.bundledPack(pack, HASH));
        }
        try (var replacement = transport.registerPack(pack, HASH, FINGERPRINT)) {
            assertFalse(views.selectPack(info));
        }
    }

    @Test
    void requiredPackAlwaysUsesTheVanillaTaskEvenWhenLocalFilesMatch() throws Exception {
        var required = new ServerResourcePackInfo(pack, info.url(), HASH, true, null);
        try (var registration = transport.registerPack(pack, HASH, FINGERPRINT)) {
            assertNull(views.offerPack(required));
            send(channel, new EarlyPack(offer(views), 0, FINGERPRINT));
            assertFalse(views.selectPack(required));
            assertFalse(views.selectPack(info));
            assertFalse(views.resourcesAvailable(pack, HASH));
            var push = new ClientboundResourcePackPushPacket(pack, info.url(), HASH, true, Optional.empty());
            channel.writeOutbound(push);
            assertSame(push, channel.readOutbound());
            assertFalse(views.resourcesAvailable(pack, HASH));
            var loaded = new ServerboundResourcePackPacket(pack, ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED);
            channel.writeInbound(loaded);
            assertSame(loaded, channel.readInbound());
            assertTrue(views.resourcesAvailable(pack, HASH));
            assertFalse(views.bundledPack(pack, HASH));
        }
    }

    @Test
    void rejectsMismatchesMissingAnswersAndLateSuccess() throws Exception {
        try (var registration = transport.registerPack(pack, HASH, FINGERPRINT)) {
            var nonce = offer(views);
            assertFalse(views.selectPack(info));
            send(channel, new EarlyPack(nonce, 0, FINGERPRINT));
            assertFalse(views.bundledPack(pack, HASH));
            var late = new EarlyPack(offer(views), 0, FINGERPRINT);
            var barrier = new ServerboundSelectKnownPacks(List.of());
            channel.writeInbound(barrier);
            assertSame(barrier, channel.readInbound());
            send(channel, late);
            assertFalse(views.selectPack(info));
            var stale = new EarlyPack(offer(views), 0, "cd".repeat(32));
            send(channel, stale);
            send(channel, new EarlyPack(stale.nonce(), 0, FINGERPRINT));
            assertFalse(views.selectPack(info));
            send(channel, new EarlyPack(offer(views), 1, FINGERPRINT));
            assertFalse(views.selectPack(info));
            var bytes = new EarlyPack(offer(views), 0, FINGERPRINT).encode();
            for (int field : new int[]{0, 1}) {
                var unknown = bytes.clone();
                unknown[field]++;
                assertTrue(EarlyPack.decode(unknown).isEmpty());
            }
            assertTrue(EarlyPack.decode(new byte[0]).isEmpty());
            assertTrue(EarlyPack.decode(Arrays.copyOf(bytes, bytes.length - 1)).isEmpty());
            assertTrue(EarlyPack.decode(Arrays.copyOf(bytes, bytes.length + 1)).isEmpty());
            assertFalse(views.selectPack(info));
        }
    }

    @Test
    void menusAndWorldViewsRequireTheSameConnectionHashAndRealSuccess() {
        var observer = mock(IFoliaViewObserver.class);
        views.bind("minecraft:overworld", pack, HASH, observer);
        var other = UUID.randomUUID();
        for (var id : List.of(other, pack)) {
            var push = new ClientboundResourcePackPushPacket(id, info.url(), HASH, false, Optional.empty());
            channel.writeOutbound(push);
            assertSame(push, channel.readOutbound());
            assertFalse(views.resourcesAvailable(pack, HASH));
            var loaded = new ServerboundResourcePackPacket(id, ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED);
            channel.writeInbound(loaded);
            assertSame(loaded, channel.readInbound());
            assertEquals(id.equals(pack), views.resourcesAvailable(pack, HASH));
        }
        assertFalse(views.resourcesAvailable(pack, "12".repeat(20)));
        assertFalse(views.bundledPack(pack, HASH));
        channel.writeOutbound(new ClientboundResourcePackPopPacket(Optional.of(pack)));
        assertFalse(views.resourcesAvailable(pack, HASH));
        var states = inOrder(observer);
        states.verify(observer).ready(true);
        states.verify(observer).ready(false);
    }

    @Test
    void reloadRequiresANewerRevisionAndCannotOverrideANewVanillaRequest() throws Exception {
        var observer = mock(IFoliaViewObserver.class);
        try (var registration = transport.registerPack(pack, HASH, FINGERPRINT)) {
            var nonce = offer(views);
            send(channel, new EarlyPack(nonce, 0, FINGERPRINT));
            var barrier = new ServerboundSelectKnownPacks(List.of());
            channel.writeInbound(barrier);
            assertSame(barrier, channel.readInbound());
            assertTrue(views.selectPack(info));
            assertTrue(views.bundledPack(pack, HASH));
            assertTrue(views.resourcesAvailable(pack, HASH));
            assertFalse(views.bundledPack(UUID.randomUUID(), HASH));
            assertFalse(views.bundledPack(pack, "12".repeat(20)));
            views.bind("minecraft:overworld", pack, HASH, observer);
            send(channel, new EarlyPack(nonce, 2, ""));
            send(channel, new EarlyPack(nonce, 1, FINGERPRINT));
            assertFalse(views.bundledPack(pack, HASH));
            send(channel, new EarlyPack(nonce, 3, FINGERPRINT));
            assertTrue(views.bundledPack(pack, HASH));
            var push = new ClientboundResourcePackPushPacket(pack, info.url(), HASH, true, Optional.empty());
            channel.writeOutbound(push);
            assertSame(push, channel.readOutbound());
            send(channel, new EarlyPack(nonce, 4, FINGERPRINT));
            assertFalse(views.bundledPack(pack, HASH));
            assertNull(views.offerPack(info));
            var states = inOrder(observer);
            states.verify(observer).ready(true);
            states.verify(observer).ready(false);
            states.verify(observer).ready(true);
            states.verify(observer).ready(false);
            states.verifyNoMoreInteractions();
        }
    }

    @Test
    void restartOnlyReusesIdenticalAssetsAndReconnectNeverInheritsTheAnswer() throws Exception {
        EarlyPack answer;
        try (var registration = transport.registerPack(pack, HASH, FINGERPRINT)) {
            answer = new EarlyPack(offer(views), 0, FINGERPRINT);
            send(channel, answer);
            assertTrue(views.selectPack(info));
        }
        assertFalse(views.bundledPack(pack, HASH));
        try (var replacement = transport.registerPack(pack, HASH, "dd".repeat(32))) {
            assertFalse(views.bundledPack(pack, HASH));
        }
        try (var replacement = transport.registerPack(pack, HASH, FINGERPRINT)) {
            assertTrue(views.bundledPack(pack, HASH));
            channel.writeOutbound(new ClientboundResourcePackPopPacket(Optional.empty()));
            assertFalse(views.bundledPack(pack, HASH));
            var latest = new EarlyPack(offer(views), 0, FINGERPRINT);
            send(channel, latest);
            assertTrue(views.selectPack(info));
            channel.close();
            assertFalse(views.bundledPack(pack, HASH));
            var reconnected = new FoliaRenderChannel();
            var next = new EmbeddedChannel(reconnected);
            try {
                assertNotEquals(latest.nonce(), offer(reconnected));
                send(next, latest);
                assertFalse(reconnected.selectPack(info));
            } finally {
                next.finishAndReleaseAll();
            }
        }
    }

    /** 走原生配置编码器，确认实际线上字节包含完整通道和询问号。 */
    private UUID offer(FoliaRenderChannel target) {
        var offer = target.offerPack(info);
        assertNotNull(offer);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ClientboundCustomPayloadPacket.CONFIG_STREAM_CODEC.encode(buffer, offer);
            assertEquals(CHANNEL, buffer.readIdentifier());
            var bytes = new byte[buffer.readableBytes()];
            buffer.readBytes(bytes);
            var request = EarlyPack.decode(bytes).orElseThrow();
            assertEquals(-1, request.revision());
            return request.nonce();
        } finally {
            buffer.release();
        }
    }

    /** 走实际入站解码器，消息必须继续交由原版处理。 */
    private static void send(EmbeddedChannel socket, EarlyPack response) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeIdentifier(CHANNEL);
            buffer.writeBytes(response.encode());
            var packet = ServerboundCustomPayloadPacket.STREAM_CODEC.decode(buffer);
            assertTrue(packet.payload() instanceof DiscardedPayload);
            socket.writeInbound(packet);
            assertSame(packet, socket.readInbound());
        } finally {
            buffer.release();
        }
    }
}
