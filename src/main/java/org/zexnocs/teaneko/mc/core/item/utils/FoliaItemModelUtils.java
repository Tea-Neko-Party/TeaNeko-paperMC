package org.zexnocs.teaneko.mc.core.item.utils;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;

/**
 * 统一资源包构建与运行时使用的模型标识和配套资源包摘要。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
public final class FoliaItemModelUtils {
    private FoliaItemModelUtils() {
    }

    /**
     * 菜单和世界展示在初始化时读取同一份构建摘要，打开窗口与绘制期间不再访问文件。
     *
     * @return 插件配套资源包的 SHA-1
     * @throws IllegalStateException 插件未携带有效的资源包摘要
     * @throws UncheckedIOException 无法读取摘要
     */
    public static String readPackDigest() {
        try (var source = FoliaItemModelUtils.class.getResourceAsStream("/teaneko-render.sha1")) {
            if (source == null) {
                throw new IllegalStateException("插件缺少资源包摘要，请重新构建插件和资源包。");
            }
            var digest = new String(source.readAllBytes(), StandardCharsets.US_ASCII).strip();
            if (!digest.matches("[0-9a-f]{40}")) {
                throw new IllegalStateException("插件携带的资源包摘要无效。");
            }
            return digest;
        } catch (IOException failure) {
            throw new UncheckedIOException("无法读取插件中的资源包摘要。", failure);
        }
    }

    /**
     * @param type 物品定义的实际类型或构建期间扫描到的候选类型
     * @return 直接声明的模型，未标注时返回空值
     * @throws IllegalArgumentException 标注在非具体物品定义上或标识无效
     */
    public static @Nullable NamespacedKey declaredBy(Class<?> type) {
        var annotation = type.getDeclaredAnnotation(FoliaItemModel.class);
        return annotation == null ? null : itemModel(type, annotation);
    }

    /**
     * @param type 物品定义所在的具体类型
     * @param annotation 已经解析的声明，供注册表同时收集模型和分类
     * @return 完整的资源包模型标识
     * @throws IllegalArgumentException 类型、分类或模型标识无效
     */
    public static NamespacedKey itemModel(Class<?> type, FoliaItemModel annotation) {
        if (!IFoliaItemDefinition.class.isAssignableFrom(type) || Modifier.isAbstract(type.getModifiers())) {
            throw new IllegalArgumentException("@FoliaItemModel 只能标注在物品定义实现类上：" + type.getName());
        }
        validateCategory(annotation.category(), type.getName());
        if (!annotation.recipeCategory().isEmpty()) {
            validateCategory(annotation.recipeCategory(), type.getName());
        }
        if (annotation.stages() < 0 || (annotation.stages() == 0) != annotation.stageTemplate().isEmpty()) {
            throw new IllegalArgumentException("阶段模型需要同时声明正数阶段数量和模板标识：" + type.getName());
        }
        return parse(annotation.value(), type.getName());
    }

    /**
     * 构建校验与运行时展示使用相同的编号规则。
     *
     * @param base 已声明的主模型或变体
     * @param stage 从零开始的阶段序号
     * @return 对应同名目录内编号贴图的独立模型标识
     */
    public static NamespacedKey stage(NamespacedKey base, int stage) {
        return new NamespacedKey(base.namespace(), base.value() + "/" + stage);
    }

    /**
     * 通过两个目录之间的相对路径派生独立形态，生成资源与运行时选择使用相同的键。
     *
     * @param base 已登记的形态
     * @param source 来源目录
     * @param target 目标目录
     * @return 保留相对路径的派生形态
     * @throws IllegalArgumentException 形态不在来源目录内
     */
    public static NamespacedKey derived(NamespacedKey base, NamespacedKey source, NamespacedKey target) {
        String prefix = source.value() + "/";
        if (!base.namespace().equals(source.namespace()) || !base.value().startsWith(prefix)) {
            throw new IllegalArgumentException("形态不在派生来源目录：" + base + "，来源 " + source);
        }
        return new NamespacedKey(target.namespace(), target.value() + "/" + base.value().substring(prefix.length()));
    }

    /**
     * 菜单模型和田间模型使用不同的入口，共用一份原始贴图。
     *
     * @param source 原始贴图标识
     * @param focus 是否需要焦点叠层
     * @return 构建和运行时共用的菜单物品模型标识
     */
    public static NamespacedKey menuIcon(NamespacedKey source, boolean focus) {
        return new NamespacedKey(source.namespace(), "menu/" + source.value() + (focus ? "/focus" : "/flat"));
    }

    /**
     * @param source 数字图标使用的原始贴图
     * @return 构建与菜单共用的数字叠加模型标识，与普通和焦点图标分开
     */
    public static NamespacedKey menuNumber(NamespacedKey source) {
        return new NamespacedKey(source.namespace(), "menu/" + source.value() + "/number");
    }

    /**
     * @param type 分类声明所在的具体类型
     * @param category 扫描到的分类外观
     * @return 经过校验的分类图标模型，仅使用原版物品时返回空值
     * @throws IllegalArgumentException 分类类型、分类标识或模型路径无效
     */
    public static @Nullable NamespacedKey categoryModel(Class<?> type, FoliaItemCategory category) {
        if (Modifier.isAbstract(type.getModifiers())
                || type.isMemberClass() && !Modifier.isStatic(type.getModifiers())) {
            throw new IllegalArgumentException("物品分类必须声明在独立的具体类上：" + type.getName());
        }
        validateCategory(category.value(), type.getName());
        return category.model().isEmpty() ? null : parse(category.model(), type.getName());
    }

    /** 空白标识或首尾空白会导致物品与分类外观无法准确匹配。 */
    private static void validateCategory(String category, String source) {
        if (category.isBlank() || !category.equals(category.strip())) {
            throw new IllegalArgumentException("物品分类不能为空或包含首尾空白，来源 " + source);
        }
    }

    /**
     * @param value 包含显式命名空间的模型标识
     * @param source 声明类型或贴图路径，用于定位错误
     * @return 保留原始命名空间和完整路径的模型标识
     * @throws IllegalArgumentException 标识不规范或路径包含空段、当前目录或上级目录
     */
    public static NamespacedKey parse(String value, String source) {
        NamespacedKey key = NamespacedKey.fromString(value);
        if (key == null || !key.asString().equals(value)) {
            throw new IllegalArgumentException("物品模型必须使用完整的命名空间:路径：" + value + "，来源 " + source);
        }
        for (String segment : value.split("[:/]", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("物品模型路径无效：" + value + "，来源 " + source);
            }
        }
        return key;
    }
}
