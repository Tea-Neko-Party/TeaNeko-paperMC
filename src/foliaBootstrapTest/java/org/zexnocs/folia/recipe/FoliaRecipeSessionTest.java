package org.zexnocs.folia.recipe;

import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Lifecycle;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import io.papermc.paper.configuration.GlobalConfiguration;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks;
import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ServerboundSelectKnownPacks;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.network.protocol.handshake.ClientIntent;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ReloadableServerRegistries;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.folia.storage.FoliaTestRegistries;
import org.zexnocs.folia.storage.FoliaTestWeaver;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntBiFunction;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 使用 #31 的注册来源、生效表、网络包和真实出入站顺序验证公开配方。每条连接单独协商。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class FoliaRecipeSessionTest {
    private static final String SUPPORTED = "fabric:recipe_sync/supported_serializers";
    private static final String SYNC = "fabric:recipe_sync";
    private static final UUID PLAYER = UUID.randomUUID();
    private final EmbeddedChannel channel = new EmbeddedChannel(new FoliaRecipeSession());
    private final MinecraftServer server = mock(MinecraftServer.class);
    private final FoliaRecipeRuntime bridge = new FoliaRecipeRuntime();
    private RegistryAccess.Frozen access;
    private RecipeManager live;
    private Runnable close;

    @BeforeAll
    static void bootstrap() {
        FoliaTestRegistries.REGISTRIES.lookupOrThrow(Registries.ITEM);
    }

    @BeforeEach
    void rules() {
        access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        when(server.registryAccess()).thenReturn(access);
        var registered = new MappedRegistry<>(Registries.RECIPE, Lifecycle.stable());
        var original = new RegistrationInfo(Optional.of(KnownPack.vanilla("core")), Lifecycle.stable());
        var external = new RegistrationInfo(Optional.empty(), Lifecycle.experimental());
        registered.register(key("minecraft:ordinary"), recipe(1), original);
        registered.register(key("minecraft:private_override"), recipe(2), external);
        registered.register(key("offlab:sea_shell"), recipe(3), external);
        registered.register(key("offlab:next"), recipe(8), external);
        registered.register(key("offlab_private:skip"), recipe(9), external);
        var conditional = recipe(10);
        conditional.placementInfo().ingredients().getFirst().stackPredicate = item -> false;
        registered.register(key("offlab:conditional"), conditional, external);
        registered.register(key("teaneko:reserved"), recipe(4), original);
        registered.register(key("minecraft:replaced"), recipe(5), original);
        var lookup = HolderLookup.Provider.create(Stream.of(registered.freeze()));
        live = new RecipeManager(lookup);
        live.recipes.removeRecipe(key("minecraft:replaced"));
        live.recipes.addRecipe(new RecipeHolder<>(key("minecraft:replaced"), recipe(6)));
        live.recipes.addRecipe(new RecipeHolder<>(key("teaneko:runtime"), recipe(7)));
        live.finalizeRecipeLoading(FeatureFlags.DEFAULT_FLAGS);
        when(server.getRecipeManager()).thenReturn(live);
        when(server.reloadableRegistries()).thenReturn(new ReloadableServerRegistries.Holder(lookup));
    }

    @AfterEach
    void release() {
        if (close != null) {
            close.run();
        }
        channel.finishAndReleaseAll();
    }

    /** 在真正的服务端目标上完成织入，避免仅有离线处理器而缺少刷新挂点。 */
    @Test
    void playerListCanPublishBeforeBroadcast() {
        assertDoesNotThrow(() -> FoliaTestWeaver.transform(Map.of(PlayerList.class.getName(), "FoliaPlayerListMixin")));
    }

    @Test
    void initialAndRepeatedUpdatesUseOnlyCurrentPublicValues() {
        install(null);
        connect(channel, 777);
        offer(channel);
        var before = update();
        vanilla(channel, before);
        ready(channel);
        var expected = Map.of("minecraft:ordinary", 1, "offlab:sea_shell", 3, "offlab:next", 8);
        assertEquals(expected, receive(channel, before));
        assertEquals(expected, receive(channel, before));

        live.recipes.removeRecipe(key("minecraft:ordinary"));
        live.finalizeRecipeLoading(FeatureFlags.DEFAULT_FLAGS);
        var after = update();
        vanilla(channel, after);
        FoliaRecipeRuntime.refresh(server);
        vanilla(channel, before);
        assertEquals(Map.of("offlab:sea_shell", 3, "offlab:next", 8), receive(channel, after));

        live.recipes.removeRecipe(key("offlab:sea_shell"));
        live.recipes.removeRecipe(key("offlab:next"));
        live.finalizeRecipeLoading(FeatureFlags.DEFAULT_FLAGS);
        FoliaRecipeRuntime.refresh(server);
        vanilla(channel, after);
        vanilla(channel, update());
    }

    @Test
    void vanillaMissingOrMalformedCapabilitiesNeverGetPartialRecipes() {
        install(null);
        connect(channel, 777);
        var original = update();
        for (var data : List.of(new byte[0], new byte[]{0}, new byte[]{-127, 64}, new byte[]{1, 5, 'a'},
                new byte[32768], serializers("minecraft:crafting_shaped"),
                serializers("minecraft:crafting_shapeless", "minecraft:crafting_shapeless"),
                Arrays.copyOf(serializers("minecraft:crafting_shapeless"), 32))) {
            offer(channel);
            if (data.length > 0) {
                inbound(channel, custom(SUPPORTED, data));
            }
            inbound(channel, ServerboundFinishConfigurationPacket.INSTANCE);
            vanilla(channel, original);
            vanilla(channel, ClientboundStartConfigurationPacket.INSTANCE);
        }
        offer(channel);
        inbound(channel, custom(SUPPORTED, serializers("minecraft:crafting_shapeless")));
        ready(channel);
        vanilla(channel, original);
    }

    @Test
    void revocationReconfigurationAndReconnectRequireFreshEvidence() {
        install(null);
        connect(channel, 777);
        offer(channel);
        ready(channel);
        var original = update();
        assertEquals(3, receive(channel, original).size());
        inbound(channel, custom("minecraft:unregister", ("other:channel\0" + SYNC).getBytes(StandardCharsets.UTF_8)));
        vanilla(channel, original);
        vanilla(channel, ClientboundStartConfigurationPacket.INSTANCE);
        offer(channel);
        ready(channel);
        assertEquals(3, receive(channel, original).size());
        var oldClose = close;
        oldClose.run();
        vanilla(channel, original);
        install(null);
        oldClose.run();
        vanilla(channel, original);
        var next = new EmbeddedChannel(new FoliaRecipeSession());
        try {
            connect(next, 777);
            vanilla(next, original);
            offer(next);
            ready(next);
            assertEquals(3, receive(next, original).size());
            inbound(next, custom(SUPPORTED, serializers("minecraft:crafting_shapeless")));
            vanilla(next, original);
        } finally {
            next.finishAndReleaseAll();
        }
    }

    @Test
    void missingLegacyRegistryAndUnverifiedViaNeverFallThroughTo777() {
        // 刻意只用静态注册表，缺少旧版转换必须验证的动态纹饰键。777 仍有可用正文。
        var actual = new java.util.concurrent.atomic.AtomicInteger(-1);
        install((id, socket) -> socket == channel && id.equals(PLAYER) ? actual.get() : -1);
        connect(channel, 777);
        offer(channel);
        ready(channel);
        var original = update();
        vanilla(channel, original);
        actual.set(776);
        vanilla(channel, original);
        actual.set(777);
        assertEquals(3, receive(channel, original).size());
        var stale = new EmbeddedChannel(new FoliaRecipeSession());
        try {
            connect(stale, 777);
            offer(stale);
            ready(stale);
            vanilla(stale, original);
        } finally {
            stale.finishAndReleaseAll();
        }
    }

    /** 相同的握手和能力在两条 Via 连接上必须按真实协议选择，不能按顺序或最近一次写入选包。 */
    @Test
    void simultaneousVersionsReceiveTheirOwnItemNumbers() {
        var patterns = new MappedRegistry<>(Registries.TRIM_PATTERN, Lifecycle.stable());
        FoliaTestRegistries.REGISTRIES.lookupOrThrow(Registries.TRIM_PATTERN).listElements()
                .sorted(Comparator.comparing(holder -> holder.key().identifier()))
                .forEach(holder -> Registry.register(patterns, holder.key(), holder.value()));
        var tables = new ArrayList<Registry<?>>();
        BuiltInRegistries.REGISTRY.forEach(tables::add);
        tables.add(patterns.freeze());
        access = new RegistryAccess.ImmutableRegistryAccess(tables).freeze();
        when(server.registryAccess()).thenReturn(access);
        var older = new EmbeddedChannel(new FoliaRecipeSession());
        try {
            install((id, socket) -> socket == channel ? 777 : 776);
            for (var socket : List.of(channel, older)) {
                connect(socket, 777);
                offer(socket);
                ready(socket);
            }
            var original = update();
            var expected = receive(channel, original);
            older.writeOutbound(original);
            var packet = assertInstanceOf(ClientboundCustomPayloadPacket.class, older.readOutbound());
            assertSame(original, older.readOutbound());
            var body = assertInstanceOf(DiscardedPayload.class, packet.payload());
            var data = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(body.data()), access);
            try {
                assertEquals(1, data.readVarInt());
                assertEquals("minecraft:crafting_shapeless", data.readIdentifier().toString());
                assertEquals(expected.size(), data.readVarInt());
                for (var entry : expected.entrySet()) {
                    assertEquals(entry.getKey(), data.readIdentifier().toString());
                    Recipe.CommonInfo.STREAM_CODEC.decode(data);
                    CraftingRecipe.CraftingBookInfo.STREAM_CODEC.decode(data);
                    // 来自 26.2 注册表的苹果和面包编号。不可用 26.3 注册表自行往返验证。
                    assertEquals(921, data.readVarInt());
                    assertEquals(entry.getValue().intValue(), data.readVarInt());
                    assertEquals(0, data.readVarInt());
                    assertEquals(0, data.readVarInt());
                    assertEquals(1, data.readVarInt());
                    assertEquals(2, data.readVarInt());
                    assertEquals(981, data.readVarInt());
                }
                assertFalse(data.isReadable());
            } finally {
                data.release();
            }
            assertEquals(expected, receive(channel, original));
        } finally {
            older.finishAndReleaseAll();
        }
    }

    @Test
    void unboundOrIncompatibleDirectConnectionsKeepVanillaTraffic() {
        connect(channel, 776);
        vanilla(channel, new ClientboundSelectKnownPacks(List.of()));
        vanilla(channel, update());
        install(null);
        vanilla(channel, ClientboundStartConfigurationPacket.INSTANCE);
        offer(channel);
        ready(channel);
        vanilla(channel, update());
    }

    private void install(@Nullable ToIntBiFunction<UUID, Channel> via) {
        var config = new GlobalConfiguration();
        config.proxies = config.new Proxies();
        config.proxies.velocity = config.proxies.new Velocity();
        try (var minecraft = mockStatic(MinecraftServer.class, CALLS_REAL_METHODS);
             var paper = mockStatic(GlobalConfiguration.class)) {
            minecraft.when(MinecraftServer::getServer).thenReturn(server);
            paper.when(GlobalConfiguration::get).thenReturn(config);
            close = bridge.bind(Set.of("teaneko:reserved"), Set.of("offlab"), via);
        }
    }

    private static ShapelessRecipe recipe(int count) {
        return new ShapelessRecipe(new Recipe.CommonInfo(true),
                new CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, ""),
                new ItemStackTemplate(Items.APPLE, count), List.of(Ingredient.of(Items.BREAD)));
    }

    private static ResourceKey<Recipe<?>> key(String name) {
        return ResourceKey.create(Registries.RECIPE, Identifier.parse(name));
    }

    private ClientboundUpdateRecipesPacket update() {
        return new ClientboundUpdateRecipesPacket(live.getSynchronizedItemProperties(),
                live.getSynchronizedStonecutterRecipes());
    }

    private static void connect(EmbeddedChannel socket, int version) {
        var wire = new FriendlyByteBuf(Unpooled.buffer());
        try {
            wire.writeVarInt(version);
            wire.writeUtf("localhost");
            wire.writeShort(25565);
            wire.writeVarInt(ClientIntent.LOGIN.id());
            inbound(socket, ClientIntentionPacket.STREAM_CODEC.decode(wire));
        } finally {
            wire.release();
        }
        vanilla(socket, new ClientboundLoginFinishedPacket(new GameProfile(PLAYER, "RecipeTest"), UUID.randomUUID()));
    }

    private static void offer(EmbeddedChannel socket) {
        var select = new ClientboundSelectKnownPacks(List.of());
        socket.writeOutbound(select);
        var advert = ((ClientboundCustomPayloadPacket) socket.readOutbound()).payload();
        assertEquals(Identifier.parse("minecraft:register"), advert.type().id());
        assertArrayEquals(SUPPORTED.getBytes(StandardCharsets.UTF_8), ((DiscardedPayload) advert).data());
        assertSame(select, socket.readOutbound());
        inbound(socket, new ServerboundSelectKnownPacks(List.of()));
    }

    private static void ready(EmbeddedChannel socket) {
        inbound(socket, custom(SUPPORTED, serializers("minecraft:crafting_shapeless")));
        inbound(socket, ServerboundFinishConfigurationPacket.INSTANCE);
    }

    private static ServerboundCustomPayloadPacket custom(String id, byte[] data) {
        return new ServerboundCustomPayloadPacket(new DiscardedPayload(Identifier.parse(id), data));
    }

    private static byte[] serializers(String... keys) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeVarInt(keys.length);
            for (String key : keys) {
                buffer.writeIdentifier(Identifier.parse(key));
            }
            return ByteBufUtil.getBytes(buffer);
        } finally {
            buffer.release();
        }
    }

    private Map<String, Integer> receive(EmbeddedChannel socket, ClientboundUpdateRecipesPacket update) {
        socket.writeOutbound(update);
        var packet = (ClientboundCustomPayloadPacket) socket.readOutbound();
        assertSame(update, socket.readOutbound());
        assertNull(socket.readOutbound());
        var payload = (DiscardedPayload) packet.payload();
        assertEquals(Identifier.parse(SYNC), payload.id());
        var data = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(payload.data()), access);
        try {
            assertEquals(1, data.readVarInt());
            assertEquals("minecraft:crafting_shapeless", data.readIdentifier().toString());
            int count = data.readVarInt();
            var results = new LinkedHashMap<String, Integer>();
            for (int i = 0; i < count; i++) {
                var id = data.readResourceKey(Registries.RECIPE);
                var recipe = ShapelessRecipe.STREAM_CODEC.decode(data);
                var result = recipe.assemble(CraftingInput.EMPTY);
                assertTrue(result.is(Items.APPLE));
                assertNull(results.put(id.identifier().toString(), result.getCount()));
            }
            assertFalse(data.isReadable());
            return results;
        } finally {
            data.release();
        }
    }

    private static void vanilla(EmbeddedChannel socket, Object packet) {
        socket.writeOutbound(packet);
        assertSame(packet, socket.readOutbound());
        assertNull(socket.readOutbound());
    }

    private static void inbound(EmbeddedChannel socket, Object packet) {
        socket.writeInbound(packet);
        assertSame(packet, socket.readInbound());
    }
}
