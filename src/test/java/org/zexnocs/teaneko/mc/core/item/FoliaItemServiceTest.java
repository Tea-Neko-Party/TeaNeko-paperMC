package org.zexnocs.teaneko.mc.core.item;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;

/**
 * 从初始化、创建和身份解析入口验证物品声明隔离、持久标记和关闭契约。
 *
 * @author zExNocs
 * @date 2026/12/22
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaItemServiceTest {
    private static final NamespacedKey ITEM = new NamespacedKey("test", "component");
    private static final NamespacedKey TYPE = new NamespacedKey("teanekomc", "item/type");
    private static final NamespacedKey VERSION = new NamespacedKey("teanekomc", "item/version");
    private final Material material = mock(Material.class);

    @Test
    void createsIndependentStampedItemsWithoutMutatingTheFactoryValue() {
        when(material.isItem()).thenReturn(true);
        ItemStack template = stack(material, 1, new HashMap<>());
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
            assertEquals(Optional.of(ITEM), service.keyOf(first));
            assertEquals(2, service.definitionVersion(ITEM));
            assertEquals(2, first.getPersistentDataContainer().get(VERSION, PersistentDataType.INTEGER));
            assertThrows(UnsupportedOperationException.class, () -> service.keys().clear());
        } finally {
            service.close();
        }
    }

    @Test
    void preservesUnknownAndDamagedIdentityAsCustomInsteadOfPlainMaterial() {
        when(material.isItem()).thenReturn(true);
        var service = new FoliaItemService(catalog(definition(ITEM, 1, stack(material, 1, new HashMap<>()))));
        service.initialize(plugin());
        try {
            assertFalse(service.hasIdentity(null));
            assertTrue(service.keyOf(null).isEmpty());
            ItemStack ordinary = stack(material, 1, new HashMap<>());
            assertFalse(service.hasIdentity(ordinary));
            assertTrue(service.keyOf(ordinary).isEmpty());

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
                ItemStack damaged = stack(material, 1, new HashMap<>(data));
                assertTrue(service.hasIdentity(damaged));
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
        ItemStack template = stack(material, 1, new HashMap<>());
        var definition = definition(ITEM, 1, template);
        var duplicate = new FoliaItemService(catalog(definition, definition));
        assertThrows(IllegalStateException.class, () -> duplicate.initialize(plugin()));
        assertThrows(IllegalStateException.class, duplicate::keys);
        duplicate.close();

        var invalidVersion = new FoliaItemService(catalog(definition(ITEM, 0, template)));
        assertThrows(IllegalStateException.class, () -> invalidVersion.initialize(plugin()));
        assertThrows(IllegalStateException.class, () -> invalidVersion.create(ITEM, 1));

        ItemStack stamped = stack(material, 1, new HashMap<>(Map.of(TYPE, ITEM.asString())));
        var reserved = new FoliaItemService(catalog(definition(ITEM, 1, stamped)));
        assertThrows(IllegalStateException.class, () -> reserved.initialize(plugin()));
        assertThrows(IllegalStateException.class, reserved::keys);
    }

    @Test
    void rejectsWrongMaterialCountsAndFactoryChanges() {
        when(material.isItem()).thenReturn(true);
        var definition = definition(ITEM, 1, stack(material, 1, new HashMap<>()));
        var service = new FoliaItemService(catalog(definition));
        service.initialize(plugin());
        try {
            assertThrows(IllegalArgumentException.class, () -> service.create(ITEM, 0));
            assertThrows(IllegalArgumentException.class, () -> service.create(ITEM, 65));
            assertThrows(IllegalArgumentException.class,
                    () -> service.create(new NamespacedKey("test", "missing"), 1));
            Material another = mock(Material.class);
            ItemStack changed = stack(another, 1, new HashMap<>(Map.of(TYPE, ITEM.asString(), VERSION, 1)));
            assertThrows(IllegalArgumentException.class, () -> service.keyOf(changed));
            ItemStack changedFactoryValue = stack(another, 1, new HashMap<>());
            when(definition.createStack()).thenReturn(changedFactoryValue);
            assertThrows(IllegalStateException.class, () -> service.create(ITEM, 1));
        } finally {
            service.close();
        }
    }

    @Test
    void shutdownInItemFactoryDiscardsTheUnpublishedRegistry() {
        when(material.isItem()).thenReturn(true);
        var template = stack(material, 1, new HashMap<>());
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
        var template = stack(material, 1, new HashMap<>());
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

    private static JavaPlugin plugin() {
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        return plugin;
    }

    private static ItemStack stack(Material material, int initialAmount, Map<NamespacedKey, Object> values) {
        var data = mock(PersistentDataContainer.class);
        when(data.has(any(NamespacedKey.class)))
                .thenAnswer(call -> values.containsKey(call.getArgument(0, NamespacedKey.class)));
        when(data.get(any(), any())).thenAnswer(call -> {
            PersistentDataType<?, ?> type = call.getArgument(1);
            Object value = values.get(call.getArgument(0, NamespacedKey.class));
            if (value != null && !type.getComplexType().isInstance(value)) {
                throw new IllegalArgumentException("物品字段的持久化类型不兼容。");
            }
            return value;
        });
        doAnswer(call -> {
            values.put(call.getArgument(0), call.getArgument(2));
            return null;
        }).when(data).set(any(), any(), any());
        var amount = new AtomicInteger(initialAmount);
        var stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenAnswer(call -> amount.get());
        when(stack.isEmpty()).thenAnswer(call -> amount.get() <= 0);
        when(stack.getMaxStackSize()).thenReturn(64);
        when(stack.getPersistentDataContainer()).thenReturn(data);
        when(stack.clone()).thenAnswer(call -> stack(material, amount.get(), new HashMap<>(values)));
        doAnswer(call -> {
            amount.set(call.getArgument(0));
            return null;
        }).when(stack).setAmount(anyInt());
        when(stack.editPersistentDataContainer(any())).thenAnswer(call -> {
            Consumer<PersistentDataContainer> editor = call.getArgument(0);
            editor.accept(data);
            return true;
        });
        return stack;
    }
}
