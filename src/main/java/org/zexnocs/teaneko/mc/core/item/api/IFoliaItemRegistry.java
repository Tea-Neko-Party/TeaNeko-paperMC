package org.zexnocs.teaneko.mc.core.item.api;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.initializer.api.IFoliaInitializerDependency;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 向方块、内容模块和加工规则提供物品创建与身份查询。注册、初始化和关闭由平台统一负责。
 * 库存中的物品只能在所属实体或区域执行域内借用，注册表不持有传入的物品。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.11.0
 */
public interface IFoliaItemRegistry extends IFoliaInitializerDependency {
    /**
     * 创建指定数量的物品。创建后由调用方在相应实体或区域线程中放入库存。
     *
     * @param key 已注册的物品标识
     * @param amount 物品数量，范围为一至该物品的堆叠上限
     * @return 带身份和版本的独立物品
     * @throws IllegalArgumentException 标识未注册或数量超出堆叠范围时抛出
     * @throws IllegalStateException 服务未就绪、工厂改变了材料或无法写入模型和持久身份
     */
    ItemStack create(NamespacedKey key, int amount);

    /**
     * 判断物品是否携带任一平台身份字段。未知标识和损坏数据同样返回真，供普通材料匹配排除。
     *
     * @param stack 当前执行域借用的物品，空槽允许为 null
     * @return 是否携带平台身份字段
     * @throws IllegalStateException 服务尚未就绪或已经关闭时抛出
     */
    boolean hasIdentity(@Nullable ItemStack stack);

    /**
     * 解析并校验物品身份。版本和材料必须符合当前定义；显示名称与外观不参与判定。
     *
     * @param stack 当前执行域借用的物品，空槽允许为 null
     * @return 当前已注册身份，普通物品为空
     * @throws IllegalArgumentException 标记损坏、身份未知、版本或材料不匹配时抛出
     * @throws IllegalStateException 服务尚未就绪或已经关闭时抛出
     */
    Optional<NamespacedKey> keyOf(@Nullable ItemStack stack);

    /**
     * 只读查询当前物品各变体共用的菜单回退模型。业务身份校验仍由 {@link #keyOf(ItemStack)} 负责。
     *
     * @param stack 当前执行域借用的物品
     * @return 原版模型键，未声明、没有注册身份或标记损坏时为空
     * @throws IllegalStateException 物品服务尚未就绪或已经关闭
     * @since MC-1.8.0
     */
    default Optional<NamespacedKey> menuFallback(ItemStack stack) {
        return Optional.empty();
    }

    /** @return 已注册物品标识的不可变快照 */
    Set<NamespacedKey> keys();

    /**
     * @return 带有 {@link FoliaItemModel} 的已注册物品标识及其分类。快照只读，共用模型的物品分别保留。
     * @throws IllegalStateException 服务尚未就绪或已经关闭
     */
    Map<NamespacedKey, String> modelCategories();

    /**
     * @return 显式声明了 {@link FoliaItemModel#recipeCategory()} 的已注册物品及其图鉴分类，只读快照
     * @throws IllegalStateException 服务尚未就绪或已经关闭
     * @since MC-1.8.0
     */
    Map<NamespacedKey, String> recipeCategories();

    /**
     * @return 与公开图鉴分类一起发布的纯文本名称，只含公开物品；未自定义名称时使用物品键
     * @throws IllegalStateException 服务尚未就绪或已经关闭
     * @since MC-1.9.0
     */
    Map<NamespacedKey, String> recipeNames();

    /**
     * @return 同一公开目录的展示信息。只在声明编译时读取，不创建物品，不提供库存组件。
     * @since MC-1.11.0
     */
    Map<NamespacedKey, RecipeIcon> recipeIcons();

    /**
     * 从注册定义取得的公开图标。名称和模型只用于展示，不作为实物身份判断条件。
     *
     * @param version 登记定义的格式版本
     * @param material 实际载体
     * @param name 纯文本名称
     * @param model 登记的物品主模型
     * @param fallback 未加载资源时可采用的原版模型
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record RecipeIcon(int version, NamespacedKey material, String name, @Nullable NamespacedKey model,
                      @Nullable NamespacedKey fallback) {
    }

    /**
     * @param key 需要查询的物品标识
     * @return 当前注册定义的数据格式版本
     * @throws IllegalArgumentException 标识未注册时抛出
     */
    int definitionVersion(NamespacedKey key);
}
