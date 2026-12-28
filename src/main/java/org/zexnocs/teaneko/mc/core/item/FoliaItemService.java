package org.zexnocs.teaneko.mc.core.item;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.support.AopUtils;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.item.interfaces.IFoliaItemDeclarations;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;

import java.util.*;

/**
 * 注册扩展物品并创建带持久身份的独立实例。初始化时解析模型声明，库存物品由调用方持有。
 * 初始化顺序位于内容目录之后、消费物品声明的方块和配方服务之前。
 * 查询和创建使用调用开始时取得的完整快照；关闭拒绝后续调用，已取得快照的操作可以完成。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.11.0
 */
@TeaNekoInitializer(priority = 700, dependsOn = IFoliaItemDeclarations.class)
public final class FoliaItemService implements ITeaNekoInitializer, IFoliaItemRegistry {
    private final IFoliaItemDeclarations declarations;
    private final RegistrationSlot<Registry> registry = new RegistrationSlot<>("物品服务");

    /**
     * @param declarations 初始化时读取的物品定义来源
     */
    public FoliaItemService(IFoliaItemDeclarations declarations) {
        this.declarations = declarations;
    }

    /**
     * 校验全部定义并原子发布注册表。身份字段保存于插件命名空间的 item/type 和 item/version。
     *
     * @param plugin 当前插件
     * @throws IllegalArgumentException 物品模型声明无效
     * @throws IllegalStateException 服务已启动，或某个物品重复声明、材料无效、版本无效时抛出
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        registry.register(() -> collectItems(plugin));
    }

    /** @return 已按样品验证身份字段、版本和材料的完整注册表 */
    private Registry collectItems(JavaPlugin plugin) {
        var identityKey = new NamespacedKey(plugin, "item/type");
        var versionKey = new NamespacedKey(plugin, "item/version");
        Map<NamespacedKey, RegisteredItem> items = new HashMap<>();
        Map<NamespacedKey, String> modelCategories = new HashMap<>();
        Map<NamespacedKey, String> recipeCategories = new HashMap<>();
        Map<NamespacedKey, String> recipeNames = new HashMap<>();
        for (IFoliaItemDefinition definition : declarations.itemDefinitions()) {
            NamespacedKey key = Objects.requireNonNull(definition.key(), "物品标识不能为空。");
            int version = definition.version();
            if (version < 1) {
                throw new IllegalStateException("物品数据版本必须为正数：" + key);
            }
            ItemStack sample = Objects.requireNonNull(definition.createStack(), "物品工厂不能返回空值：" + key);
            if (sample.isEmpty() || !sample.getType().isItem()) {
                throw new IllegalStateException("物品工厂必须返回可存放的物品：" + key);
            }
            var data = sample.getPersistentDataContainer();
            if (data.has(identityKey) || data.has(versionKey)) {
                throw new IllegalStateException("物品定义使用了平台保留的身份字段：" + key);
            }
            var type = AopUtils.getTargetClass(definition);
            var annotation = type.getDeclaredAnnotation(FoliaItemModel.class);
            NamespacedKey model = null;
            NamespacedKey menuFallback = null;
            if (annotation != null) {
                model = FoliaItemModelUtils.itemModel(type, annotation);
                var fallback = annotation.menuFallback();
                if (fallback != Material.AIR) {
                    if (!fallback.isItem() || fallback.isAir()) {
                        throw new IllegalArgumentException("菜单回退模型必须是原版物品：" + key + "，声明为 " + fallback);
                    }
                    menuFallback = fallback.getKey();
                }
                modelCategories.put(key, annotation.category());
                if (!annotation.recipeCategory().isEmpty()) {
                    recipeCategories.put(key, annotation.recipeCategory());
                    var meta = sample.getItemMeta();
                    var name = meta.customName();
                    if (name == null) {
                        name = meta.itemName();
                    }
                    recipeNames.put(key, name == null ? key.asString()
                            : PlainTextComponentSerializer.plainText().serialize(name));
                }
            }
            var item = new RegisteredItem(version, sample.getType(), definition, model, menuFallback,
                    ScopedValue.newInstance());
            if (items.putIfAbsent(key, item) != null) {
                throw new IllegalStateException("物品标识重复声明：" + key);
            }
        }
        return new Registry(identityKey, versionKey, Map.copyOf(items), Map.copyOf(modelCategories),
                Map.copyOf(recipeCategories), Map.copyOf(recipeNames));
    }

    /** {@inheritDoc} */
    @Override
    public ItemStack create(NamespacedKey key, int amount) {
        Registry current = registry.requireReady();
        RegisteredItem item = current.items().get(key);
        if (item == null) {
            throw new IllegalArgumentException("物品尚未注册：" + key);
        }
        if (amount < 1) {
            throw new IllegalArgumentException("物品数量必须为正数。");
        }
        if (item.creating().isBound()) {
            throw new IllegalStateException("物品工厂循环创建同一物品：" + key);
        }
        ItemStack produced = ScopedValue.where(item.creating(), true).call(item.definition()::createStack);
        ItemStack stack = Objects.requireNonNull(produced, "物品工厂不能返回空值：" + key).clone();
        if (stack.isEmpty() || stack.getType() != item.material()) {
            throw new IllegalStateException("物品工厂返回值与初始化时的材料不一致：" + key);
        }
        if (amount > stack.getMaxStackSize()) {
            throw new IllegalArgumentException("物品数量超过堆叠上限：" + key);
        }
        stack.setAmount(amount);
        NamespacedKey model = item.model();
        if (model != null && !stack.editMeta(meta -> meta.setItemModel(model))) {
            throw new IllegalStateException("无法为物品 " + key + " 设置模型：" + model);
        }
        boolean stamped = stack.editPersistentDataContainer(data -> {
            data.set(current.identityKey(), PersistentDataType.STRING, key.asString());
            data.set(current.versionKey(), PersistentDataType.INTEGER, item.version());
        });
        if (!stamped) {
            throw new IllegalStateException("无法为物品写入持久身份：" + key);
        }
        return stack;
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasIdentity(@Nullable ItemStack stack) {
        Registry current = registry.requireReady();
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        var data = stack.getPersistentDataContainer();
        return data.has(current.identityKey()) || data.has(current.versionKey());
    }

    /** {@inheritDoc} */
    @Override
    public Optional<NamespacedKey> keyOf(@Nullable ItemStack stack) {
        return keyOf(registry.requireReady(), stack);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<NamespacedKey> menuFallback(ItemStack stack) {
        Registry current = registry.requireReady();
        try {
            return keyOf(current, stack).map(key -> current.items().get(key).menuFallback());
        } catch (IllegalArgumentException damagedIdentity) {
            // 损坏物品仍可显示，由菜单沿用通用外观。
            return Optional.empty();
        }
    }

    /**
     * @param current 解析身份和查询模型共用的注册快照
     * @param stack 当前执行域借用的物品
     * @return 已校验版本和材料的物品标识，普通物品为空
     * @throws IllegalArgumentException 身份字段损坏或与当前注册定义不匹配
     */
    private static Optional<NamespacedKey> keyOf(Registry current, @Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        var data = stack.getPersistentDataContainer();
        if (!data.has(current.identityKey()) && !data.has(current.versionKey())) {
            return Optional.empty();
        }
        String encoded;
        Integer version;
        try {
            encoded = data.get(current.identityKey(), PersistentDataType.STRING);
            version = data.get(current.versionKey(), PersistentDataType.INTEGER);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("物品身份字段的持久化类型无效。", exception);
        }
        NamespacedKey key = encoded == null ? null : NamespacedKey.fromString(encoded);
        if (key == null || !key.asString().equals(encoded) || version == null || version < 1) {
            throw new IllegalArgumentException("物品身份或数据版本标记不完整。");
        }
        RegisteredItem item = current.items().get(key);
        if (item == null) {
            throw new IllegalArgumentException("物品身份尚未注册：" + key);
        }
        if (version != item.version()) {
            throw new IllegalArgumentException("物品数据版本与当前定义不匹配：" + key + "，版本 " + version);
        }
        if (stack.getType() != item.material()) {
            throw new IllegalArgumentException("物品材料与当前定义不匹配：" + key);
        }
        return Optional.of(key);
    }

    /** {@inheritDoc} */
    @Override
    public Set<NamespacedKey> keys() {
        return registry.requireReady().items().keySet();
    }

    /** {@inheritDoc} */
    @Override
    public Map<NamespacedKey, String> modelCategories() {
        return registry.requireReady().modelCategories();
    }

    /** {@inheritDoc} */
    @Override
    public Map<NamespacedKey, String> recipeCategories() {
        return registry.requireReady().recipeCategories();
    }

    /** {@inheritDoc} */
    @Override
    public Map<NamespacedKey, String> recipeNames() {
        return registry.requireReady().recipeNames();
    }

    /** 只投影与公开分类共同编译的名称，隐藏物品及其模型均不进入配方字典。 */
    @Override
    public Map<NamespacedKey, RecipeIcon> recipeIcons() {
        var current = registry.requireReady();
        var icons = new HashMap<NamespacedKey, RecipeIcon>();
        current.recipeNames().forEach((key, name) -> {
            var item = current.items().get(key);
            icons.put(key, new RecipeIcon(item.version(), item.material().getKey(),
                    name.isBlank() ? key.asString() : name, item.model(), item.menuFallback()));
        });
        return Map.copyOf(icons);
    }

    /** {@inheritDoc} */
    @Override
    public int definitionVersion(NamespacedKey key) {
        RegisteredItem item = registry.requireReady().items().get(key);
        if (item == null) {
            throw new IllegalArgumentException("物品尚未注册：" + key);
        }
        return item.version();
    }

    /** 清空发布的注册表，之后的创建和身份查询均明确报告未就绪。 */
    @Override
    public void close() {
        registry.close();
    }

    /**
     * 按物品身份保存主模型和可选菜单回退。每个物品在自己的调用分支标记工厂执行，允许其他区域并发创建。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.0.0
     * @version MC-1.8.0
     */
    private record RegisteredItem(int version, Material material, IFoliaItemDefinition definition,
                                  @Nullable NamespacedKey model, @Nullable NamespacedKey menuFallback,
                                  ScopedValue<Boolean> creating) {
    }

    /**
     * 身份字段、物品声明与两个目录的分类、公开名称一起发布，避免浏览器重新扫描定义或调用工厂。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.0.0
     * @version MC-1.9.0
     */
    private record Registry(NamespacedKey identityKey, NamespacedKey versionKey,
                            Map<NamespacedKey, RegisteredItem> items, Map<NamespacedKey, String> modelCategories,
                            Map<NamespacedKey, String> recipeCategories, Map<NamespacedKey, String> recipeNames) {
    }
}
