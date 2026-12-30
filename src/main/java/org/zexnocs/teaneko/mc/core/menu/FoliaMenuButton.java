package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * 保存按钮图标的独立序列化快照与扩展动作。动作闭包只应持有服务和不可变业务数据。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
public final class FoliaMenuButton {
    private final byte[] icon;
    private final BiFunction<FoliaMenuClick, Player, CompletionStage<Void>> action;
    private final Kind kind;

    /**
     * @param icon 图标，调用期间必须属于当前执行域或由调用方独占
     * @param action 在玩家实体域启动的动作，会话只观察其返回阶段，不接管共享工作
     */
    public FoliaMenuButton(ItemStack icon, Function<FoliaMenuClick, CompletionStage<Void>> action) {
        this(snapshot(icon), adapt(action), Kind.ACTION);
    }

    /** 保存当前执行域内的独立图标，后续变换保留原动作的所有权约定。 */
    private static byte[] snapshot(ItemStack icon) {
        Objects.requireNonNull(icon, "菜单图标不能为空。");
        if (icon.isEmpty()) {
            throw new IllegalArgumentException("菜单图标必须是非空物品。");
        }
        return icon.serializeAsBytes().clone();
    }

    /**
     * 创建静态图标。
     *
     * @param icon 独立的非空图标
     */
    public FoliaMenuButton(ItemStack icon) {
        this(snapshot(icon), (click, viewer) -> CompletableFuture.completedFuture(null), Kind.STATIC);
    }

    /**
     * 在玩家实体域创建带标题的原版图标，供导航和提示共用。
     *
     * @param material 图标材料
     * @param name 玩家可见的名称
     * @return 可继续绑定动作的静态按钮
     * @throws IllegalStateException 无法写入图标名称
     */
    public static FoliaMenuButton named(Material material, Component name) {
        return named(material, name, List.of());
    }

    /**
     * 为新图标一次写入名称与说明，避免先序列化再为添加提示而还原物品。
     *
     * @param material 图标材料
     * @param name 玩家可见的名称
     * @param lore 按显示顺序排列的说明
     * @return 保存独立图标的静态按钮
     * @throws IllegalStateException 无法写入图标信息
     */
    public static FoliaMenuButton named(Material material, Component name, List<? extends Component> lore) {
        var icon = ItemStack.of(material);
        if (!icon.editMeta(meta -> {
            meta.itemName(name);
            if (!lore.isEmpty()) {
                meta.lore(lore);
            }
        })) {
            throw new IllegalStateException("无法写入菜单图标信息：" + material);
        }
        return new FoliaMenuButton(icon);
    }

    /**
     * 在玩家实体域创建数字图标。物品始终只有一件，图标名称和说明应包含无资源包时也能读懂的数值。
     *
     * @param texture 通过 {@code @FoliaMenuIcons(numbered = ...)} 声明的原始贴图
     * @param fallback 未加载资源包时显示的原版材料
     * @param textured 当前连接是否可使用本次构建的资源包
     * @param value 要显示的整数，范围为 0 至 999
     * @param name 两种显示方式共用的名称
     * @param lore 两种显示方式共用的说明
     * @return 可继续绑定动作的独立按钮
     * @throws IllegalArgumentException 数值超过三个十进制位或为负数
     * @throws IllegalStateException 无法写入图标信息
     */
    public static FoliaMenuButton numbered(NamespacedKey texture, Material fallback, boolean textured, int value,
                                            Component name, List<? extends Component> lore) {
        if (value < 0 || value > 999) {
            throw new IllegalArgumentException("菜单图标数字必须在 0 到 999 之间：" + value);
        }
        var icon = ItemStack.of(textured ? Material.PAPER : fallback);
        if (!icon.editMeta(meta -> {
            if (textured) {
                meta.setItemModel(FoliaItemModelUtils.menuNumber(texture));
                var data = meta.getCustomModelDataComponent();
                // 从右到左排列。负数只隐藏空高位，个位与中间的零仍是正常字形。
                data.setFloats(List.of((float) (value % 10), value < 10 ? -1f : value / 10 % 10,
                        value < 100 ? -1f : value / 100));
                meta.setCustomModelDataComponent(data);
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            meta.itemName(name);
            meta.lore(lore);
        })) {
            throw new IllegalStateException("无法写入菜单数字图标：" + texture);
        }
        return new FoliaMenuButton(icon);
    }

    /**
     * 保留物品自身的名称和说明，只在菜单图标副本末尾追加操作提示。
     *
     * @param item 当前执行域可读的原物品
     * @param hints 按显示顺序追加的说明
     * @return 保存独立图标的静态按钮
     * @throws IllegalStateException 无法写入物品说明
     */
    public static FoliaMenuButton described(ItemStack item, Component... hints) {
        var icon = item.clone();
        if (!icon.editMeta(meta -> {
            var original = meta.lore();
            var lines = new ArrayList<Component>();
            if (original != null) {
                lines.addAll(original);
            }
            lines.addAll(List.of(hints));
            meta.lore(lines);
        })) {
            throw new IllegalStateException("无法为菜单图标追加说明。");
        }
        return new FoliaMenuButton(icon);
    }

    /**
     * 为原图标绑定新行为，复用内部不可变字节快照，避免重复序列化。
     * @param action 新的完整异步动作
     * @return 保存独立图标的新按钮
     */
    public FoliaMenuButton withAction(Function<FoliaMenuClick, CompletionStage<Void>> action) {
        return new FoliaMenuButton(icon, adapt(action), Kind.ACTION);
    }

    /**
     * 在已复核权限、布局与会话的实体回调中同步操作当前玩家。玩家只在回调期间借用，不能缓存或传给异步链。
     *
     * @param action 点击信息与本次借用的玩家
     * @return 绑定同步实体动作的按钮
     */
    public FoliaMenuButton withPlayerAction(BiConsumer<FoliaMenuClick, Player> action) {
        Objects.requireNonNull(action, "菜单实体动作不能为空。");
        return withPlayerStage((click, player) -> {
            action.accept(click, player);
            return CompletableFuture.completedFuture(null);
        });
    }

    /**
     * 在实体域复核实时状态后启动异步动作，例如读取玩家权限后切换子菜单。
     * 玩家仅在调用期间借用，后续阶段只使用点击中的身份快照。会话仅观察返回阶段。
     *
     * @param action 借用当前玩家并返回实际工作阶段的动作
     * @return 绑定新动作的按钮
     */
    public FoliaMenuButton withPlayerStage(BiFunction<FoliaMenuClick, Player, CompletionStage<Void>> action) {
        return new FoliaMenuButton(icon, Objects.requireNonNull(action, "菜单实体动作不能为空。"), Kind.ACTION);
    }

    /**
     * 允许当前普通动作在只读菜单上栏接收 Shift 左右键，物品仍不可移动。
     * 更换图标保留此声明，重新绑定动作后须单独开启。
     *
     * @return 保留图标和当前动作的按钮
     * @throws IllegalStateException 按钮是静态图标或绑定了会话持有的动作
     */
    public FoliaMenuButton withShiftClicks() {
        if (kind == Kind.SHIFT_ACTION) {
            return this;
        }
        if (kind != Kind.ACTION) {
            throw new IllegalStateException("只有已绑定普通动作的菜单按钮才能接收 Shift 点击。");
        }
        return new FoliaMenuButton(icon, action, Kind.SHIFT_ACTION);
    }

    /**
     * 将本次点击的工作交给会话管理。替换、关闭或离线时撤回尚未完成的工作。
     * 多人共享的操作应使用 {@link #withAction(Function)}。
     *
     * @param action 每次点击创建独立操作并交付实际取消句柄
     * @return 保留当前图标的新按钮
     */
    public FoliaMenuButton withOwnedAction(Function<FoliaMenuClick, CompletionStage<Void>> action) {
        return new FoliaMenuButton(icon, adapt(action), Kind.OWNED_ACTION);
    }

    /** 普通异步动作只获得不可变点击信息，不能借用实体。 */
    private static BiFunction<FoliaMenuClick, Player, CompletionStage<Void>> adapt(
            Function<FoliaMenuClick, CompletionStage<Void>> action) {
        Objects.requireNonNull(action, "菜单按钮动作不能为空。");
        return (click, player) -> action.apply(click);
    }

    /** 字节数组仅来自本类从未暴露的只读快照，允许多个不可变按钮共享。 */
    private FoliaMenuButton(byte[] icon, BiFunction<FoliaMenuClick, Player, CompletionStage<Void>> action,
                            Kind kind) {
        this.icon = icon;
        this.kind = kind;
        this.action = action;
    }

    /**
     * 在玩家 Entity 域修改独立图标副本，例如名称、描述或材质，保留原行为。
     * @param transform 只操作传入副本的转换函数
     * @return 转换后的新按钮
     */
    public FoliaMenuButton withIcon(UnaryOperator<ItemStack> transform) {
        return new FoliaMenuButton(snapshot(transform.apply(createIcon())), action, kind);
    }

    /** @return 是否显式绑定了操作，静态提示和装饰无需显示选择框 */
    boolean hasAction() {
        return kind != Kind.STATIC;
    }

    /** @return 当前动作是否显式接收 Shift 左右键 */
    boolean acceptsShiftClicks() {
        return kind == Kind.SHIFT_ACTION;
    }

    /** 显示相同且都可操作时只替换服务端回调，切换为静态图标或重新启用时须同步高亮。 */
    boolean sameIcon(@Nullable FoliaMenuButton previous) {
        return previous != null && hasAction() == previous.hasAction() && Arrays.equals(icon, previous.icon);
    }

    /** @return 只属于本次渲染的新图标 */
    ItemStack createIcon() {
        return ItemStack.deserializeBytes(icon.clone());
    }

    /**
     * @param click 已校验的按钮操作
     * @param player 已复核当前会话的在线玩家，仅在本次调用期间借用
     * @param work 当前窗口的工作范围，接收动作内部关闭窗口后才返回的句柄
     * @return 会话结束时可独立撤回的观察结果
     */
    CompletionStage<Void> execute(FoliaMenuClick click, Player player, StageScope work) {
        var stage = Objects.requireNonNull(action.apply(click, player), "菜单动作必须返回完成阶段。");
        if (kind == Kind.OWNED_ACTION) {
            stage = work.track(stage);
        }
        return work.track(ScopedStage.observe(stage));
    }

    /**
     * 区分静态图标、普通动作、允许 Shift 的普通动作与会话持有的动作。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.14.0
     */
    private enum Kind {
        STATIC, ACTION, SHIFT_ACTION, OWNED_ACTION
    }
}
