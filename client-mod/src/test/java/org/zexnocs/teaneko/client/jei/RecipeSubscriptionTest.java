package org.zexnocs.teaneko.client.jei;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.IRecipePacket.Clear;
import org.zexnocs.teaneko.view.IRecipePacket.Renew;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Registered;
import org.zexnocs.teaneko.view.RecipeCatalogCodec;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.view.RecipeCatalogCodec.encode;

/**
 * 使用共用编码器重现整批目录、撤权、缺页、旧连接和失去续期时的真实入站顺序。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
class RecipeSubscriptionTest {
    private static final long SECOND = 1_000_000_000L;
    private final RecipeSubscription link = new RecipeSubscription();
    private final RecipeCatalog catalog = new RecipeCatalog(IntStream.range(0, 90)
            .<IItem>mapToObj(i -> new Registered("teaneko:seed_" + i, 1, "minecraft:paper",
                    "种子".repeat(60) + i, "", "")).toList(), List.of());
    private final RecipeCatalogCodec.Prepared prepared = RecipeCatalogCodec.prepare(catalog);

    @Test
    void outOfOrderPagesInstallOnceAndRevocationCannotBeUndoneByLateReplies() {
        var initial = link.poll(0);
        assertEquals("", initial.knownRevision());
        var nonce = initial.nonce();
        assertEquals(2, prepared.pageCount());
        var last = encode(prepared.page(nonce, 1, 1));
        link.receive(last, SECOND);
        link.receive(last, SECOND);
        assertNull(link.catalog());
        link.receive(encode(prepared.page(nonce, 1, 0)), SECOND);
        var first = link.catalog();
        assertEquals(catalog, first);
        assertNull(link.poll(4 * SECOND));
        assertEquals(prepared.revision(), link.poll(5 * SECOND).knownRevision());
        link.receive(encode(new Renew(nonce, 2, prepared.revision())), 6 * SECOND);
        link.receive(encode(new Clear(nonce, 1)), 7 * SECOND);
        assertSame(first, link.catalog());
        link.receive(encode(prepared.page(nonce, 3, 0)), 8 * SECOND);
        link.receive(encode(new Clear(nonce, 4)), 9 * SECOND);
        link.receive(encode(prepared.page(nonce, 3, 1)), 9 * SECOND);
        link.receive(encode(new Renew(nonce, 5, prepared.revision())), 10 * SECOND);
        assertNull(link.catalog());
        assertEquals("", link.poll(10 * SECOND).knownRevision());
        link.receive(encode(prepared.page(nonce, 6, 0)), 11 * SECOND);
        link.receive(encode(prepared.page(nonce, 6, 1)), 11 * SECOND);
        assertEquals(catalog, link.catalog());
        assertNotSame(first, link.catalog());
    }

    @Test
    void partialOrDamagedBatchesDoNotPublishOrExtendTheLease() {
        var nonce = link.poll(0).nonce();
        var old = new RecipeCatalog(List.of(catalog.items().getFirst()), List.of());
        var original = RecipeCatalogCodec.prepare(old);
        link.receive(encode(original.page(nonce, 1, 0)), SECOND);
        assertEquals(original.revision(), link.poll(5 * SECOND).knownRevision());
        link.receive(encode(prepared.page(nonce, 2, 0)), 5 * SECOND);
        link.receive(encode(prepared.page(nonce, 2, 1)), 10 * SECOND);
        assertEquals(old, link.catalog());
        assertEquals("", link.poll(10 * SECOND).knownRevision());
        link.receive(encode(prepared.page(nonce, 3, 0)), 11 * SECOND);
        byte[] damaged = encode(prepared.page(nonce, 3, 1));
        damaged[damaged.length - 1] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> link.receive(damaged, 12 * SECOND));
        assertEquals(old, link.catalog());
        link.poll(15 * SECOND);
        link.receive(encode(new Renew(nonce, 4, original.revision())), 16 * SECOND);
        assertNull(link.catalog());
        var reopened = link.poll(16 * SECOND);
        assertNotEquals(nonce, reopened.nonce());
        assertEquals("", reopened.knownRevision());
        link.receive(encode(original.page(nonce, 5, 0)), 17 * SECOND);
        assertNull(link.catalog());
        link.receive(encode(original.page(reopened.nonce(), 1, 0)), 17 * SECOND);
        assertEquals(old, link.catalog());
    }
}
