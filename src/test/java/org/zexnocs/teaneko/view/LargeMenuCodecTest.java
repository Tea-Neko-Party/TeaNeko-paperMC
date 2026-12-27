package org.zexnocs.teaneko.view;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.ILargeMenuPacket.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 检验双向菜单协议的长度、方向与字段边界，避免两端接受截断、越界或混用的消息。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class LargeMenuCodecTest {
    private final UUID connection = UUID.randomUUID();
    private final UUID session = UUID.randomUUID();
    private final Binding binding = new Binding(connection, session, 9, 1);
    private final Icon icon = new Icon("minecraft:paper", "teaneko:ear", 64, "火绒穗", List.of("材料"), true);

    @Test
    void everyMessageRoundTripsOnlyInItsDirectionAndWithExactLength() {
        List<ILargeMenuPacket> client = List.of(new Hello(connection), new Ready(connection),
                new Attach(connection, session, 9, 1), new Seen(binding), new Browse(binding, 12),
                new Search(binding, "小麦🌾"), new Click(binding, -1, false), new Click(binding, 83, true),
                new Release(binding));
        List<ILargeMenuPacket> server = List.of(new Challenge(session, connection),
                new Offer(connection, session, 9, 49), new End(connection, session, 9),
                new Frame(binding, "列表", false, "", false, 0, 0, 0, List.of()),
                new Frame(binding, "材料", true, "穗", true, 71, 12, 58, List.of(icon)));
        for (var packet : client) {
            byte[] bytes = LargeMenuCodec.encode(packet);
            assertEquals(packet, LargeMenuCodec.decodeClient(bytes));
            assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeServer(bytes));
            assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeClient(
                    Arrays.copyOf(bytes, bytes.length + 1)));
            bytes[0]++;
            assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeClient(bytes));
        }
        for (var packet : server) {
            byte[] bytes = LargeMenuCodec.encode(packet);
            assertEquals(packet, LargeMenuCodec.decodeServer(bytes));
            assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeClient(bytes));
            for (int length = 0; length < bytes.length; length++) {
                var shortPacket = Arrays.copyOf(bytes, length);
                assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeServer(shortPacket));
            }
        }
    }

    @Test
    void rejectsInvalidUtf8HiddenSearchAndOutOfBoundsCellsBeforeDispatch() {
        var search = LargeMenuCodec.encode(new Search(binding, "🌱".repeat(48)));
        assertEquals(new Search(binding, "🌱".repeat(48)), LargeMenuCodec.decodeClient(search));
        search[search.length - 1] = (byte) 0xff;
        assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeClient(search));
        var request = LargeMenuCodec.encode(new Click(binding, 0, false));
        request[request.length - 1] = 2;
        assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeClient(request));
        request[request.length - 1] = 0;
        request[request.length - 2] = 84;
        assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeClient(request));
        var frame = new Frame(binding, "材料", true, "麦", false, 1, 0, 0, List.of(icon));
        var payload = LargeMenuCodec.encode(frame);
        assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeClient(
                Arrays.copyOf(request, ILargeMenuPacket.MAX_REQUEST + 1)));
        assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.decodeServer(
                Arrays.copyOf(payload, ILargeMenuPacket.MAX_BYTES + 1)));
        for (var invalid : List.of(new Attach(connection, session, 0, 3), new Attach(connection, session, 1, 0),
                new Search(binding, "麦".repeat(49)), new Search(binding, "换\n行"), new Browse(binding, -12),
                new Browse(binding, 13), new Click(binding, -1, true), new Click(binding, -2, false),
                new Frame(binding, "材料", false, "麦", true, 1, 0, 0, List.of(icon)),
                new Frame(binding, "材料", true, "", true, 71, 12, 59, List.of(icon)),
                new Frame(binding, "材料", false, "", true, Integer.MAX_VALUE, 0, 1,
                        Collections.nCopies(84, icon)))) {
            assertThrows(IllegalArgumentException.class, () -> LargeMenuCodec.encode(invalid));
        }
    }
}
