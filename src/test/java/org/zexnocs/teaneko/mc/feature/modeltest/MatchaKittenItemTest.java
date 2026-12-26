package org.zexnocs.teaneko.mc.feature.modeltest;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.zexnocs.teaneko.core.scanner.ClassScanner;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;

/**
 * 通过 Spring 扫描和物品注册表验证测试物品仅进入模型预览，并与分类使用同一模型。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class MatchaKittenItemTest {
    @Test
    void discoversTheSampleAndAppliesItsCategoryModelToTheRegisteredItem(@TempDir Path directory) throws IOException {
        var language = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("item-browser.json");
        Files.writeString(language, """
                {"browser.teaneko.category.model_test":"测试分类","item.teaneko.matcha_kitten.name":"测试抹茶"}
                """);
        try (var context = new AnnotationConfigApplicationContext(); var stacks = mockStatic(ItemStack.class)) {
            String root = getClass().getPackageName();
            AutoConfigurationPackages.register(context, root);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("模型测试",
                    Map.of("teaneko.mc.data-directory", directory.toString())));
            context.scan(root);
            context.refresh();
            var definition = context.getBean(MatchaKittenItem.class);
            var categories = new ClassScanner(context).getClassesWithAnnotation(FoliaItemCategory.class);
            var category = categories.get(MatchaKittenItem.class);
            assertEquals("测试分类", FoliaMessages.references(() -> directory).apply(category.name()));
            assertEquals(Material.PAPER, category.icon());
            assertEquals("teaneko:icons/matcha_kitten", category.model());

            var plugin = mock(JavaPlugin.class);
            when(plugin.namespace()).thenReturn("teanekomc");
            // 服务端材料注册表由游戏提供，独立测试只替代物品及其元数据。
            Material paper = mock();
            when(paper.isItem()).thenReturn(true);
            ItemStack sample = mock();
            ItemStack copy = mock();
            ItemMeta original = mock();
            ItemMeta applied = mock();
            stacks.when(() -> ItemStack.of(Material.PAPER)).thenReturn(sample);
            when(sample.getType()).thenReturn(paper);
            when(sample.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
            when(sample.clone()).thenReturn(copy);
            when(copy.getType()).thenReturn(paper);
            when(copy.getMaxStackSize()).thenReturn(64);
            when(copy.editPersistentDataContainer(any())).thenReturn(true);
            when(sample.editMeta(any())).thenAnswer(call -> {
                Consumer<ItemMeta> editor = call.getArgument(0);
                editor.accept(original);
                return true;
            });
            when(copy.editMeta(any())).thenAnswer(call -> {
                Consumer<ItemMeta> editor = call.getArgument(0);
                editor.accept(applied);
                return true;
            });

            var service = new FoliaItemService(catalog(context.getBean(IFoliaItemDefinition.class)));
            try {
                service.initialize(plugin);
                var key = new NamespacedKey("teaneko", "matcha_kitten");
                assertEquals(key, definition.key());
                assertEquals(category.value(), service.modelCategories().get(key));
                assertTrue(service.recipeCategories().isEmpty());
                assertSame(copy, service.create(key, 1));
                verify(original, atLeastOnce()).itemName(Component.text("测试抹茶", NamedTextColor.GREEN));
                verify(original, atLeastOnce()).lore(argThat(lines -> lines != null && !lines.isEmpty()));
                verify(applied).setItemModel(NamespacedKey.fromString(category.model()));
            } finally {
                service.close();
            }
        }
    }
}
