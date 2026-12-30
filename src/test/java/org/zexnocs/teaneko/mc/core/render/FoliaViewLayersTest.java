package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.view.IViewChange.Update;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.IViewPacket.Layer;
import org.zexnocs.teaneko.view.ViewPacketCodec;

import java.util.ArrayDeque;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从区域提交到玩家订阅，核对同株侧件替换、边框刷新、重订和换株的实际出站消息。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class FoliaViewLayersTest {
    private final FoliaBlockPosition position = new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0);
    private final UUID field = UUID.randomUUID();

    @Test
    void sideChangesUseTheSamePlantUntilItIsReplaced() {
        var layers = new FoliaViewLayers();
        var channel = mock(FoliaClientChannel.class);
        when(channel.layers()).thenReturn(layers);
        var player = mock(Player.class);
        var packets = new ArrayDeque<IViewPacket>();
        doAnswer(call -> {
            var packet = call.getArgument(1, IViewPacket.class);
            packets.add(ViewPacketCodec.decode(ViewPacketCodec.encode(packet), false));
            return null;
        }).when(channel).send(eq(player), any());
        var stream = new FoliaClientStream(channel, player, position.worldId(), 1);
        assertInstanceOf(IViewPacket.Begin.class, packets.remove());
        var chunk = FoliaViewChunk.of(position);
        var plant = UUID.randomUUID();
        var left = new NamespacedKey("test", "left");
        var right = new NamespacedKey("test", "right");
        layers.show(frame(1, plant, left, right), 0, 1, 2, 3, null);
        layers.commit(chunk);
        stream.sync(player, chunk, true, false);
        var initial = assertInstanceOf(Layer.class, packets.remove());
        assertEquals(new ViewCell(field, 1, 0, 1, plant, 0, 0, 2, 3), initial.changes().get(0));
        stream.signal(player, IViewPacket.Action.ACTIVATE);
        assertInstanceOf(IViewPacket.Signal.class, packets.remove());

        layers.show(frame(2, plant, left, new NamespacedKey("test", "other")), 0, 1, 2, 4, null);
        layers.commit(chunk);
        stream.sync(player, chunk, true, false);
        var patch = assertInstanceOf(Layer.class, packets.remove());
        assertEquals(initial.sequence(), patch.previous());
        assertEquals(new Update(2, 0, 1, 0, 0, 2, 4), patch.changes().get(0));

        layers.border(position, 5);
        layers.commit(chunk);
        stream.sync(player, chunk, true, true);
        assertInstanceOf(IViewPacket.Forget.class, packets.remove());
        var replay = assertInstanceOf(Layer.class, packets.remove());
        assertEquals(0, replay.previous());
        assertEquals(new ViewCell(field, 2, 5, 1, plant, 0, 0, 2, 4), replay.changes().get(0));

        layers.show(frame(3, plant, null, null), 5, 1, -1, -1, null);
        layers.commit(chunk);
        stream.sync(player, chunk, true, false);
        var cleared = assertInstanceOf(Layer.class, packets.remove());
        assertEquals(replay.sequence(), cleared.previous());
        assertEquals(new Update(3, 5, 1, 0, 0), cleared.changes().get(0));

        var replacement = UUID.randomUUID();
        layers.show(frame(4, replacement, null, right), 5, 1, -1, 3, null);
        layers.commit(chunk);
        stream.sync(player, chunk, true, false);
        var replaced = assertInstanceOf(Layer.class, packets.remove());
        assertEquals(new ViewCell(field, 4, 5, 1, replacement, 0, 0, -1, 3), replaced.changes().get(0));
    }

    private FoliaViewFrame frame(long revision, UUID plant,
                                 @Nullable NamespacedKey left, @Nullable NamespacedKey right) {
        var detail = new FoliaBlockView.Detail(plant, new NamespacedKey("test", "center"), null,
                FoliaViewRotation.NONE, left, right);
        var view = new FoliaBlockView(field, new NamespacedKey("test", "field"), FoliaViewRotation.NONE, detail);
        return new FoliaViewFrame(position, revision, view);
    }
}
