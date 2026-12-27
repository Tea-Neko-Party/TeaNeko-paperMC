package org.zexnocs.teaneko.mc.feature.itembrowser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaLargeChestMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/**
 * 管理员模型预览与玩家配方图鉴共用分类布局。两种入口在建页时绑定不同的动作，不根据玩家身份切换。
 * 分类声明只在初始化时扫描，玩家实体域按需创建当前页图标。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(priority = 450, dependsOn = {IFoliaItemRegistry.class, FoliaMenuService.class,
        FoliaRecipeService.class})
public final class FoliaItemBrowser implements ITeaNekoInitializer {
    public static final String PERMISSION = "teaneko.item.browse";
    public static final String GIVE_PERMISSION = "teaneko.item.give";
    public static final String RECIPE_PERMISSION = FoliaRecipePages.PERMISSION;

    private final IFoliaItemRegistry items;
    private final IClassScanner classes;
    private final FoliaMenuService menus;
    private final FoliaRecipeService recipes;
    private final RegistrationSlot<Directory> directory = new RegistrationSlot<>("物品浏览目录");

    /**
     * @param items 已注册物品及其模型预览、配方图鉴分类
     * @param classes 初始化时发现分类外观声明
     * @param menus 负责窗口生命周期与权限复核
     * @param recipes 已发布的产物和用途索引
     */
    public FoliaItemBrowser(IFoliaItemRegistry items, IClassScanner classes, FoliaMenuService menus,
                            FoliaRecipeService recipes) {
        this.items = items;
        this.classes = classes;
        this.menus = menus;
        this.recipes = recipes;
    }

    /** 分类注册全部通过后才发布目录，空注册表仍保留全部物品入口。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        directory.register(() -> {
            var resolve = FoliaMessages.references(() -> plugin.getDataFolder().toPath());
            var icons = FoliaBrowserCategory.appearances(
                    classes.getClassesWithAnnotation(FoliaItemCategory.class), resolve);
            var messages = FoliaMessages.load(plugin.getDataFolder().toPath(), "item-browser");
            var allName = messages.text("browser.teaneko.category.all");
            var categories = FoliaBrowserCategory.collect(items.modelCategories(), icons, allName);
            var publicCategories = FoliaBrowserCategory.collect(items.recipeCategories(), icons, allName);
            return new Directory(messages,
                    new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS,
                            Component.text(messages.text("browser.teaneko.models"), NamedTextColor.GOLD), categories,
                            (category, page) -> categoryButton(category, page, true), null),
                    new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS,
                            Component.text(messages.text("browser.teaneko.categories"), NamedTextColor.GOLD),
                            publicCategories,
                            (category, page) -> categoryButton(category, page, false), null));
        });
    }

    /**
     * @param player 发起浏览的管理员身份
     * @return 模型预览首屏打开的完成阶段，领取时另外复核发放权限
     */
    public CompletionStage<Void> open(FoliaOnlinePlayerRef player) {
        return menus.open(player, PERMISSION, () -> {
            var current = directory.requireReady();
            return new FoliaMenu(Component.text(current.messages().text("browser.teaneko.admin")),
                    current.models().page(1));
        });
    }

    /**
     * @param player 查询配方的玩家身份
     * @return 只读配方图鉴打开的完成阶段，管理员在此窗口也不能领取物品
     */
    public CompletionStage<Void> openRecipes(FoliaOnlinePlayerRef player) {
        return menus.openForViewer(player, RECIPE_PERMISSION, viewer -> {
            var current = directory.requireReady();
            var title = Component.text(current.messages().text("browser.teaneko.catalog"));
            var heading = FoliaRecipePages.CATALOG.title(title, FoliaMenu.DEFAULT_ROWS, menus.hasMenuResources(viewer));
            return new FoliaMenu(heading, current.catalog().page(1));
        });
    }

    /** 分类按钮保留来源页码与入口类型，翻页始终沿用同一个会话的权限。 */
    private FoliaMenuButton categoryButton(FoliaBrowserCategory category, int origin, boolean preview) {
        var icon = ItemStack.of(category.icon());
        var name = Component.text(category.name(), NamedTextColor.GOLD);
        var size = directory.requireReady().messages().format("browser.teaneko.category.size",
                Map.of("count", category.keys().size()));
        if (!icon.editMeta(meta -> {
            meta.itemName(name);
            meta.lore(List.of(Component.text(size, NamedTextColor.GRAY)));
            if (category.model() != null) {
                meta.setItemModel(category.model());
            }
        })) {
            throw new IllegalStateException("无法创建分类图标：" + category.name());
        }
        return new FoliaMenuButton(icon, click -> {
            var current = directory.requireReady();
            var categories = preview ? current.models() : current.catalog();
            var caption = current.messages().text("browser.teaneko.back.categories");
            var back = FoliaMenuButton.named(Material.COMPASS, Component.text(caption, NamedTextColor.YELLOW))
                    .withAction(previous -> categories.show(previous, origin));
            if (preview) {
                return new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, name, category.keys(),
                        (key, page) -> previewButton(key), back).show(click, 1);
            }
            var listing = new RecipeListing(menus, items, recipes, current.messages(), name, category.keys(), back);
            return listing.menu.show(click, 1);
        });
    }

    /** 仅在实体域的普通左键动作中创建一件原始物品，满包时不掉落或覆盖已有物品。 */
    private FoliaMenuButton previewButton(NamespacedKey key) {
        var messages = directory.requireReady().messages();
        return FoliaMenuButton.described(items.create(key, 1),
                Component.text(key.asString(), NamedTextColor.DARK_GRAY),
                Component.text(messages.text("browser.teaneko.preview.hint"), NamedTextColor.GREEN))
                .withPlayerAction((click, player) -> {
                    if (click.click() != ClickType.LEFT) {
                        return;
                    }
                    if (!player.hasPermission(GIVE_PERMISSION)) {
                        player.sendMessage(messages.text("browser.teaneko.preview.denied"));
                        return;
                    }
                    var item = items.create(key, 1);
                    if (player.getInventory().addItem(item).isEmpty()) {
                        player.sendMessage(messages.text("browser.teaneko.preview.given"));
                    } else {
                        player.sendMessage(messages.text("browser.teaneko.preview.full"));
                    }
                });
    }

    /**
     * 每次进入公开分类单独持有查询位置，详情只引用本次列表，不缓存玩家、窗口或已渲染的历史页。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private static final class RecipeListing {
        private final FoliaMenuService menus;
        private final IFoliaItemRegistry items;
        private final FoliaRecipeService recipes;
        private final FoliaMessages messages;
        private final FoliaLargeChestMenu<NamespacedKey> menu;

        private RecipeListing(FoliaMenuService menus, IFoliaItemRegistry items, FoliaRecipeService recipes,
                              FoliaMessages messages, Component title, List<NamespacedKey> keys, FoliaMenuButton back) {
            this.menus = menus;
            this.items = items;
            this.recipes = recipes;
            this.messages = messages;
            var names = items.recipeNames();
            var fallback = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, title, keys, this::button, back);
            menu = new FoliaLargeChestMenu<>(fallback,
                    key -> names.getOrDefault(key, key.asString()) + " " + key.asString());
        }

        /** 左右键始终只查询产物或用途，即使操作者另有管理员权限。 */
        private FoliaMenuButton button(NamespacedKey key, int page) {
            var item = new IFoliaRecipeItem.Registered(key);
            var outputs = recipes.producing(item);
            var uses = recipes.using(item);
            return FoliaMenuButton.described(item.icon(items),
                    Component.text(key.asString(), NamedTextColor.DARK_GRAY),
                    Component.text(messages.format("browser.teaneko.open.craft", Map.of("count", outputs.size())),
                            NamedTextColor.GREEN),
                    Component.text(messages.format("browser.teaneko.open.uses", Map.of("count", uses.size())),
                            NamedTextColor.AQUA))
                    .withPlayerStage((click, viewer) -> {
                        boolean usage = click.click() == ClickType.RIGHT;
                        var detail = new FoliaRecipePages(menus, items, recipes, messages,
                                menus.hasMenuResources(viewer), menu, page);
                        return detail.show(click, new FoliaRecipePages.Page(item, usage, null), false);
                    });
        }
    }

    /** 撤回分类快照，窗口和已提交的实体任务由菜单服务统一关闭。 */
    @Override
    public void close() {
        directory.close();
    }

    /**
     * 一次发布同版文案与相互独立的只读图鉴和管理员预览入口。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Directory(FoliaMessages messages, FoliaPagedMenu<FoliaBrowserCategory> models,
                             FoliaPagedMenu<FoliaBrowserCategory> catalog) {
    }
}
