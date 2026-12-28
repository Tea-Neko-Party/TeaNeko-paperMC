package org.zexnocs.teaneko.client.preview;

import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.Item;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.Ready;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.Revoke;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.Rules;
import org.zexnocs.teaneko.view.LocalPreviewCodec;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.client.PreviewItems.tagged;

/**
 * 用真实注册表和网络缓冲验证本地预览切换及插件物品隔离。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
class LocalPreviewSessionTest {
    private final LocalPreviewSession session = new LocalPreviewSession(true);
    private final Item tool = new Item("teaneko:dusk_bell_wand", 1, "minecraft:echo_shard");
    private final Item block = new Item("test:panel", 2, "minecraft:glass");
    private final Rules rules = new Rules(session.hello.nonce(), UUID.randomUUID(), tool, 24, List.of(block));

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void switchRequiresTheCurrentServerEchoAndRevocationSurvivesLatePackets() {
        var other = new LocalPreviewSession(true);
        assertNull(other.receive(rules));
        var off = new LocalPreviewSession(false);
        assertNull(off.receive(new Rules(off.hello.nonce(), rules.grant(), tool, 24, List.of())));
        var ready = new Ready(rules.grant());
        assertEquals(ready, session.receive(roundTrip(rules)));
        session.receive(new Ready(UUID.randomUUID()));
        assertNull(session.active());
        session.receive(roundTrip(ready));
        assertNotNull(session.active());
        session.receive(roundTrip(new Revoke(rules.grant())));
        assertNull(session.receive(rules));
        session.receive(ready);
        assertNull(session.active());
        assertEquals(off.hello, roundTrip(off.hello));
    }

    @Test
    void timeoutDropsThePendingGrantAndNewRulesCanReplaceIt() {
        var late = session.receive(rules);
        Revoke revoke = null;
        for (int i = 0; i < 200 && revoke == null; i++) {
            revoke = session.tick();
        }
        assertEquals(new Revoke(rules.grant()), revoke);
        session.receive(late);
        assertNull(session.active());
        var updated = new Rules(session.hello.nonce(), UUID.randomUUID(), tool, 8, List.of());
        session.receive(session.receive(updated));
        session.receive(revoke);
        assertNotNull(session.active());
    }

    @Test
    void invalidRulesAndTrailingOrOversizeFramesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new Rules(rules.nonce(), rules.grant(), tool, 24, List.of(block, block)));
        var data = LocalPreviewCodec.encode(rules);
        assertThrows(IllegalArgumentException.class, () -> LocalPreviewCodec.decode(Arrays.copyOf(data, data.length + 1)));
        assertThrows(IllegalArgumentException.class, () -> LocalPreviewCodec.decode(Arrays.copyOf(data, data.length - 1)));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer().writeZero(ILocalPreviewPacket.MAX_BYTES + 1),
                RegistryAccess.EMPTY);
        try {
            var payload = LocalPreviewPayload.CODEC.decode(buffer);
            assertFalse(buffer.isReadable());
            assertThrows(IllegalArgumentException.class, () -> LocalPreviewCodec.decode(payload.data()));
        } finally {
            buffer.release();
        }
    }

    @Test
    void vanillaGlassAndApprovedBlocksDoNotAuthorizeMachinesOrDamagedItems() {
        var local = new LocalPlacement(rules);
        var main = tagged(Items.ECHO_SHARD, tool.key(), 1);
        var glass = new ItemStack(Items.GLASS);
        assertSame(Items.GLASS, local.material(main, glass));
        assertSame(Items.GLASS, local.material(main, tagged(Items.GLASS, block.key(), 2)));
        assertNull(local.material(main, tagged(Items.GLASS, "test:machine", 2)));
        assertNull(local.material(main, tagged(Items.GLASS, block.key(), 1)));
        assertNull(local.material(main, tagged(Items.GLASS, "", 2)));
        assertNull(local.material(main, tagged(Items.STONE, block.key(), 2)));
        assertNull(local.material(tagged(Items.STICK, tool.key(), 1), glass));
        assertNull(local.material(new ItemStack(Items.ECHO_SHARD), glass));
        assertNull(local.material(main, new ItemStack(Items.LILY_PAD)));
    }

    private static ILocalPreviewPacket roundTrip(ILocalPreviewPacket packet) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            LocalPreviewPayload.CODEC.encode(buffer, new LocalPreviewPayload(LocalPreviewCodec.encode(packet)));
            return LocalPreviewCodec.decode(LocalPreviewPayload.CODEC.decode(buffer).data());
        } finally {
            buffer.release();
        }
    }
}
