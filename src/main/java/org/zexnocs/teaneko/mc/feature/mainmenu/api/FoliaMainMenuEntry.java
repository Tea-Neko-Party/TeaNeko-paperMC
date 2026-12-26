package org.zexnocs.teaneko.mc.feature.mainmenu.api;

import org.bukkit.Material;
import org.springframework.stereotype.Component;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明玩家或管理员菜单入口，并将所属类型注册为 Spring 组件。简单入口填写指令，交互入口实现
 * {@link IFoliaMainMenuAction}。单册实现 {@link IFoliaGuide}，多册实现 {@link IFoliaGuideCollection}。
 * 仅玩家入口会加入公共教程目录。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Component
public @interface FoliaMainMenuEntry {
    /** @return 跨模块唯一的入口标识 */
    String id();

    /**
     * @return 是否仅注册到管理员菜单。所在菜单与功能权限分别校验。
     * @since MC-1.3.0
     */
    boolean adminOnly() default false;

    /** @return 在所属菜单内从左上角按行计数的槽位，范围为 0 至 44，最后一行留给导航 */
    int slot();

    /** @return 入口的物品图标 */
    Material icon();

    /** @return 图标名称及教程书名 */
    String title();

    /** @return 逐行显示的说明，操作提示由菜单自动追加 */
    String[] description();

    /** @return 同时保护功能和教程的权限，留空表示无额外限制 */
    String permission() default "";

    /** @return 以玩家身份执行的本插件指令，不带斜杠，可含固定参数 */
    String command() default "";

    /** @return 左键操作提示，纯教程入口自动使用阅读提示 */
    String actionLabel() default "i18n:menu-navigation:menu.teaneko.default_action";
}
