package org.zexnocs.folia.recipe;

import com.mojang.serialization.Lifecycle;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * 仅供 26.2 网络编码的编号视图。物品和组件只按原生对象查号，不注册或绑定服务端的持有者。
 * 映射取自 ViaBackwards 与 ViaVersion 5.13.2。再生时按 26.2 的物品编号逆查 26.3，
 * 用两版原生注册表复核完整键和正向编号，将连续的源编号合成闭区间。组件编号单独按同名键核对。
 * 摘要以注册表数字编号为序，每个完整键使用 UTF-8 编码并附一个 LF。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class FoliaRecipe262Registry<T> extends MappedRegistry<T> {
    // 26.2 物品按编号排列后，对应 26.3 的源编号闭区间。仅记录同键项，绝不采用 Via 的替代物。
    private static final int[][] ITEMS = {
            {0, 71}, {73, 85}, {87, 171}, {173, 186}, {188, 198}, {200, 211},
            {213, 223}, {227, 240}, {242, 265}, {298, 318}, {320, 349}, {351, 384},
            {386, 425}, {427, 523}, {525, 704}, {737, 866}, {868, 883}, {885, 897},
            {899, 919}, {921, 940}, {942, 992}, {995, 1110}, {1112, 1123}, {1125, 1169},
            {1186, 1234}, {1236, 1238}, {1255, 1657}
    };
    private static final String SOURCE_ITEMS = "33823d7baf5ecbad2eee7000950b759d4a86705f051319581e7ef6c2c8182d61";
    private static final String TARGET_ITEMS = "9c0321df0f701200abe04c9013a13efb062ccbe32d2fab931e948f1debfb2667";
    private static final String SERIALIZERS = "8c1efba3e25a1a88d9d07d6a7e93a8def8e685bfffd4ef7f3b1b12ba9c8906c0";
    private static final String EFFECTS = "86ae0b41f2cf5158401c806bd3b2db393ea897210511b171c25c08285cee2746";
    private static final String TRIMS = "fa2c0bb5a386d05cb2136a7561c46aa796a899a5c947d1b90c08aaccb6ee4cd6";
    private static final int STEW_EFFECTS = 53;

    private final Map<T, Integer> numbers = new IdentityHashMap<>();

    private FoliaRecipe262Registry(ResourceKey<? extends Registry<T>> key) {
        super(key, Lifecycle.stable());
    }

    /** 未验证的物品或组件不能借用原表编号。 */
    @Override
    public int getId(@Nullable T value) {
        return numbers.getOrDefault(value, -1);
    }

    /**
     * 只接收与当前协议一致的键序。序列器在外层按名字发送，纹饰和状态效果在两版保持相同编号。
     *
     * @param source 本次发布使用的完整服务端注册表
     * @return 仅在本次发布期间借用的编码视图
     * @throws IllegalStateException 注册表与已核对的版本不一致
     */
    static RegistryAccess target(RegistryAccess.Frozen source) {
        var original = source.lookupOrThrow(Registries.ITEM);
        verify(original, SOURCE_ITEMS);
        verify(source.lookupOrThrow(Registries.RECIPE_SERIALIZER), SERIALIZERS);
        verify(source.lookupOrThrow(Registries.MOB_EFFECT), EFFECTS);
        verify(source.lookupOrThrow(Registries.TRIM_PATTERN), TRIMS);

        var items = new FoliaRecipe262Registry<>(Registries.ITEM);
        var names = new StringBuilder();
        for (var range : ITEMS) {
            for (int i = range[0]; i <= range[1]; i++) {
                var item = original.byIdOrThrow(i);
                items.numbers.put(item, items.numbers.size());
                names.append(original.getKey(item)).append('\n');
            }
        }
        if (!digest(names).equals(TARGET_ITEMS)) {
            throw new IllegalStateException("26.2 目标物品编号与已验证的键序不符。");
        }
        var components = new FoliaRecipe262Registry<>(Registries.DATA_COMPONENT_TYPE);
        components.numbers.put(DataComponents.SUSPICIOUS_STEW_EFFECTS, STEW_EFFECTS);
        var tables = new ArrayList<Registry<?>>();
        for (var entry : source.registries().toList()) {
            if (entry.key().equals(Registries.ITEM)) {
                tables.add(items);
            } else if (entry.key().equals(Registries.DATA_COMPONENT_TYPE)) {
                tables.add(components);
            } else {
                tables.add(entry.value());
            }
        }
        return new RegistryAccess.ImmutableRegistryAccess(tables);
    }

    /** 按数字编号取完整键，每行一个 UTF-8 标识并包含末行换行。 */
    private static <E> void verify(Registry<E> registry, String expected) {
        var names = new StringBuilder();
        for (int i = 0; i < registry.size(); i++) {
            names.append(registry.getKey(registry.byIdOrThrow(i))).append('\n');
        }
        if (!digest(names).equals(expected)) {
            throw new IllegalStateException("无法按 26.2 协议转换已变化的注册表：" + registry.key().identifier());
        }
    }

    private static String digest(StringBuilder names) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest(names.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("当前 Java 缺少 SHA-256。", exception);
        }
    }
}
