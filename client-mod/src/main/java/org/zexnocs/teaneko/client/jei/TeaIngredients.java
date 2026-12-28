package org.zexnocs.teaneko.client.jei;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Registered;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Vanilla;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.zexnocs.teaneko.client.jei.RecipeText.label;

/**
 * 专属原料独立于原版物品索引，不改纸张、玻璃等载体的子类型规则。
 * 侧栏只接收公开登记物品。缺失的原版项和匿名条件仅在对应配方格中显示。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class TeaIngredients implements IIngredientHelper<TeaIngredients.Entry>,
        IIngredientRenderer<TeaIngredients.Entry> {
    static final IIngredientType<Entry> TYPE = () -> Entry.class;
    private static final Identifier UNKNOWN = Identifier.parse("teaneko:unavailable");
    private static final String PLACEHOLDER = "?";
    private static final String KEY = "teanekomc:item/type";
    private static final String VERSION = "teanekomc:item/version";
    private static final String ID = "([a-z0-9_.-]+:[a-z0-9_./-]+)";
    private static final Pattern REFERENCE = Pattern.compile(ID + "\\|([1-9][0-9]{0,9})\\|" + ID);
    private static final int MAX_KEY = 256;
    private final Map<String, ItemStack> icons = new HashMap<>();
    Map<String, Entry> entries = Map.of();

    // JEI 在收到目录前就加载历史，断开后也可能延迟保存。两端都只校验身份，不保存显示数据。
    final Codec<Entry> codec = Codec.STRING.validate(token -> {
        // 缺物和匿名格也会进入查询历史。只持久化同一个无内容占位，不保留原格标识或数量。
        if (PLACEHOLDER.equals(token)) {
            return DataResult.success(token);
        }
        var match = REFERENCE.matcher(token);
        if (token.length() > 2 * MAX_KEY + 12 || !match.matches()
                || match.group(1).length() > MAX_KEY || match.group(3).length() > MAX_KEY
                || Long.parseLong(match.group(2)) > Integer.MAX_VALUE) {
            return DataResult.error(() -> "配方物品引用的注册键、定义版本或载体无效。");
        }
        return DataResult.success(token);
    }).xmap(token -> new Entry(null, 1, token), entry -> entry.item() instanceof Vanilla ? PLACEHOLDER : entry.uid());

    /**
     * 实时原料持有本批说明，历史与书签只带可重新解析的身份。数量、名称和模型不参与身份比较。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Entry(@Nullable IItem item, int amount, String uid) {
        Entry(@Nullable IItem item, int amount) {
            this(item, amount, switch (item) {
                case Registered custom -> custom.key() + "|" + custom.definitionVersion() + "|" + custom.material();
                case Vanilla missing -> PLACEHOLDER + missing.key();
                case null -> PLACEHOLDER;
            });
        }
    }

    /**
     * 实时焦点须属于本批。只有从书签或历史解码的引用才能按完整身份匹配当前服。
     *
     * @return 当前已授权的登记说明，未匹配时只允许显示占位
     */
    @Nullable Registered resolve(Entry entry) {
        if (entry.item() instanceof Registered item) {
            var active = entries.get(item.key());
            return active != null && active.item() == item ? item : null;
        }
        int end = entry.uid().indexOf('|');
        if (end < 1) {
            return null;
        }
        var active = entries.get(entry.uid().substring(0, end));
        return active != null && entry.uid().equals(active.uid()) && active.item() instanceof Registered item
                ? item : null;
    }

    /**
     * 背包悬停和原版查询使用相同的身份边界。损坏、过期或未公开的专属物品没有普通材料回退。
     *
     * @param stack 客户端收到的真实物品
     * @return 登记定义或无身份的原版材料，无法确认时为空
     */
    @Nullable IItem identify(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        var material = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data != null) {
            var root = data.copyTag();
            if (root.contains("PublicBukkitValues") && !(root.get("PublicBukkitValues") instanceof CompoundTag)) {
                return null;
            }
            var fields = root.getCompoundOrEmpty("PublicBukkitValues");
            if (fields.contains(KEY) || fields.contains(VERSION)) {
                var entry = entries.get(fields.getStringOr(KEY, ""));
                if (entry == null || !(entry.item() instanceof Registered item)
                        || !(fields.get(VERSION) instanceof IntTag version)
                        || version.value() != item.definitionVersion() || !material.equals(item.material())) {
                    return null;
                }
                return item;
            }
        }
        return new Vanilla(material);
    }

    /** 移除时 JEI 仍需原有原料及其身份，完成后再断开对旧物品、旧模型的引用。 */
    void withdraw(IIngredientManager manager) {
        try {
            if (!entries.isEmpty()) {
                manager.removeIngredientsAtRuntime(TYPE, entries.values());
            }
        } finally {
            entries = Map.of();
            icons.clear();
        }
    }

    @Override
    public IIngredientType<Entry> getIngredientType() {
        return TYPE;
    }

    @Override
    public String getDisplayName(Entry entry) {
        var item = resolve(entry);
        if (item != null) {
            return item.name();
        }
        if (entry.item() instanceof Vanilla missing) {
            return label("missing").replace("{id}", missing.key());
        }
        return label("unknown");
    }

    @Override
    public String getUid(Entry entry, UidContext context) {
        return entry.uid();
    }

    @Override
    public Identifier getIdentifier(Entry entry) {
        var item = resolve(entry);
        return item == null ? UNKNOWN : Identifier.parse(item.key());
    }

    @Override
    public long getAmount(Entry entry) {
        return entry.amount();
    }

    @Override
    public Entry copyWithAmount(Entry entry, long amount) {
        return new Entry(entry.item(), Math.toIntExact(amount), entry.uid());
    }

    @Override
    public Entry copyIngredient(Entry entry) {
        return entry;
    }

    @Override
    public Entry normalizeIngredient(Entry entry) {
        return entry.amount() == 1 ? entry : copyWithAmount(entry, 1);
    }

    @Override
    public String getErrorInfo(@Nullable Entry entry) {
        return entry == null ? "空原料" : entry.uid();
    }

    /** 只用客户端图模绘制。这个双参数入口在两版接口中仍为必实现的抽象方法。 */
    @Override
    @SuppressWarnings("removal")
    public void render(GuiGraphicsExtractor graphics, Entry entry) {
        var client = Minecraft.getInstance();
        ItemStack icon;
        var item = resolve(entry);
        if (item != null) {
            icon = icons.computeIfAbsent(item.key(), key -> {
                var base = BuiltInRegistries.ITEM.getOptional(Identifier.parse(item.material())).orElse(Items.BARRIER);
                var stack = new ItemStack(base);
                for (var model : List.of(item.model(), item.fallback())) {
                    if (!model.isEmpty()) {
                        var id = Identifier.parse(model);
                        var path = id.withPath("items/" + id.getPath() + ".json");
                        if (client.getResourceManager().getResource(path).isPresent()) {
                            stack.set(DataComponents.ITEM_MODEL, id);
                            break;
                        }
                    }
                }
                return stack;
            });
        } else {
            icon = new ItemStack(Items.BARRIER);
        }
        graphics.item(icon, 0, 0);
        if (entry.amount() > 1) {
            graphics.itemDecorations(client.font, icon, 0, 0, Integer.toString(entry.amount()));
        }
    }

    /** 两版均要求实现此抽象方法。提供公开名和注册键，供侧栏检索和区分同名物品。 */
    @Override
    @SuppressWarnings("removal")
    public List<Component> getTooltip(Entry entry, TooltipFlag flag) {
        var name = Component.literal(getDisplayName(entry));
        var item = resolve(entry);
        return item == null ? List.of(name) : List.of(name, Component.literal(item.key()));
    }
}
