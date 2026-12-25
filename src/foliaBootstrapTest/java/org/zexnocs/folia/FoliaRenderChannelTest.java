package org.zexnocs.folia;

import io.netty.channel.embedded.EmbeddedChannel;
import it.unimi.dsi.fastutil.shorts.Short2ObjectLinkedOpenHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket.Action;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.CommonPlayerSpawnInfo;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BarrierBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 使用实际协议包和 Netty 出站队列复核区块发布时机、世界切换及资源包确认。
 * 每次测试持有独立连接，不需要启动世界或建立外部连接。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.3.2
 * @version MC-1.8.0
 */
final class FoliaRenderChannelTest {
    private static final String WORLD = "minecraft:overworld";
    private static final String HASH = "be".repeat(20);
    private final UUID pack = UUID.randomUUID();
    private final FoliaRenderChannel handler = new FoliaRenderChannel();
    private final EmbeddedChannel channel = new EmbeddedChannel(handler);
    private final IFoliaViewObserver observer = mock(IFoliaViewObserver.class);

    /** 重生包编解码器依赖原版注册表，需要先完成版本识别与静态注册。 */
    @BeforeAll
    static void prepareRegistry() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** 即使断言失败，也要释放尚未读取的入站和出站消息。 */
    @AfterEach
    void close() {
        channel.finishAndReleaseAll();
    }

    /** 加载真实适配器时逐项验证 Display 的缩放、旋转和物品元数据类型。 */
    @Test
    void pinnedDisplayMetadataSupportsIndependentScale() {
        assertDoesNotThrow(FoliaDisplayTransport::new);
    }

    @Test
    void failedWriteDoesNotPublishAndForgetWaitsForFlush() {
        changeWorld(WORLD);
        handler.bind(WORLD, pack, HASH, observer);
        verify(observer).ready(false);
        var chunk = mock(ClientboundLevelChunkWithLightPacket.class);
        when(chunk.x()).thenReturn(-9);
        when(chunk.z()).thenReturn(3);

        var sent = channel.write(chunk);
        assertFalse(sent.isDone());
        verifyNoMoreInteractions(observer);
        channel.flush();
        assertTrue(sent.isSuccess());
        verify(observer).chunk(-9, 3, true);
        var resent = channel.write(chunk);
        verifyNoMoreInteractions(observer);
        channel.flush();
        assertTrue(resent.isSuccess());
        verify(observer).chunkResent(-9, 3);
        var forget = new ClientboundForgetLevelChunkPacket(new ChunkPos(-9, 3));
        var removed = channel.write(forget);
        verifyNoMoreInteractions(observer);
        channel.flush();
        assertTrue(removed.isSuccess());
        verify(observer).chunk(-9, 3, false);

        var pending = channel.write(chunk);
        channel.close();
        assertTrue(pending.isDone());
        assertFalse(pending.isSuccess());
        verify(observer).disconnected();
        verifyNoMoreInteractions(observer);
        assertThrows(IllegalStateException.class, () -> handler.bind(WORLD, pack, HASH, observer));
    }

    @Test
    void worldChangesReplayOnlyTheCurrentChunksAndRetiredDetachDoesNotUnbindANewViewer() {
        changeWorld(WORLD);
        var chunk = mock(ClientboundLevelChunkWithLightPacket.class);
        when(chunk.x()).thenReturn(-1);
        when(chunk.z()).thenReturn(-7);
        channel.writeOutbound(chunk);
        var detach = handler.bind(WORLD, pack, HASH, observer);
        verify(observer).chunk(-1, -7, true);
        changeWorld("minecraft:the_nether");
        verify(observer).reset();
        detach.run();

        var next = mock(IFoliaViewObserver.class);
        handler.bind("minecraft:the_nether", pack, HASH, next);
        detach.run();
        verify(next).ready(false);
        verifyNoMoreInteractions(next);
        clearInvocations(observer);
        channel.writeOutbound(chunk);
        channel.writeOutbound(chunk);
        verify(next).chunk(-1, -7, true);
        verify(next).chunkResent(-1, -7);
        changeWorld("minecraft:the_nether");
        verify(next).reset();
        var pending = channel.write(chunk);
        channel.close();
        assertFalse(pending.isSuccess());
        verify(next).disconnected();
        verifyNoMoreInteractions(next);
        verifyNoInteractions(observer);
    }

    /** 区块首次送达前、移除后和旧世界订阅均不能改写同坐标的玻璃。 */
    @Test
    void masksOnlyVisibleGlassInTheBoundDimension() {
        changeWorld(WORLD);
        channel.readOutbound();
        handler.bind(WORLD, pack, HASH, observer);
        var chunk = mock(ClientboundLevelChunkWithLightPacket.class);
        when(chunk.x()).thenReturn(-2);
        when(chunk.z()).thenReturn(2);
        var pos = new BlockPos(-17, -17, 35);
        var glass = new ClientboundBlockUpdatePacket(pos, Blocks.GLASS.defaultBlockState());
        when(observer.hideGlass(-17, -17, 35)).thenReturn(true);
        clearInvocations(observer);

        channel.write(chunk);
        channel.writeOutbound(glass);
        assertSame(chunk, channel.readOutbound());
        assertSame(glass, channel.readOutbound());
        verify(observer).chunk(-2, 2, true);
        verifyNoMoreInteractions(observer);
        channel.writeOutbound(glass);
        ClientboundBlockUpdatePacket masked = channel.readOutbound();
        assertNotSame(glass, masked);
        assertEquals(pos, masked.getPos());
        assertSame(Blocks.BARRIER.defaultBlockState(), masked.getBlockState());
        assertFalse(masked.getBlockState().getValue(BarrierBlock.WATERLOGGED));
        assertSame(Blocks.GLASS.defaultBlockState(), glass.getBlockState());
        assertNull(channel.readOutbound());
        verify(observer).hideGlass(-17, -17, 35);

        var stone = new ClientboundBlockUpdatePacket(pos, Blocks.STONE.defaultBlockState());
        var adjacent = new ClientboundBlockUpdatePacket(new BlockPos(-16, -17, 35), glass.getBlockState());
        var forget = new ClientboundForgetLevelChunkPacket(new ChunkPos(-2, 2));
        channel.writeOutbound(stone, adjacent, forget);
        assertSame(stone, channel.readOutbound());
        assertSame(adjacent, channel.readOutbound());
        assertSame(forget, channel.readOutbound());
        verify(observer).chunk(-2, 2, false);
        channel.writeOutbound(glass);
        assertSame(glass, channel.readOutbound());
        changeWorld("minecraft:the_nether");
        channel.readOutbound();
        verify(observer).reset();
        channel.writeOutbound(chunk, chunk);
        channel.writeOutbound(glass);
        assertSame(chunk, channel.readOutbound());
        assertSame(chunk, channel.readOutbound());
        assertSame(glass, channel.readOutbound());
        verifyNoMoreInteractions(observer);
    }

    /** 同一区块节的共享更新只改写该观察者指定的玻璃，保留顺序、其他状态和另一连接的原包。 */
    @Test
    void sectionCopyKeepsUnrelatedStatesAndOtherViewersIntact() {
        var first = new BlockPos(-17, -17, 35);
        var second = new BlockPos(-32, -32, 47);
        var untouched = new BlockPos(-27, -31, 36);
        var tinted = new BlockPos(-19, -29, 41);
        var wet = new BlockPos(-23, -28, 37);
        var expected = new LinkedHashMap<BlockPos, BlockState>();
        expected.put(tinted, Blocks.TINTED_GLASS.defaultBlockState());
        expected.put(first, Blocks.GLASS.defaultBlockState());
        expected.put(untouched, Blocks.GLASS.defaultBlockState());
        expected.put(second, Blocks.GLASS.defaultBlockState());
        expected.put(wet, Blocks.BARRIER.defaultBlockState().setValue(BarrierBlock.WATERLOGGED, true));
        var states = new Short2ObjectLinkedOpenHashMap<BlockState>();
        expected.forEach((pos, state) -> states.put(SectionPos.sectionRelativePos(pos), state));
        var shared = new ClientboundSectionBlocksUpdatePacket(SectionPos.of(first), states);
        var chunk = mock(ClientboundLevelChunkWithLightPacket.class);
        when(chunk.x()).thenReturn(-2);
        when(chunk.z()).thenReturn(2);
        var peerHandler = new FoliaRenderChannel();
        var peer = new EmbeddedChannel(peerHandler);
        try {
            changeWorld(WORLD);
            ClientboundRespawnPacket world = channel.readOutbound();
            peer.writeOutbound(world, chunk);
            assertSame(world, peer.readOutbound());
            assertSame(chunk, peer.readOutbound());
            peerHandler.bind(WORLD, pack, HASH, mock());
            channel.writeOutbound(chunk);
            assertSame(chunk, channel.readOutbound());
            handler.bind(WORLD, pack, HASH, observer);
            when(observer.hideGlass(-17, -17, 35)).thenReturn(true);
            when(observer.hideGlass(-32, -32, 47)).thenReturn(true);
            clearInvocations(observer);
            channel.writeOutbound(shared);
            ClientboundSectionBlocksUpdatePacket masked = channel.readOutbound();
            assertNotSame(shared, masked);
            assertNull(channel.readOutbound());
            verify(observer).hideGlass(-17, -17, 35);
            verify(observer).hideGlass(-27, -31, 36);
            verify(observer).hideGlass(-32, -32, 47);
            verifyNoMoreInteractions(observer);

            peer.writeOutbound(shared);
            assertSame(shared, peer.readOutbound());
            assertEquals(expected, updates(shared));
            expected.put(first, Blocks.BARRIER.defaultBlockState());
            expected.put(second, Blocks.BARRIER.defaultBlockState());
            var actual = updates(masked);
            assertEquals(expected, actual);
            assertEquals(List.copyOf(expected.keySet()), List.copyOf(actual.keySet()));
        } finally {
            peer.finishAndReleaseAll();
        }
    }

    /** 原版遍历会反复移动同一个坐标对象，比较时保存每次回调的独立快照。 */
    private static Map<BlockPos, BlockState> updates(ClientboundSectionBlocksUpdatePacket packet) {
        var result = new LinkedHashMap<BlockPos, BlockState>();
        packet.runUpdates((pos, state) -> result.put(pos.immutable(), state));
        return result;
    }

    @Test
    void packNeedsItsAnnouncedIdAndDigestAndMustBeConfirmedAfterEachPush() {
        var push = new ClientboundResourcePackPushPacket(pack, "https://example.org/pack.zip", HASH,
                false, Optional.empty());
        var loaded = new ServerboundResourcePackPacket(pack, Action.SUCCESSFULLY_LOADED);
        channel.writeInbound(loaded);
        assertSame(loaded, channel.readInbound());
        channel.writeOutbound(push);
        assertSame(push, channel.readOutbound());
        channel.writeInbound(loaded);
        handler.bind(WORLD, pack, HASH, observer);
        verify(observer).ready(true);
        clearInvocations(observer);

        channel.writeInbound(new ServerboundResourcePackPacket(UUID.randomUUID(), Action.SUCCESSFULLY_LOADED));
        channel.writeOutbound(new ClientboundResourcePackPopPacket(Optional.of(UUID.randomUUID())));
        verifyNoInteractions(observer);
        channel.writeOutbound(push);
        channel.writeInbound(new ServerboundResourcePackPacket(pack, Action.ACCEPTED));
        channel.writeInbound(new ServerboundResourcePackPacket(pack, Action.DOWNLOADED));
        channel.writeInbound(loaded);
        channel.writeOutbound(new ClientboundResourcePackPopPacket(Optional.empty()));
        channel.writeInbound(loaded);
        var states = inOrder(observer);
        states.verify(observer).ready(false);
        states.verify(observer).ready(true);
        states.verify(observer).ready(false);
        states.verifyNoMoreInteractions();

        clearInvocations(observer);
        channel.writeOutbound(push);
        channel.writeInbound(new ServerboundResourcePackPacket(pack, Action.DECLINED));
        channel.writeInbound(loaded);
        verify(observer, never()).ready(true);
        channel.writeOutbound(new ClientboundResourcePackPushPacket(pack, push.url(), "c5".repeat(20),
                false, Optional.empty()));
        channel.writeInbound(loaded);
        verify(observer, never()).ready(true);
    }

    /** 使用真实的重生包驱动维度切换，无需构造生物群系和维度注册表。 */
    private void changeWorld(String world) {
        var info = mock(CommonPlayerSpawnInfo.class);
        when(info.dimension()).thenReturn(ResourceKey.create(Registries.DIMENSION, Identifier.parse(world)));
        channel.writeOutbound(new ClientboundRespawnPacket(info, (byte) 0));
    }
}
