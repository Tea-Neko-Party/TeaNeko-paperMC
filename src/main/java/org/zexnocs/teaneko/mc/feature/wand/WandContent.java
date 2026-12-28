package org.zexnocs.teaneko.mc.feature.wand;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.custom;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.material;

/**
 * 暮铃手杖的物品、工具分类与工作台配方。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
@Service
final class WandContent implements IFoliaContentModule {
    static final NamespacedKey DUSK_BELL_WAND = new NamespacedKey("teaneko", "dusk_bell_wand");
    private static final String MODEL = "teaneko:tools/dusk_bell_wand";
    final FoliaMessages messages;
    final int limit;
    private final List<IFoliaItemDefinition> items;

    /**
     * 内容目录在玩法启动前收集物品。此处一次性读取上限，供物品说明、预览和实际使用共享。
     *
     * @param dataDirectory 插件数据目录
     * @throws IllegalStateException 配置无法读取或上限不合法
     */
    WandContent(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        var directory = Path.of(dataDirectory);
        var file = directory.resolve("config.yml");
        var config = new YamlConfiguration();
        if (!Files.notExists(file)) {
            try {
                config.load(file.toFile());
            } catch (IOException | InvalidConfigurationException failure) {
                throw new IllegalStateException("无法读取建筑手杖配置。", failure);
            }
        }
        if (config.contains("building-wand") && !config.isConfigurationSection("building-wand")
                || !(config.get("building-wand.limit", 24) instanceof Integer value) || value < 1 || value > 64) {
            throw new IllegalStateException("building-wand.limit 必须是 1 至 64 的整数。");
        }
        limit = value;
        messages = FoliaMessages.load(directory, "wand");
        items = List.of(new DuskBellWand(DUSK_BELL_WAND, messages, limit));
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("teaneko", "wand");
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        return items;
    }

    /**
     * 杖头只认暮铃成品，杖身排除带项目身份的木棍。左右镜像由工作台统一匹配。
     *
     * @param items 已初始化的物品注册表
     * @return 每次合成一把手杖的有序配方
     */
    @Override
    public List<FoliaStationRecipe> recipes(IFoliaItemRegistry items) {
        return List.of(FoliaStationRecipe.shaped(DUSK_BELL_WAND, items.create(DUSK_BELL_WAND, 1),
                Map.of('B', custom(new NamespacedKey("teaneko", "dusk_bell")), 'S', material(Material.STICK)),
                "B  ", " S ", "  S").workbenchOnly());
    }

    /**
     * 成品使用可堆叠的回响碎片，避免客户端投影工具拦截普通木棍的右键。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.10.0
     */
    @FoliaItemCategory(value = "tools", name = "i18n:wand:browser.teaneko.category.tools",
            icon = Material.ECHO_SHARD, model = MODEL)
    @FoliaItemModel(value = MODEL, category = "tools", recipeCategory = "tools", menuFallback = Material.ECHO_SHARD)
    private static final class DuskBellWand implements IFoliaItemDefinition {
        private final NamespacedKey key;
        private final Component name;
        private final List<Component> lore;

        DuskBellWand(NamespacedKey key, FoliaMessages messages, int limit) {
            this.key = key;
            name = text(messages.text("item.teaneko.dusk_bell_wand.name"), LIGHT_PURPLE);
            lore = List.of(
                    text(messages.text("item.teaneko.dusk_bell_wand.story"), GRAY).decoration(ITALIC, false),
                    text(messages.text("item.teaneko.dusk_bell_wand.hands"), WHITE).decoration(ITALIC, false),
                    text(messages.text("item.teaneko.dusk_bell_wand.use"), WHITE).decoration(ITALIC, false),
                    text(messages.format("item.teaneko.dusk_bell_wand.limit", Map.of("limit", limit)), AQUA)
                            .decoration(ITALIC, false),
                    text(messages.text("item.teaneko.dusk_bell_wand.cost"), WHITE).decoration(ITALIC, false));
        }

        /** {@inheritDoc} */
        @Override
        public NamespacedKey key() {
            return key;
        }

        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            var stack = ItemStack.of(Material.ECHO_SHARD);
            if (!stack.editMeta(meta -> {
                meta.itemName(name);
                meta.lore(lore);
            })) {
                throw new IllegalStateException("无法写入暮铃手杖说明。");
            }
            return stack;
        }
    }
}
