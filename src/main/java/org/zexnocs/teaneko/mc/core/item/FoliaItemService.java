package org.zexnocs.teaneko.mc.core.item;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.content.FoliaContentCatalog;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.util.*;

/**
 * 注册扩展物品并创建带持久身份的独立实例。只保留定义和材料声明，库存物品由调用方持有。
 * 初始化顺序位于内容目录之后、消费物品声明的方块和配方服务之前。
 * 查询和创建使用调用开始时取得的完整快照；关闭拒绝后续调用，已取得快照的操作可以完成。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 700, dependsOn = FoliaContentCatalog.class)
public final class FoliaItemService implements ITeaNekoInitializer {
    private final FoliaContentCatalog catalog;
    private volatile @Nullable Registry registry;

    /**
     * @param catalog 统一内容目录，构造时不展开具体定义
     */
    public FoliaItemService(FoliaContentCatalog catalog) {
        this.catalog = catalog;
    }

    /**
     * 校验全部定义并原子发布注册表。身份字段保存于插件命名空间的 item/type 和 item/version。
     *
     * @param plugin 当前插件
     * @throws IllegalStateException 服务已启动，或某个物品重复声明、材料无效、版本无效时抛出
     */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (registry != null) {
            throw new IllegalStateException("物品服务已经初始化。");
        }
        var identityKey = new NamespacedKey(plugin, "item/type");
        var versionKey = new NamespacedKey(plugin, "item/version");
        Map<NamespacedKey, RegisteredItem> items = new HashMap<>();
        for (IFoliaItemDefinition definition : catalog.itemDefinitions()) {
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
            var item = new RegisteredItem(version, sample.getType(), definition);
            if (items.putIfAbsent(key, item) != null) {
                throw new IllegalStateException("物品标识重复声明：" + key);
            }
        }
        registry = new Registry(identityKey, versionKey, Map.copyOf(items));
    }

    /**
     * 创建指定数量的物品。创建后由调用方在相应实体或区域线程中放入库存。
     *
     * @param key 已注册的物品标识
     * @param amount 物品数量，范围为一至该物品的堆叠上限
     * @return 带身份和版本的独立物品
     * @throws IllegalArgumentException 标识未注册或数量超出堆叠范围时抛出
     * @throws IllegalStateException 服务未就绪，或工厂在初始化后改变了材料声明时抛出
     */
    public ItemStack create(NamespacedKey key, int amount) {
        Registry current = requireReady();
        RegisteredItem item = current.items().get(key);
        if (item == null) {
            throw new IllegalArgumentException("物品尚未注册：" + key);
        }
        if (amount < 1) {
            throw new IllegalArgumentException("物品数量必须为正数。");
        }
        ItemStack stack = Objects.requireNonNull(item.definition().createStack(), "物品工厂不能返回空值：" + key)
                .clone();
        if (stack.isEmpty() || stack.getType() != item.material()) {
            throw new IllegalStateException("物品工厂返回值与初始化时的材料不一致：" + key);
        }
        if (amount > stack.getMaxStackSize()) {
            throw new IllegalArgumentException("物品数量超过堆叠上限：" + key);
        }
        stack.setAmount(amount);
        boolean stamped = stack.editPersistentDataContainer(data -> {
            data.set(current.identityKey(), PersistentDataType.STRING, key.asString());
            data.set(current.versionKey(), PersistentDataType.INTEGER, item.version());
        });
        if (!stamped) {
            throw new IllegalStateException("无法为物品写入持久身份：" + key);
        }
        return stack;
    }

    /**
     * 判断物品是否携带任一平台身份字段。未知标识和损坏数据同样返回真，供普通材料匹配排除。
     *
     * @param stack 当前执行域借用的物品，空槽允许为 null
     * @return 是否携带平台身份字段
     * @throws IllegalStateException 服务尚未就绪或已经关闭时抛出
     */
    public boolean hasIdentity(@Nullable ItemStack stack) {
        Registry current = requireReady();
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        var data = stack.getPersistentDataContainer();
        return data.has(current.identityKey()) || data.has(current.versionKey());
    }

    /**
     * 解析并校验物品身份。版本和材料必须符合当前定义；显示名称与外观不参与判定。
     *
     * @param stack 当前执行域借用的物品，空槽允许为 null
     * @return 当前已注册身份，普通物品为空
     * @throws IllegalArgumentException 标记损坏、身份未知、版本或材料不匹配时抛出
     * @throws IllegalStateException 服务尚未就绪或已经关闭时抛出
     */
    public Optional<NamespacedKey> keyOf(@Nullable ItemStack stack) {
        Registry current = requireReady();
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

    /** @return 已注册物品标识的不可变快照 */
    public Set<NamespacedKey> keys() {
        return requireReady().items().keySet();
    }

    /**
     * @param key 需要查询的物品标识
     * @return 当前注册定义的数据格式版本
     * @throws IllegalArgumentException 标识未注册时抛出
     */
    public int definitionVersion(NamespacedKey key) {
        RegisteredItem item = requireReady().items().get(key);
        if (item == null) {
            throw new IllegalArgumentException("物品尚未注册：" + key);
        }
        return item.version();
    }

    /** 清空发布的注册表，之后的创建和身份查询均明确报告未就绪。 */
    @Override
    public synchronized void close() {
        registry = null;
    }

    /** @return 当前完整注册表，未初始化或关闭时抛出异常 */
    private Registry requireReady() {
        Registry current = registry;
        if (current == null) {
            throw new IllegalStateException("物品服务尚未初始化或已经关闭。");
        }
        return current;
    }

    /**
     * 初始化后固定的物品声明，避免工厂后续变动身份信息。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record RegisteredItem(int version, Material material, IFoliaItemDefinition definition) {
    }

    /**
     * 身份字段与物品声明一起发布的注册快照。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Registry(NamespacedKey identityKey, NamespacedKey versionKey,
                            Map<NamespacedKey, RegisteredItem> items) {
    }
}
