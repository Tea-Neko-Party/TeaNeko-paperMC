package org.zexnocs.teaneko.view;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.IRecipePacket.Clear;
import org.zexnocs.teaneko.view.IRecipePacket.Hello;
import org.zexnocs.teaneko.view.IRecipePacket.Page;
import org.zexnocs.teaneko.view.IRecipePacket.Renew;
import org.zexnocs.teaneko.view.RecipeCatalog.*;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Registered;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Vanilla;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.view.RecipeCatalogCodec.*;

/**
 * 两端共用的公开目录需要整批通过校验，旧批、混批、异常正文均不可部分安装。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
class RecipeCatalogCodecTest {
    private final UUID nonce = UUID.randomUUID();

    @Test
    void acceptsOnlyTheExpectedDirectionAndExactRequestSize() {
        String revision = "a3".repeat(32);
        for (var hello : List.of(new Hello(nonce, ""), new Hello(nonce, revision))) {
            byte[] bytes = encode(hello);
            assertEquals(hello, decodeClient(bytes));
            assertThrows(IllegalArgumentException.class, () -> decodeServer(bytes));
            assertThrows(IllegalArgumentException.class, () -> decodeClient(Arrays.copyOf(bytes, bytes.length + 1)));
            bytes[0]++;
            assertThrows(IllegalArgumentException.class, () -> decodeClient(bytes));
        }
        for (var reply : List.of(new Clear(nonce, 8), new Renew(nonce, 9, revision))) {
            byte[] bytes = encode(reply);
            assertEquals(reply, decodeServer(bytes));
            assertThrows(IllegalArgumentException.class, () -> decodeClient(bytes));
            assertThrows(IllegalArgumentException.class, () -> decodeServer(Arrays.copyOf(bytes, bytes.length - 1)));
        }
        assertThrows(IllegalArgumentException.class, () -> encode(new Hello(nonce, "不完整")));
        assertThrows(IllegalArgumentException.class, () -> encode(new Clear(nonce, 0)));
    }

    @Test
    void reassemblesUnorderedPagesAndRejectsLossReplayAndCorruption() {
        List<IItem> items = IntStream.range(0, 420)
                .<IItem>mapToObj(i -> new Registered("example:paper/" + i, 3, "minecraft:paper", "同纸物品" + i,
                        "example:models/base", "minecraft:book")).toList();
        var input = new Input(1, true, List.of(10, 12, RecipeCatalog.UNKNOWN));
        var rule = new Rule("example:mix", Station.SHAPED, "", List.of("x ", " x"), true,
                List.of(input, input), List.of(new Output(400, 3)), 0, 0);
        var catalog = new RecipeCatalog(items, List.of(rule));
        var prepared = prepare(catalog);
        assertEquals(2, prepared.pageCount());
        var first = prepared.page(nonce, 9, 0);
        byte[] frame = encode(first);
        assertTrue(frame.length <= IRecipePacket.MAX_BYTES);
        assertThrows(IllegalArgumentException.class, () -> decodeClient(frame));
        var received = assertInstanceOf(Page.class, decodeServer(frame));
        var last = prepared.page(nonce, 9, 1);
        assertEquals(catalog, assemble(List.of(last, received)));
        assertThrows(IllegalArgumentException.class, () -> assemble(List.of(last)));
        assertThrows(IllegalArgumentException.class, () -> assemble(List.of(first, received)));
        assertThrows(IllegalArgumentException.class, () -> assemble(List.of(first, prepared.page(nonce, 10, 1))));
        assertThrows(IllegalArgumentException.class, () ->
                assemble(List.of(first, prepared.page(UUID.randomUUID(), 9, 1))));
        assertThrows(IllegalArgumentException.class, () -> decodeServer(Arrays.copyOf(frame, frame.length - 1)));
        frame[frame.length - 1] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> assemble(List.of((Page) decodeServer(frame), last)));
        assertEquals(catalog, assemble(List.of(first, last)));
    }

    @Test
    void validatesDictionaryAndReferencesEvenWhenDigestMatches() throws Exception {
        var item = new Vanilla("minecraft:book");
        var input = new Input(1, true, List.of(0));
        var rule = new Rule("example:book", Station.SHAPELESS, "", List.of(), false,
                List.of(input), List.of(new Output(0, 1)), 0, 0);
        assertThrows(IllegalArgumentException.class, () -> prepare(new RecipeCatalog(List.of(item, item), List.of())));
        assertThrows(IllegalArgumentException.class, () -> prepare(new RecipeCatalog(List.of(item), List.of(rule, rule))));
        var encoded = prepare(new RecipeCatalog(List.of(item), List.of(rule)));
        var content = encoded.page(nonce, 1, 0).payload();
        // 末项产物由短整型引用和数量组成。即使发送者重算摘要，也不能越过字典边界。
        content[content.length - Integer.BYTES - 1] = 1;
        String revision = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        var packet = new Page(nonce, 1, revision, 0, 1, content);
        assertThrows(IllegalArgumentException.class, () -> assemble(List.of(packet)));
    }
}
