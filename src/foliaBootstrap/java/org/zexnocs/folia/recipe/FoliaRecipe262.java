package org.zexnocs.folia.recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import net.minecraft.advancements.predicates.MinMaxBounds;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.BrewingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.MapExtendingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.TransmuteRecipe;
import net.minecraft.world.item.crafting.TransmuteResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 在服务端发布公开配方时，将当代有效规则转换为 26.2 可表达的集合。只处理数据包声明，
 * 不向旧端提供替代物品，不缓存原料标签、配方或原生注册表。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class FoliaRecipe262 {
    private static final Identifier TRANSMUTE = Identifier.parse("minecraft:crafting_transmute");
    private static final String STEW_EFFECTS = "minecraft:suspicious_stew_effects";

    private final RegistryAccess.Frozen source;
    private final RegistryOps<JsonElement> ops;
    private final Registry<Item> items;

    private FoliaRecipe262(RegistryAccess.Frozen source, Registry<Item> items) {
        this.source = source;
        this.ops = source.createSerializationContext(JsonOps.INSTANCE);
        this.items = items;
    }

    /**
     * 只在资源发布域处理一次，不在连接写包时读活对象。新版本独有内容按条排除，
     * 声明无法解析、目标编号异常或完整正文超限时拒绝整批。
     *
     * @param access 本次发布的注册表与标签
     * @param recipes 同代已确认来源和公开范围的有效配方
     * @return 含当前真实配方键的完整 26.2 正文
     * @throws IllegalStateException 版本映射不符或服务端声明无法按约定转换
     * @throws IllegalArgumentException 有重复键或没有可同步的配方
     */
    static FoliaRecipePayload encode(RegistryAccess.Frozen access, List<RecipeHolder<?>> recipes) {
        var target = FoliaRecipe262Registry.target(access);
        var projection = new FoliaRecipe262(access, target.lookupOrThrow(Registries.ITEM));
        var selected = new ArrayList<RecipeHolder<?>>(recipes.size());
        for (var holder : recipes) {
            if (holder.runtimeAddedRecipe()) {
                throw new IllegalArgumentException("26.2 配方转换只接受公开数据包中的声明：" + holder.id());
            }
            var value = holder.value();
            if (value instanceof BrewingRecipe || value instanceof MapExtendingRecipe) {
                continue;
            }
            try {
                var data = Recipe.DIRECT_CODEC.encodeStart(projection.ops, value).getOrThrow().getAsJsonObject();
                if (projection.representable(data)) {
                    var recipe = Recipe.DIRECT_CODEC.parse(projection.ops, data).getOrThrow();
                    selected.add(new RecipeHolder<>(holder.id(), recipe));
                }
            } catch (RuntimeException failure) {
                throw new IllegalStateException("无法将配方转换为 26.2 格式：" + holder.id().identifier(), failure);
            }
        }
        return FoliaRecipePayload.encode(target, selected, Map.of(TRANSMUTE, projection::writeTransmute));
    }

    /**
     * 只修改由原生编解码器新建的声明。逐格展开原料，不对分组文本、图案或其他字符串做物品替换。
     * 固定结果缺失、结果组件未验证、任一必需原料无可用选项时，整条配方不可表达。
     */
    private boolean representable(JsonObject data) {
        if (data.has("result")) {
            var result = data.getAsJsonObject("result");
            if (!result.has("id")) {
                return false;
            }
            var id = Identifier.parse(result.get("id").getAsString());
            var item = source.lookupOrThrow(Registries.ITEM).get(id).orElseThrow();
            if (items.getId(item.value()) < 0) {
                return false;
            }
            if (result.has("components")) {
                var components = result.getAsJsonObject("components");
                if (components.size() != 1 || !components.has(STEW_EFFECTS)) {
                    return false;
                }
            }
        }
        for (var field : data.entrySet()) {
            switch (field.getKey()) {
                case "key", "shapes" -> {
                    // 烟火之星取首个匹配形状。协议重建映射可能改变顺序，交叠时不能保证同一结果。
                    var shapes = field.getKey().equals("shapes") ? new HashSet<String>() : null;
                    for (var slot : field.getValue().getAsJsonObject().entrySet()) {
                        var choices = alternatives(slot.getValue());
                        if (choices.isEmpty()) {
                            return false;
                        }
                        if (shapes != null) {
                            for (var choice : choices) {
                                if (!shapes.add(choice.getAsString())) {
                                    return false;
                                }
                            }
                        }
                        slot.setValue(choices);
                    }
                }
                case "ingredients" -> {
                    var inputs = field.getValue().getAsJsonArray();
                    for (int i = 0; i < inputs.size(); i++) {
                        var choices = alternatives(inputs.get(i));
                        if (choices.isEmpty()) {
                            return false;
                        }
                        inputs.set(i, choices);
                    }
                }
                case "ingredient", "source", "material", "input", "base", "template", "addition", "target", "dye",
                        "banner", "front", "back", "left", "right", "fuel", "trail", "twinkle", "shell", "star" -> {
                    var choices = alternatives(field.getValue());
                    if (choices.isEmpty()) {
                        return false;
                    }
                    field.setValue(choices);
                }
                case "type", "category", "group", "show_notification", "result", "pattern", "experience",
                        "cookingtime", "material_count", "add_material_count_to_result" -> {
                    // 分组名和图案也能包含井号，不能当成标签展开。
                }
                default -> throw new IllegalStateException("26.2 未核实的配方字段：" + field.getKey());
            }
        }
        return true;
    }

    /** 用当代服务端标签求同键交集。显式列出候选，防止 Via 转发的标签带入替代物或重复项。 */
    private JsonArray alternatives(JsonElement value) {
        var ingredient = Ingredient.CODEC.parse(ops, value).getOrThrow();
        var ids = new LinkedHashSet<Identifier>();
        for (var holder : ingredient.values) {
            if (items.getId(holder.value()) >= 0) {
                ids.add(holder.unwrapKey().orElseThrow().identifier());
            }
        }
        var result = new JsonArray(ids.size());
        for (var id : ids) {
            result.add(id.toString());
        }
        return result;
    }

    /**
     * 转化配方在 26.3 允许沿用输入物品，26.2 要求明确结果模板。按两端字段编解码，
     * 不按固定偏移删字节。无固定结果的配方已在选择阶段排除。
     */
    private void writeTransmute(RegistryFriendlyByteBuf output, Recipe<?> value) {
        var input = new RegistryFriendlyByteBuf(Unpooled.buffer(), source);
        try {
            TransmuteRecipe.STREAM_CODEC.encode(input, (TransmuteRecipe) value);
            var common = Recipe.CommonInfo.STREAM_CODEC;
            var book = CraftingRecipe.CraftingBookInfo.STREAM_CODEC;
            var ingredient = Ingredient.CONTENTS_STREAM_CODEC;
            var count = MinMaxBounds.Ints.STREAM_CODEC;
            common.encode(output, common.decode(input));
            book.encode(output, book.decode(input));
            ingredient.encode(output, ingredient.decode(input));
            ingredient.encode(output, ingredient.decode(input));
            count.encode(output, count.decode(input));
            var result = TransmuteResult.STREAM_CODEC.decode(input);
            ItemStackTemplate.STREAM_CODEC.encode(output, result.resolve(result.item().orElseThrow()));
            output.writeBoolean(input.readBoolean());
            if (input.isReadable()) {
                throw new IllegalStateException("26.3 转化配方存在未知尾部字段。");
            }
        } finally {
            input.release();
        }
    }
}
