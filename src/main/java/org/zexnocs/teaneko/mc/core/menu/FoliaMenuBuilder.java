package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * 在玩家 Entity 域定制箱子菜单的短期构建器，不共享或长期保存此对象。
 * 模板只提供外观，扩展通过槽位绑定行为；构建后得到独立不可变定义。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaMenuBuilder {
    private Component title;
    private int rows;
    private final Map<Integer, FoliaMenuButton> buttons;

    /** @param source 要定制的不可变菜单 */
    public FoliaMenuBuilder(FoliaMenu source) {
        title = source.title();
        rows = source.rows();
        buttons = new HashMap<>(source.buttons());
    }

    /**
     * @param title 新标题
     * @return 当前构建器
     */
    public FoliaMenuBuilder title(Component title) {
        this.title = Objects.requireNonNull(title, "菜单标题不能为空。");
        return this;
    }

    /**
     * @param rows 一至六行，缩小时须移除越界按钮
     * @return 当前构建器
     */
    public FoliaMenuBuilder rows(int rows) {
        this.rows = rows;
        return this;
    }

    /**
     * @param slot 槽位
     * @param button 新按钮
     * @return 当前构建器
     */
    public FoliaMenuBuilder button(int slot, FoliaMenuButton button) {
        buttons.put(slot, Objects.requireNonNull(button, "菜单按钮不能为空。"));
        return this;
    }

    /**
     * @param slot 要清空的槽位
     * @return 当前构建器
     */
    public FoliaMenuBuilder remove(int slot) {
        buttons.remove(slot);
        return this;
    }

    /**
     * 为模板已有按钮绑定行为，缺失图标时明确报告，便于发现模板与代码不一致。
     * @param slot 已存在的按钮槽位
     * @param action 返回完整异步阶段的动作
     * @return 当前构建器
     * @throws IllegalArgumentException 模板不存在此槽位按钮时抛出
     */
    public FoliaMenuBuilder action(int slot, Function<FoliaMenuClick, CompletionStage<Void>> action) {
        FoliaMenuButton button = buttons.get(slot);
        if (button == null) {
            throw new IllegalArgumentException("无法绑定行为，模板缺少按钮槽位：" + slot);
        }
        buttons.put(slot, button.withAction(action));
        return this;
    }

    /**
     * 修改独立图标，同时保留其行为。
     * @param slot 已存在的按钮槽位
     * @param transform 图标转换函数
     * @return 当前构建器
     * @throws IllegalArgumentException 模板不存在此槽位按钮时抛出
     */
    public FoliaMenuBuilder icon(int slot, UnaryOperator<ItemStack> transform) {
        FoliaMenuButton button = buttons.get(slot);
        if (button == null) {
            throw new IllegalArgumentException("无法修改图标，模板缺少按钮槽位：" + slot);
        }
        buttons.put(slot, button.withIcon(transform));
        return this;
    }

    /** @return 校验后的独立菜单定义 */
    public FoliaMenu build() {
        return new FoliaMenu(title, rows, buttons);
    }
}
