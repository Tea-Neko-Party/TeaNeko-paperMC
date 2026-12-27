package org.zexnocs.teaneko.mc.core.item;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;

/**
 * 从初始化、创建和身份解析入口验证物品声明隔离、持久标记和关闭契约。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class FoliaItemServiceTest {
    private static final NamespacedKey ITEM = new NamespacedKey("test", "component");
    private static final NamespacedKey TYPE = new NamespacedKey("teanekomc", "item/type");
    private static final NamespacedKey VERSION = new NamespacedKey("teanekomc", "item/version");
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private final Material material = mock(Material.class);

    /** 原版物品检查使用 Folia 的材料注册表。水只有方块形态，不能作为回退模型。 */
    @BeforeAll
    static void vanillaItems() {
        FoliaMenuTypeFixture.initialize();
        var type = mock(ItemType.class);
        doReturn(type).when(Registry.ITEM).get(Material.HEART_OF_THE_SEA.getKey());
        doReturn(type).when(Registry.ITEM).get(Material.PRISMARINE_CRYSTALS.getKey());
    }

    @Test
    void createsIndependentStampedItemsWithoutMutatingTheFactoryValue() {
        when(material.isItem()).thenReturn(true);
        ItemStack template = stacks.stack(material, 1, new HashMap<>());
        var service = new FoliaItemService(catalog(definition(ITEM, 2, template)));
        service.initialize(plugin());
        try {
            ItemStack first = service.create(ITEM, 7);
            ItemStack second = service.create(ITEM, 1);
            assertNotSame(first, second);
            assertNotSame(template, first);
            assertEquals(7, first.getAmount());
            first.setAmount(3);
            assertEquals(1, second.getAmount());
            assertEquals(1, template.getAmount());
            assertFalse(service.hasIdentity(template));
            verify(first, never()).editMeta(any());
            assertTrue(service.modelCategories().isEmpty());
            assertEquals(Optional.of(ITEM), service.keyOf(first));
            assertTrue(service.menuFallback(first).isEmpty());
            assertEquals(2, service.definitionVersion(ITEM));
            assertEquals(2, first.getPersistentDataContainer().get(VERSION, PersistentDataType.INTEGER));
            assertThrows(UnsupportedOperationException.class, () -> service.keys().clear());
        } finally {
            service.close();
        }
    }

    @Test
    void appliesTheSharedModelToCopiesFromModuleAndProxiedDefinitionsOnly() {
        when(material.isItem()).thenReturn(true);
        var template = stacks.stack(material, 1, new HashMap<>());
        var other = new NamespacedKey("test", "other");
        var module = mock(IFoliaContentModule.class);
        when(module.key()).thenReturn(new NamespacedKey("test", "module"));
        when(module.items()).thenReturn(List.of(new ModeledItem(ITEM, template)));
        var proxy = new ProxyFactory(new ModeledItem(other, template)).getProxy();
        var service = new FoliaItemService(catalog(module, proxy));
        try {
            service.initialize(plugin());
            assertEquals(Map.of(ITEM, "其他", other, "其他"), service.modelCategories());
            assertTrue(service.recipeCategories().isEmpty());
            assertThrows(UnsupportedOperationException.class, () -> service.modelCategories().clear());
            for (var key : List.of(ITEM, other)) {
                var copy = stacks.stack(material, 1, new HashMap<>());
                doReturn(copy).when(template).clone();
                var created = service.create(key, 4);
                verify(created.getItemMeta()).setItemModel(new NamespacedKey("icons", "shared/test"));
                assertEquals(Optional.of(key), service.keyOf(created));
                assertTrue(service.menuFallback(created).isEmpty());
                assertEquals(4, created.getAmount());
            }
            verify(template, never()).editMeta(any());
            assertFalse(service.hasIdentity(template));
        } finally {
            service.close();
        }
        assertThrows(IllegalStateException.class, service::modelCategories);
    }

    @Test
    void menuFallbackFollowsValidatedIdentityAcrossSharedModelsAndVariants() {
        when(material.isItem()).thenReturn(true);
        var template = stacks.stack(material, 1, new HashMap<>());
        var heart = new CategorizedItem(template);
        var crystal = new CrystalItem(ITEM, template);
        var service = new FoliaItemService(catalog(heart, crystal));
        assertThrows(IllegalStateException.class, () -> service.menuFallback(template));
        try {
            service.initialize(plugin());
            var first = service.create(heart.key(), 5);
            var second = service.create(ITEM, 3);
            var shared = new NamespacedKey("icons", "shared/test");
            assertEquals(shared, first.getItemMeta().getItemModel());
            assertEquals(shared, second.getItemMeta().getItemModel());
            var fallback = Optional.of(NamespacedKey.minecraft("heart_of_the_sea"));
            assertEquals(fallback, service.menuFallback(first));
            assertEquals(Optional.of(NamespacedKey.minecraft("prismarine_crystals")), service.menuFallback(second));

            var category = stacks.stack(material, 1, new HashMap<>());
            category.editMeta(meta -> meta.setItemModel(shared));
            assertTrue(service.menuFallback(category).isEmpty());
            assertFalse(service.hasIdentity(category));
            assertEquals(shared, category.getItemMeta().getItemModel());

            var variant = new NamespacedKey("icons", "shared/variant");
            first.editMeta(meta -> meta.setItemModel(variant));
            var before = first.clone();
            assertEquals(fallback, service.menuFallback(first));
            assertTrue(first.isSimilar(before));
            assertEquals(5, first.getAmount());
            assertEquals(Optional.of(heart.key()), service.keyOf(first));
            assertEquals(variant, first.getItemMeta().getItemModel());
        } finally {
            service.close();
        }
        assertThrows(IllegalStateException.class, () -> service.menuFallback(template));
    }

    @Test
    void rejectsNonItemFallbackBeforePublishingAnyDefinitions() {
        when(material.isItem()).thenReturn(true);
        var template = stacks.stack(material, 1, new HashMap<>());
        var service = new FoliaItemService(catalog(new CategorizedItem(template), new InvalidFallback(ITEM, template)));
        try {
            var failure = assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin()));
            assertTrue(failure.getMessage().contains(ITEM.asString()));
            assertTrue(failure.getMessage().contains("WATER"));
            assertThrows(IllegalStateException.class, service::keys);
            assertThrows(IllegalStateException.class, () -> service.menuFallback(template));
        } finally {
            service.close();
        }
    }

    @Test
    void indexesOnlyAnnotatedIdentitiesAndKeepsTheCategoryIndependentOfTheModel() {
        when(material.isItem()).thenReturn(true);
        var template = stacks.stack(material, 1, new HashMap<>());
        template.editMeta(meta -> {
            meta.itemName(Component.text("公开").append(Component.text("名称")));
            meta.lore(List.of(Component.text("非检索字段")));
        });
        var categorized = new CategorizedItem(template);
        var preview = new NamespacedKey("test", "preview");
        var service = new FoliaItemService(catalog(categorized, new ModeledItem(preview, template),
                definition(ITEM, 1, template)));
        try {
            service.initialize(plugin());
            assertEquals(Map.of(categorized.key(), "materials", preview, "其他"), service.modelCategories());
            assertEquals(Map.of(categorized.key(), "supplies"), service.recipeCategories());
            template.editMeta(meta -> meta.itemName(Component.text("注册后变更")));
            assertEquals(Map.of(categorized.key(), "公开名称"), service.recipeNames());
            assertThrows(UnsupportedOperationException.class, () -> service.recipeNames().clear());
            assertThrows(UnsupportedOperationException.class, () -> service.recipeCategories().clear());
            assertEquals(3, service.keys().size());
        } finally {
            service.close();
        }
        assertThrows(IllegalStateException.class, service::recipeCategories);
        assertThrows(IllegalStateException.class, service::recipeNames);
    }

    @Test
    void refusesToReturnAnItemWhenTheDeclaredModelCannotBeApplied() {
        when(material.isItem()).thenReturn(true);
        var template = stacks.stack(material, 1, new HashMap<>());
        var invalid = template.clone();
        doReturn(false).when(invalid).editMeta(any());
        doReturn(invalid).when(template).clone();
        var item = new ModeledItem(ITEM, template);
        var service = new FoliaItemService(catalog(item));
        try {
            service.initialize(plugin());
            var failure = assertThrows(IllegalStateException.class, () -> service.create(ITEM, 1));
            assertTrue(failure.getMessage().contains("icons:shared/test"));
        } finally {
            service.close();
        }
    }

    @Test
    void invalidModelPreventsPublishingEvenAnOtherwiseValidItem() {
        when(material.isItem()).thenReturn(true);
        var template = stacks.stack(material, 1, new HashMap<>());
        var service = new FoliaItemService(catalog(definition(ITEM, 1, template), new InvalidModel(template)));
        try {
            var failure = assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin()));
            assertTrue(failure.getMessage().contains(InvalidModel.class.getName()));
            assertThrows(IllegalStateException.class, service::keys);
        } finally {
            service.close();
        }
    }

    @Test
    void modelKeysRequireAnExplicitNamespaceAndUnambiguousPath() {
        for (String value : List.of("icon", ":icon", "Icons:icon", "..:icon", "icons:/a", "icons:a/",
                "icons:a//b", "icons:a/./b", "icons:a/../b")) {
            assertThrows(IllegalArgumentException.class, () -> FoliaItemModelUtils.parse(value, "测试声明"), value);
        }
    }

    @Test
    void preservesUnknownAndDamagedIdentityAsCustomInsteadOfPlainMaterial() {
        when(material.isItem()).thenReturn(true);
        var service = new FoliaItemService(catalog(new CrystalItem(ITEM, stacks.stack(material, 1, new HashMap<>()))));
        service.initialize(plugin());
        try {
            assertFalse(service.hasIdentity(null));
            assertTrue(service.keyOf(null).isEmpty());
            ItemStack ordinary = stacks.stack(material, 1, new HashMap<>());
            assertFalse(service.hasIdentity(ordinary));
            assertTrue(service.keyOf(ordinary).isEmpty());
            assertTrue(service.menuFallback(ordinary).isEmpty());
            var wrongMaterial = stacks.stack(mock(Material.class), 1,
                    new HashMap<>(Map.of(TYPE, ITEM.asString(), VERSION, 1)));
            assertTrue(service.menuFallback(wrongMaterial).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> service.keyOf(wrongMaterial));

            List<Map<NamespacedKey, Object>> invalid = List.of(
                    Map.of(VERSION, 1),
                    Map.of(TYPE, ITEM.asString()),
                    Map.of(TYPE, "unknown:component", VERSION, 1),
                    Map.of(TYPE, "component", VERSION, 1),
                    Map.of(TYPE, "错误身份", VERSION, 1),
                    Map.of(TYPE, ITEM.asString(), VERSION, "1"),
                    Map.of(TYPE, ITEM.asString(), VERSION, 0),
                    Map.of(TYPE, ITEM.asString(), VERSION, 2));
            for (var data : invalid) {
                ItemStack damaged = stacks.stack(material, 1, new HashMap<>(data));
                assertTrue(service.hasIdentity(damaged));
                assertTrue(service.menuFallback(damaged).isEmpty());
                assertThrows(IllegalArgumentException.class, () -> service.keyOf(damaged));
                assertEquals(data.get(TYPE), damaged.getPersistentDataContainer().get(TYPE, PersistentDataType.STRING));
            }
        } finally {
            service.close();
        }
    }

    @Test
    void duplicateOrInvalidDefinitionsNeverPublishAPartialRegistry() {
        when(material.isItem()).thenReturn(true);
        ItemStack template = stacks.stack(material, 1, new HashMap<>());
        var definition = definition(ITEM, 1, template);
        var duplicate = new FoliaItemService(catalog(definition, definition));
        assertThrows(IllegalStateException.class, () -> duplicate.initialize(plugin()));
        assertThrows(IllegalStateException.class, duplicate::keys);
        duplicate.close();

        var invalidVersion = new FoliaItemService(catalog(definition(ITEM, 0, template)));
        assertThrows(IllegalStateException.class, () -> invalidVersion.initialize(plugin()));
        assertThrows(IllegalStateException.class, () -> invalidVersion.create(ITEM, 1));

        ItemStack stamped = stacks.stack(material, 1, new HashMap<>(Map.of(TYPE, ITEM.asString())));
        var reserved = new FoliaItemService(catalog(definition(ITEM, 1, stamped)));
        assertThrows(IllegalStateException.class, () -> reserved.initialize(plugin()));
        assertThrows(IllegalStateException.class, reserved::keys);
    }

    @Test
    void rejectsWrongMaterialCountsAndFactoryChanges() {
        when(material.isItem()).thenReturn(true);
        var definition = definition(ITEM, 1, stacks.stack(material, 1, new HashMap<>()));
        var service = new FoliaItemService(catalog(definition));
        service.initialize(plugin());
        try {
            assertThrows(IllegalArgumentException.class, () -> service.create(ITEM, 0));
            assertThrows(IllegalArgumentException.class, () -> service.create(ITEM, 65));
            assertThrows(IllegalArgumentException.class,
                    () -> service.create(new NamespacedKey("test", "missing"), 1));
            Material another = mock(Material.class);
            ItemStack changed = stacks.stack(another, 1, new HashMap<>(Map.of(TYPE, ITEM.asString(), VERSION, 1)));
            assertThrows(IllegalArgumentException.class, () -> service.keyOf(changed));
            ItemStack changedFactoryValue = stacks.stack(another, 1, new HashMap<>());
            when(definition.createStack()).thenReturn(changedFactoryValue);
            assertThrows(IllegalStateException.class, () -> service.create(ITEM, 1));
        } finally {
            service.close();
        }
    }

    @Test
    void shutdownInItemFactoryDiscardsTheUnpublishedRegistry() {
        when(material.isItem()).thenReturn(true);
        var template = stacks.stack(material, 1, new HashMap<>());
        var item = definition(ITEM, 1, template);
        var service = new FoliaItemService(catalog(item));
        doAnswer(invocation -> {
            service.close();
            return template;
        }).doReturn(template).when(item).createStack();
        try {
            assertThrows(IllegalStateException.class, () -> service.initialize(plugin()));
            assertThrows(IllegalStateException.class, service::keys);
            service.initialize(plugin());
            assertEquals(1, service.definitionVersion(ITEM));
        } finally {
            service.close();
        }
    }

    @Test
    void rejectsAFactoryCallingItselfThroughAnotherDefinitionButPermitsIndependentCalls() {
        when(material.isItem()).thenReturn(true);
        var otherKey = new NamespacedKey("test", "other");
        var template = stacks.stack(material, 1, new HashMap<>());
        var first = definition(ITEM, 1, template);
        var second = definition(otherKey, 1, template);
        var service = new FoliaItemService(catalog(first, second));
        try {
            service.initialize(plugin());
            doAnswer(invocation -> service.create(otherKey, 1)).doReturn(template).when(first).createStack();
            doAnswer(invocation -> service.create(ITEM, 1)).doReturn(template).when(second).createStack();
            assertThrows(IllegalStateException.class, () -> service.create(ITEM, 1));
            assertEquals(Optional.of(ITEM), service.keyOf(service.create(ITEM, 1)));
            assertEquals(Optional.of(otherKey), service.keyOf(service.create(otherKey, 1)));
        } finally {
            service.close();
        }
    }

    @Test
    void supportsEmptyDefinitionsAndExplicitShutdown() {
        var service = new FoliaItemService(catalog());
        assertThrows(IllegalStateException.class, service::keys);
        service.initialize(plugin());
        assertTrue(service.keys().isEmpty());
        assertThrows(IllegalStateException.class, () -> service.initialize(plugin()));
        service.close();
        service.close();
        assertThrows(IllegalStateException.class, () -> service.hasIdentity(null));
    }

    private static IFoliaItemDefinition definition(NamespacedKey key, int version, ItemStack template) {
        var definition = mock(IFoliaItemDefinition.class);
        when(definition.key()).thenReturn(key);
        when(definition.version()).thenReturn(version);
        when(definition.createStack()).thenReturn(template);
        return definition;
    }

    /**
     * 不同身份共享外观，工厂返回同一个样品以验证服务端的副本边界。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.0.0
     * @version MC-1.1.0
     */
    @FoliaItemModel("icons:shared/test")
    private record ModeledItem(NamespacedKey key, ItemStack template) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            return template;
        }
    }

    /**
     * 声明自定义分类，主图与变体共用一个回退模型。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.0.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "icons:shared/test", category = "materials", recipeCategory = "supplies",
            variants = "icons:shared/variant", menuFallback = Material.HEART_OF_THE_SEA)
    private record CategorizedItem(ItemStack template) implements IFoliaItemDefinition {
        @Override
        public NamespacedKey key() {
            return new NamespacedKey("test", "categorized");
        }

        @Override
        public ItemStack createStack() {
            return template;
        }
    }

    /**
     * 与其他定义共用主图但指定独立的原版外观。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "icons:shared/test", menuFallback = Material.PRISMARINE_CRYSTALS)
    private record CrystalItem(NamespacedKey key, ItemStack template) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            return template;
        }
    }

    /**
     * 不含物品形态的错误回退声明。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "icons:shared/test", menuFallback = Material.WATER)
    private record InvalidFallback(NamespacedKey key, ItemStack template) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            return template;
        }
    }

    /**
     * 不允许把物品模型映射到声明路径以外的目录。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.0.0
     * @version MC-1.1.0
     */
    @FoliaItemModel("icons:../test")
    private record InvalidModel(ItemStack template) implements IFoliaItemDefinition {
        @Override
        public NamespacedKey key() {
            return new NamespacedKey("test", "invalid");
        }

        @Override
        public ItemStack createStack() {
            return template;
        }
    }

    private static JavaPlugin plugin() {
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        return plugin;
    }
}
