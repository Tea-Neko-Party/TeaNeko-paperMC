package org.zexnocs.folia.recipe;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamEncoder;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 一代服务端规则面向一种客户端协议的完整 Fabric 配方正文。生成后不再持有原生配方或注册表。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class FoliaRecipePayload {
    static final Identifier CHANNEL = Identifier.parse("fabric:recipe_sync");
    // 除正文还要为包型、通道名长度以及 ASCII 通道名保留空间。不依赖 Fabric 的额外分片协议。
    private static final int MAX_BYTES = 1_048_576 - 5 - VarInt.getByteSize(CHANNEL.toString().length())
            - CHANNEL.toString().length();

    private final Set<Identifier> serializers;
    private final byte[] data;
    private final int count;

    private FoliaRecipePayload(Set<Identifier> serializers, byte[] data, int count) {
        this.serializers = Set.copyOf(serializers);
        this.data = data;
        this.count = count;
    }

    /**
     * 仅在同代注册表、标签和配方稳定时构建一次。Fabric 按组写序列器标识，组内不再携带数字编号。
     *
     * @param access 本目标协议的编码注册表
     * @param recipes 本目标可完整表达的公开配方
     * @param overrides 目标协议有格式差异的值编码器，不写配方键或组头
     * @return 完整且非空的目录
     * @throws IllegalArgumentException 配方重复、缺少序列器或目录为空
     * @throws IndexOutOfBoundsException 正文超过原生单包限制
     */
    static FoliaRecipePayload encode(RegistryAccess access, Collection<RecipeHolder<?>> recipes,
                                     Map<Identifier, StreamEncoder<RegistryFriendlyByteBuf, Recipe<?>>> overrides) {
        if (recipes.isEmpty()) {
            throw new IllegalArgumentException("没有可同步的公开配方。");
        }
        var groups = new TreeMap<Identifier, List<RecipeHolder<?>>>();
        var ids = new HashSet<Identifier>();
        for (var recipe : recipes) {
            var id = recipe.id().identifier();
            if (!ids.add(id)) {
                throw new IllegalArgumentException("重复的公开配方：" + id);
            }
            var type = BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.value().getSerializer());
            if (type == null) {
                throw new IllegalArgumentException("配方使用了未注册的序列器：" + id);
            }
            groups.computeIfAbsent(type, ignored -> new ArrayList<>()).add(recipe);
        }
        var output = new RegistryFriendlyByteBuf(Unpooled.buffer(8192, MAX_BYTES), access);
        var value = new RegistryFriendlyByteBuf(Unpooled.buffer(512, MAX_BYTES), access);
        try {
            var serializer = ByteBufCodecs.registry(Registries.RECIPE_SERIALIZER);
            output.writeVarInt(groups.size());
            for (var group : groups.entrySet()) {
                group.getValue().sort(Comparator.comparing(holder -> holder.id().identifier()));
                output.writeIdentifier(group.getKey());
                output.writeVarInt(group.getValue().size());
                var override = overrides.get(group.getKey());
                for (var holder : group.getValue()) {
                    output.writeResourceKey(holder.id());
                    if (override != null) {
                        override.encode(output, holder.value());
                    } else {
                        value.clear();
                        Recipe.STREAM_CODEC.encode(value, holder.value());
                        if (serializer.decode(value) != holder.value().getSerializer()) {
                            throw new IllegalStateException("配方注册表与目标序列器不一致：" + holder.id());
                        }
                        output.writeBytes(value);
                    }
                }
            }
            return new FoliaRecipePayload(groups.keySet(), ByteBufUtil.getBytes(output), recipes.size());
        } finally {
            value.release();
            output.release();
        }
    }

    /**
     * 原生接收器按整份替换配方，能力不足时不能发送残缺目录。独立复制防止其他出站处理器修改缓存。
     *
     * @param supported 当前配置代明确订阅的序列器
     * @return 可紧邻本次原版更新写入的单包，能力不足时为空
     */
    @Nullable ClientboundCustomPayloadPacket packet(Set<Identifier> supported) {
        return supported.containsAll(serializers)
                ? new ClientboundCustomPayloadPacket(new DiscardedPayload(CHANNEL, data.clone())) : null;
    }

    @Override
    public String toString() {
        return count + " 条配方，" + serializers.size() + " 组，" + data.length + " 字节";
    }
}
