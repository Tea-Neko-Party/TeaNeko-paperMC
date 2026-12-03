package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.inventory.ItemStack;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * 保存按钮图标的独立序列化快照与扩展动作。动作闭包只应持有服务和不可变业务数据。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaMenuButton {
    private final byte[] icon;
    private final Function<FoliaMenuClick, CompletionStage<Void>> action;

    /**
     * @param icon 图标，调用期间必须属于当前执行域或由调用方独占
     * @param action 在玩家实体域启动的动作，其返回阶段应覆盖全部业务操作
     */
    public FoliaMenuButton(ItemStack icon, Function<FoliaMenuClick, CompletionStage<Void>> action) {
        Objects.requireNonNull(icon, "菜单图标不能为空。");
        if (icon.isEmpty()) {
            throw new IllegalArgumentException("菜单图标必须是非空物品。");
        }
        this.icon = icon.serializeAsBytes().clone();
        this.action = Objects.requireNonNull(action, "菜单按钮动作不能为空。");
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
        return new FoliaMenuButton(icon, action);
    }

    /** 字节数组仅来自本类从未暴露的只读快照，允许多个不可变按钮共享。 */
    private FoliaMenuButton(byte[] icon, Function<FoliaMenuClick, CompletionStage<Void>> action) {
        this.icon = icon;
        this.action = Objects.requireNonNull(action, "菜单按钮动作不能为空。");
    }

    /**
     * 在玩家 Entity 域修改独立图标副本，例如名称、描述或材质，保留原行为。
     * @param transform 只操作传入副本的转换函数
     * @return 转换后的新按钮
     */
    public FoliaMenuButton withIcon(UnaryOperator<ItemStack> transform) {
        return new FoliaMenuButton(transform.apply(createIcon()), action);
    }

    /** @return 只属于本次渲染的新图标 */
    ItemStack createIcon() {
        return ItemStack.deserializeBytes(icon.clone());
    }

    /**
     * @param click 已校验的按钮操作
     * @return 扩展动作的完成阶段
     */
    CompletionStage<Void> execute(FoliaMenuClick click) {
        return Objects.requireNonNull(action.apply(click), "菜单动作必须返回完成阶段。");
    }
}
