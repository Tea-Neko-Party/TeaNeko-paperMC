package org.zexnocs.folia.recipe;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import io.netty.buffer.Unpooled;
import io.papermc.paper.util.sanitizer.ItemComponentSanitizer;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.zexnocs.folia.storage.FoliaTestRegistries;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 从当前版本的真实配方声明构造公开快照，用 26.2 原生编码结果核对二进制语义。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
class FoliaRecipe262Test {
    private static RegistryAccess.Frozen access;

    @BeforeAll
    static void prepare() {
        var trims = registry(Registries.TRIM_PATTERN);
        var tables = new ArrayList<Registry<?>>();
        BuiltInRegistries.REGISTRY.forEach(tables::add);
        tables.add(trims);
        tables.add(registry(Registries.ENCHANTMENT));
        access = new RegistryAccess.ImmutableRegistryAccess(tables).freeze();
        // #31 仅在初始化物品净化器时从常驻服务读取附魔。实际编码仍使用原生组件和净化器。
        var server = Mockito.mock(MinecraftServer.class);
        Mockito.when(server.registryAccess()).thenReturn(access);
        try (var singleton = Mockito.mockStatic(MinecraftServer.class, Mockito.CALLS_REAL_METHODS)) {
            singleton.when(MinecraftServer::getServer).thenReturn(server);
            new ItemComponentSanitizer();
        }
    }

    private static <T> Registry<T> registry(ResourceKey<? extends Registry<T>> key) {
        var source = FoliaTestRegistries.REGISTRIES.lookupOrThrow(key);
        var target = new MappedRegistry<>(key, Lifecycle.stable());
        source.listElements().sorted(Comparator.comparing(holder -> holder.key().identifier()))
                .forEach(holder -> Registry.register(target, holder.key(), holder.value()));
        return target;
    }

    @Test
    void keepsOnlyRealAlternativesAndNeverSubstitutesAnOutputOrAnEmptySlot() {
        var paper = recipe("fixture:paper", """
                {"type":"minecraft:crafting_shapeless",
                 "ingredients":[["minecraft:oak_planks","minecraft:poplar_planks","minecraft:birch_planks"],
                                "minecraft:stick"],
                 "result":{"id":"minecraft:paper","count":2}}
                """);
        var missingInput = recipe("fixture:no_input", """
                {"type":"minecraft:crafting_shapeless","ingredients":["minecraft:poplar_planks"],
                 "result":{"id":"minecraft:paper"}}
                """);
        var missingOutput = recipe("fixture:no_output", """
                {"type":"minecraft:crafting_shapeless","ingredients":["minecraft:stick"],
                 "result":{"id":"minecraft:poplar_planks"}}
                """);
        var payload = FoliaRecipe262.encode(access, List.of(paper, missingInput, missingOutput));
        // 两种真实木板只占一格，第三个候选不能替成另一份白桦。纸和木棍也都需要改号。
        assertValue(payload, "minecraft:crafting_shapeless", "fixture:paper", "010300a10802000002033f4102ce07");
        assertThrows(IllegalArgumentException.class,
                () -> FoliaRecipe262.encode(access, List.of(missingInput, missingOutput)));
        assertThrows(IllegalArgumentException.class,
                () -> FoliaRecipe262.encode(access, List.of(paper, missingInput.asRuntimeAddedRecipe())));
    }

    @Test
    void writesAFixedTransmuteTemplateWithoutTheNewOptionalFlag() {
        var bundle = recipe("fixture:bundle", """
                {"type":"minecraft:crafting_transmute","input":"minecraft:bundle","material":"minecraft:black_dye",
                 "result":{"id":"minecraft:black_bundle"}}
                """);
        assertValue(FoliaRecipe262.encode(access, List.of(bundle)), "minecraft:crafting_transmute",
                "fixture:bundle", "01030002a90802d608030000000100000001b90801000000");
    }

    @Test
    void remapsStewComponentWithoutChangingItsEffectOrDuration() {
        var stew = recipe("fixture:stew", """
                {"type":"minecraft:crafting_shapeless","ingredients":["minecraft:bowl","minecraft:red_mushroom"],
                 "result":{"id":"minecraft:suspicious_stew","components":{
                   "minecraft:suspicious_stew_effects":[{"id":"minecraft:fire_resistance","duration":60}]}}}
                """);
        assertValue(FoliaRecipe262.encode(access, List.of(stew)), "minecraft:crafting_shapeless",
                "fixture:stew", "010300db0a01010035010b3c02029807029402");
    }

    private static RecipeHolder<?> recipe(String id, String json) {
        var ops = access.createSerializationContext(JsonOps.INSTANCE);
        var value = Recipe.DIRECT_CODEC.parse(ops, JsonParser.parseString(json)).getOrThrow();
        return new RecipeHolder<>(ResourceKey.create(Registries.RECIPE, Identifier.parse(id)), value);
    }

    /** 值来自 26.2 原版序列器独立编码，避免用同一张待验映射进行自我验证。 */
    private static void assertValue(FoliaRecipePayload payload, String type, String id, String expected) {
        var packet = payload.packet(Set.of(Identifier.parse(type)));
        assertNotNull(packet);
        var message = assertInstanceOf(DiscardedPayload.class, packet.payload());
        var input = new FriendlyByteBuf(Unpooled.wrappedBuffer(message.data()));
        try {
            assertEquals(1, input.readVarInt());
            assertEquals(type, input.readIdentifier().toString());
            assertEquals(1, input.readVarInt());
            assertEquals(id, input.readIdentifier().toString());
            var value = new byte[input.readableBytes()];
            input.readBytes(value);
            assertArrayEquals(HexFormat.of().parseHex(expected), value);
        } finally {
            input.release();
        }
    }
}
