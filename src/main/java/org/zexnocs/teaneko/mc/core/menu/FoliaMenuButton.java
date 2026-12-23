package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * 保存按钮图标的独立序列化快照与扩展动作。动作闭包只应持有服务和不可变业务数据。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaMenuButton {
    private final byte[] icon;
    private final Function<FoliaMenuClick, CompletionStage<Void>> action;
    private final boolean owned;

    /**
     * @param icon 图标，调用期间必须属于当前执行域或由调用方独占
     * @param action 在玩家实体域启动的动作，会话只观察其返回阶段，不接管共享工作
     */
    public FoliaMenuButton(ItemStack icon, Function<FoliaMenuClick, CompletionStage<Void>> action) {
        this(snapshot(icon), action, false);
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
        this(icon, ignored -> CompletableFuture.completedFuture(null));
    }

    /**
     * 为原图标绑定新行为，复用内部不可变字节快照，避免重复序列化。
     * @param action 新的完整异步动作
     * @return 保存独立图标的新按钮
     */
    public FoliaMenuButton withAction(Function<FoliaMenuClick, CompletionStage<Void>> action) {
        return new FoliaMenuButton(icon, action, false);
    }

    /**
     * 将本次点击的工作交给会话管理。替换、关闭或离线时撤回尚未完成的工作。
     * 多人共享的操作应使用 {@link #withAction(Function)}。
     *
     * @param action 每次点击创建独立操作并交付实际取消句柄
     * @return 保留当前图标的新按钮
     */
    public FoliaMenuButton withOwnedAction(Function<FoliaMenuClick, CompletionStage<Void>> action) {
        return new FoliaMenuButton(icon, action, true);
    }

    /** 字节数组仅来自本类从未暴露的只读快照，允许多个不可变按钮共享。 */
    private FoliaMenuButton(byte[] icon, Function<FoliaMenuClick, CompletionStage<Void>> action, boolean owned) {
        this.icon = icon;
        this.owned = owned;
        this.action = Objects.requireNonNull(action, "菜单按钮动作不能为空。");
    }

    /**
     * 在玩家 Entity 域修改独立图标副本，例如名称、描述或材质，保留原行为。
     * @param transform 只操作传入副本的转换函数
     * @return 转换后的新按钮
     */
    public FoliaMenuButton withIcon(UnaryOperator<ItemStack> transform) {
        return new FoliaMenuButton(snapshot(transform.apply(createIcon())), action, owned);
    }

    /** @return 只属于本次渲染的新图标 */
    ItemStack createIcon() {
        return ItemStack.deserializeBytes(icon.clone());
    }

    /**
     * @param click 已校验的按钮操作
     * @param work 当前窗口的工作范围，接收动作内部关闭窗口后才返回的句柄
     * @return 会话结束时可独立撤回的观察结果
     */
    CompletionStage<Void> execute(FoliaMenuClick click, StageScope work) {
        var stage = Objects.requireNonNull(action.apply(click), "菜单动作必须返回完成阶段。");
        if (owned) {
            stage = work.track(stage);
        }
        return work.track(ScopedStage.observe(stage));
    }
}
