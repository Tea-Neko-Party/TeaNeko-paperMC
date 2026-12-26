package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.HashMap;
import java.util.Map;

import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.AMBER;

/**
 * 注册完成后从实际作物产物工厂建立唯一阶位索引。只缓存身份与阶位，检查原物时在当前玩家域创建比较样品。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(dependsOn = IFoliaItemRegistry.class)
final class RecyclerInputs implements ITeaNekoInitializer {
    private final CropBreeding breeding;
    private final IFoliaItemRegistry items;
    private final RegistrationSlot<Map<Product, Ingredient>> products = new RegistrationSlot<>("回收机收成目录");

    /**
     * 潜力只供核对种袋，不作为计分或离线重算的参数。
     *
     * @param value 验证后的计分参数
     * @param potential 种袋保存的潜力，普通产物为零
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Ingredient(RecyclerValue value, int potential) {
    }

    /**
     * 注册物品和无身份的普通材料分开索引，即使键名相同也不能相互替代。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Product(boolean custom, NamespacedKey key) {
    }

    RecyclerInputs(CropBreeding breeding, IFoliaItemRegistry items) {
        this.breeding = breeding;
        this.items = items;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        products.register(this::catalog);
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        products.close();
    }

    /** 相同产物只能对应一个阶位，不能同时是已登记的种袋或本机奖励。 */
    private Map<Product, Ingredient> catalog() {
        var index = new HashMap<Product, Ingredient>();
        var seeds = breeding.seedKeys();
        if (seeds.contains(AMBER)) {
            throw new IllegalArgumentException("芽珀不能同时登记为种袋。");
        }
        for (var seed : seeds) {
            var type = breeding.species(seed);
            var sample = type.product().factory().apply(items, 1);
            var identity = items.keyOf(sample);
            var key = identity.orElseGet(() -> sample.getType().getKey());
            var value = new Ingredient(new RecyclerValue(type.tier(), 0, 0, 0), 0);
            var previous = index.putIfAbsent(new Product(identity.isPresent(), key), value);
            if (seeds.contains(key) || AMBER.equals(key) || previous != null && !previous.equals(value)) {
                throw new IllegalArgumentException("回收机的作物产物身份或阶位冲突：" + key);
            }
        }
        return Map.copyOf(index);
    }

    /**
     * @param stack 当前玩家储物槽的原物，不能传入已追加操作提示的菜单图标
     * @return 可接收的单件计分依据，空槽、损坏标记、非素收成和非原料均为空
     */
    @Nullable Ingredient identify(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getAmount() > Math.min(stack.getMaxStackSize(), 64)) {
            return null;
        }
        var index = products.requireReady();
        try {
            boolean custom = items.hasIdentity(stack);
            var key = custom ? items.keyOf(stack).orElse(null) : stack.getType().getKey();
            if (key == null) {
                return null;
            }
            if (custom && breeding.seedKeys().contains(key)) {
                var strain = ICropSeedItem.read(stack, key, breeding);
                var value = new RecyclerValue(-1, strain.growth(), strain.yield(), strain.resistance());
                return new Ingredient(value, strain.potential());
            }
            var value = index.get(new Product(custom, key));
            if (value == null || stack.getPersistentDataContainer().has(ICropSeedItem.STRAIN)) {
                return null;
            }
            var prototype = custom ? items.create(key, 1) : ItemStack.of(stack.getType());
            if (stack.isSimilar(prototype)) {
                return value;
            }
            if (!custom) {
                return null;
            }
            // 旧收成可能尚未刷新官方文字。仅归类时校正文案副本，保留玩家改名、模型和其他组件参与比对。
            var copy = stack.clone();
            var official = prototype.getItemMeta();
            if (!copy.editMeta(meta -> {
                meta.itemName(official.itemName());
                meta.lore(official.lore());
            })) {
                return null;
            }
            return copy.isSimilar(prototype) ? value : null;
        } catch (IllegalArgumentException damaged) {
            // 损坏单件不妨碍选择其他槽位，也不能按原版材料重新尝试。
            return null;
        }
    }
}
