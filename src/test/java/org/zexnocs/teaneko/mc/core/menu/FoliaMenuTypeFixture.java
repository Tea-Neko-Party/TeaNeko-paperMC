package org.zexnocs.teaneko.mc.core.menu;

import io.papermc.paper.registry.RegistryAccess;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.HumanEntity;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.inventory.view.builder.InventoryViewBuilder;
import org.bukkit.inventory.view.builder.LocationInventoryViewBuilder;
import org.jspecify.annotations.Nullable;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 在无服务端的测试中引导 MenuType 和 InventoryType 的原生静态注册表。
 * 只提供菜单适配测试使用的类型，不改变生产构造器或暴露额外注入点。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaMenuTypeFixture {
    private static AnvilType anvil;

    private FoliaMenuTypeFixture() {
    }

    /**
     * 必须在首次访问原生 MenuType 或 InventoryType 常量前调用。
     *
     * @return 可为每个测试设置构建行为的铁砧菜单类型
     */
    public static synchronized AnvilType initialize() {
        if (anvil != null) {
            return anvil;
        }
        try (var accessMock = mockStatic(RegistryAccess.class)) {
            RegistryAccess access = mock(RegistryAccess.class, invocation -> mock(ITestRegistry.class));
            accessMock.when(RegistryAccess::registryAccess).thenReturn(access);
            var created = new AnvilType();
            var registry = Registry.MENU;
            doReturn(created).when(registry).getOrThrow(any(Key.class));
            assertSame(created, MenuType.ANVIL);
            anvil = created;
            return created;
        }
    }

    /**
     * 由测试提供实际构建器，避免 mock 原生菜单接口时提前初始化整个注册表。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public static final class AnvilType implements MenuType.Typed<AnvilView, LocationInventoryViewBuilder<AnvilView>> {
        private LocationInventoryViewBuilder<AnvilView> builder;

        /** @param builder 当前测试使用的原生构建器 */
        public void builder(LocationInventoryViewBuilder<AnvilView> builder) {
            this.builder = builder;
        }

        @Override
        public LocationInventoryViewBuilder<AnvilView> builder() {
            return builder;
        }

        @Override
        @Deprecated(since = "1.21")
        public AnvilView create(HumanEntity player, @Nullable String title) {
            return create(player, title == null ? null : Component.text(title));
        }

        @Override
        public AnvilView create(HumanEntity player, @Nullable Component title) {
            return builder.title(title).build(player);
        }

        @Override
        public Typed<InventoryView, InventoryViewBuilder<InventoryView>> typed() {
            throw new UnsupportedOperationException("测试夹具只提供铁砧构建器。");
        }

        @Override
        public <V extends InventoryView, B extends InventoryViewBuilder<V>> Typed<V, B> typed(Class<V> viewClass) {
            throw new UnsupportedOperationException("测试夹具不提供动态类型转换。");
        }

        @Override
        public Class<? extends InventoryView> getInventoryViewClass() {
            return AnvilView.class;
        }

        @Override
        public NamespacedKey getKey() {
            return NamespacedKey.minecraft("anvil");
        }
    }

    /**
     * 为原生静态注册表初始化提供空的类型目录。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private interface ITestRegistry extends Registry<Keyed> {
    }
}
