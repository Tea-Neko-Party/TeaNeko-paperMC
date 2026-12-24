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
 * @date 2026/12/24
 * @since MC-1.0.0
 * @version MC-1.6.0
 */
@TeaNekoInitializer(priority = 450, dependsOn = {IFoliaItemRegistry.class, FoliaMenuService.class,
        FoliaRecipeService.class})
public final class FoliaItemBrowser implements ITeaNekoInitializer {
    public static final String PERMISSION = "teaneko.item.browse";
    public static final String GIVE_PERMISSION = "teaneko.item.give";
    public static final String RECIPE_PERMISSION = "teaneko.recipe.browse";

    private final IFoliaItemRegistry items;
    private final IClassScanner classes;
    private final FoliaMenuService menus;
    private final FoliaRecipeService recipes;
    private final RegistrationSlot<Map<String, FoliaPagedMenu<FoliaBrowserCategory>>> directory =
            new RegistrationSlot<>("物品浏览目录");

    /**
     * @param items 已注册物品及其模型分类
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
            var categories = FoliaBrowserCategory.collect(items.modelCategories(),
                    classes.getClassesWithAnnotation(FoliaItemCategory.class), resolve);
            var publicCategories = FoliaBrowserCategory.forRecipes(categories, items.keys(), recipes.vanillaItems());
            return Map.of(
                    PERMISSION, new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS,
                            Component.text("模型分类", NamedTextColor.GOLD), categories,
                            (category, page) -> categoryButton(category, page, true), null),
                    RECIPE_PERMISSION, new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS,
                            Component.text("物品分类", NamedTextColor.GOLD), publicCategories,
                            (category, page) -> categoryButton(category, page, false), null));
        });
    }

    /**
     * @param player 发起浏览的管理员身份
     * @return 模型预览首屏打开的完成阶段，领取时另外复核发放权限
     */
    public CompletionStage<Void> open(FoliaOnlinePlayerRef player) {
        return menus.open(player, PERMISSION, () -> new FoliaMenu(
                Component.text("管理员 · 模型预览"), directory.requireReady().get(PERMISSION).page(1)));
    }

    /**
     * @param player 查询配方的玩家身份
     * @return 只读配方图鉴打开的完成阶段，管理员在此窗口也不能领取物品
     */
    public CompletionStage<Void> openRecipes(FoliaOnlinePlayerRef player) {
        return menus.open(player, RECIPE_PERMISSION, () -> new FoliaMenu(
                Component.text("配方图鉴"), directory.requireReady().get(RECIPE_PERMISSION).page(1)));
    }

    /** 分类按钮保留来源页码与入口类型，翻页始终沿用同一个会话的权限。 */
    private FoliaMenuButton categoryButton(FoliaBrowserCategory category, int origin, boolean preview) {
        var icon = ItemStack.of(category.icon());
        var name = Component.text(category.name(), NamedTextColor.GOLD);
        if (!icon.editMeta(meta -> {
            meta.itemName(name);
            meta.lore(List.of(Component.text("共 " + category.keys().size() + " 种物品", NamedTextColor.GRAY)));
            if (category.model() != null) {
                meta.setItemModel(category.model());
            }
        })) {
            throw new IllegalStateException("无法创建分类图标：" + category.name());
        }
        return new FoliaMenuButton(icon, click -> itemPages(category, origin, preview).show(click, 1));
    }

    /** 从配方详情返回时只重建来源页，避免在会话中串联保留历史布局。 */
    private FoliaPagedMenu<IFoliaRecipeItem> itemPages(FoliaBrowserCategory category, int origin, boolean preview) {
        String permission = preview ? PERMISSION : RECIPE_PERMISSION;
        var back = FoliaMenuButton.named(Material.COMPASS, Component.text("返回分类", NamedTextColor.YELLOW))
                .withAction(click -> directory.requireReady().get(permission).show(click, origin));
        return new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, Component.text(category.name(), NamedTextColor.GOLD),
                category.keys(), (item, page) -> preview
                        ? previewButton(item.key()) : recipeButton(item, category, origin, page), back);
    }

    /** 仅在实体域的普通左键动作中创建一件原始物品，满包时不掉落或覆盖已有物品。 */
    private FoliaMenuButton previewButton(NamespacedKey key) {
        return FoliaMenuButton.described(items.create(key, 1),
                Component.text(key.asString(), NamedTextColor.DARK_GRAY),
                Component.text("左键领取一件 · 需要发放权限", NamedTextColor.GREEN))
                .withPlayerAction((click, player) -> {
                    if (click.click() != ClickType.LEFT) {
                        return;
                    }
                    if (!player.hasPermission(GIVE_PERMISSION)) {
                        player.sendMessage("你没有领取模型物品的权限。");
                        return;
                    }
                    var item = items.create(key, 1);
                    if (player.getInventory().addItem(item).isEmpty()) {
                        player.sendMessage("已领取 1 件物品。");
                    } else {
                        player.sendMessage("背包已满，未领取物品。");
                    }
                });
    }

    /** 使用与实际工作站和机器共用的反向索引，按左右键选择产物或用途。 */
    private FoliaMenuButton recipeButton(IFoliaRecipeItem item, FoliaBrowserCategory category, int origin, int page) {
        var outputs = recipes.producing(item);
        var uses = recipes.using(item);
        return FoliaMenuButton.described(item.icon(items),
                Component.text(item.key().asString(), NamedTextColor.DARK_GRAY),
                Component.text("左键 · 合成方式（" + outputs.size() + "）", NamedTextColor.GREEN),
                Component.text("右键 · 用途（" + uses.size() + "）", NamedTextColor.AQUA))
                .withAction(click -> {
                    var back = FoliaMenuButton.named(Material.COMPASS, Component.text("返回物品列表", NamedTextColor.YELLOW))
                            .withAction(previous -> itemPages(category, origin, false).show(previous, page));
                    boolean usage = click.click() == ClickType.RIGHT;
                    var detail = new FoliaRecipePages(menus, items, item, usage, usage ? uses : outputs, back);
                    return detail.show(click, 0, 0);
                });
    }

    /** 撤回分类快照，窗口和已提交的实体任务由菜单服务统一关闭。 */
    @Override
    public void close() {
        directory.close();
    }
}
