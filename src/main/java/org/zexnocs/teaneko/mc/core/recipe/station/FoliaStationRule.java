package org.zexnocs.teaneko.mc.core.recipe.station;

import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.CampfireRecipe;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.SmokingRecipe;
import org.bukkit.inventory.StonecuttingRecipe;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeEntry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;

import java.util.Arrays;
import java.util.HashSet;

/**
 * 把一份声明转换成服务端配方。配方书使用原料样品，服务端谓词与取出事件按同一份身份规则验证实际输入。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
final class FoliaStationRule {
    private final FoliaRecipeEntry entry;
    private final FoliaStationRecipe recipe;
    private final ItemStack result;
    private volatile boolean retired;

    FoliaStationRule(FoliaRecipeEntry entry, FoliaStationRecipe recipe) {
        this.entry = entry;
        this.recipe = recipe;
        this.result = recipe.outputs().getFirst();
    }

    /** 在全局初始化阶段生成独立配方，锻造时禁止把原装备的持久身份复制到新产物。 */
    Recipe create() {
        var id = recipe.id();
        var output = result.clone();
        float experience = recipe.experience();
        int ticks = recipe.ticks();
        return switch (recipe.station()) {
            case SHAPED -> {
                var shaped = new ShapedRecipe(id, output).shape(recipe.shape().toArray(String[]::new));
                var assigned = new HashSet<Character>();
                int index = 0;
                for (var row : recipe.shape()) {
                    for (int column = 0; column < row.length(); column++) {
                        char symbol = row.charAt(column);
                        if (symbol != ' ') {
                            if (assigned.add(symbol)) {
                                shaped.setIngredient(symbol, choice(index));
                            }
                            index++;
                        }
                    }
                }
                yield shaped;
            }
            case SHAPELESS -> {
                var shapeless = new ShapelessRecipe(id, output);
                for (int index = 0; index < recipe.inputs().size(); index++) {
                    shapeless.addIngredient(choice(index));
                }
                yield shapeless;
            }
            case FURNACE -> new FurnaceRecipe(id, output, choice(0), experience, ticks);
            case BLAST_FURNACE -> new BlastingRecipe(id, output, choice(0), experience, ticks);
            case SMOKER -> new SmokingRecipe(id, output, choice(0), experience, ticks);
            case CAMPFIRE -> new CampfireRecipe(id, output, choice(0), experience, ticks);
            case STONECUTTER -> new StonecuttingRecipe(id, output, choice(0));
            case SMITHING -> new SmithingTransformRecipe(id, output, choice(0), choice(1), choice(2), false);
        };
    }

    /** 原版配方书只能显示一个示例。完整备选清单由插件图鉴呈现。 */
    private RecipeChoice choice(int index) {
        var sample = entry.examples(index).getFirst();
        sample.setAmount(1);
        return RecipeChoice.predicateChoice(stack -> matches(index, stack), sample);
    }

    /** 即使外部仍保留旧配方的副本，停止后也不能再通过谓词访问已关闭或重启的物品注册表。 */
    void retire() {
        retired = true;
    }

    /** 自动合成器也有九个槽，必须另外检查执行来源。 */
    boolean allowsAutomation() {
        return !recipe.requiresWorkbench();
    }

    private boolean matches(int index, @Nullable ItemStack stack) {
        return !retired && entry.matches(index, stack);
    }

    /** 取出结果前同时复核配方、实际物品组件和产量，防止过期的预览被领取。 */
    boolean permits(@Nullable ItemStack[] inputs, @Nullable ItemStack output) {
        if (retired || recipe.requiresWorkbench() && inputs.length != 9
                || output == null || output.getAmount() != result.getAmount() || !result.isSimilar(output)) {
            return false;
        }
        return switch (recipe.station()) {
            case SHAPED -> shaped(inputs);
            case SHAPELESS -> shapeless(inputs);
            case SMITHING -> inputs.length == 3 && matches(0, inputs[0])
                    && matches(1, inputs[1]) && matches(2, inputs[2]);
            default -> inputs.length == 1 && matches(0, inputs[0]);
        };
    }

    /** 找到非空槽的最小边界，严格比较内部空位，允许 2×2 和 3×3 中的偏移与水平镜像。 */
    private boolean shaped(@Nullable ItemStack[] inputs) {
        if (inputs.length != 4 && inputs.length != 9) {
            return false;
        }
        int size = inputs.length == 4 ? 2 : 3;
        int left = size;
        int top = size;
        int right = -1;
        int bottom = -1;
        for (int slot = 0; slot < inputs.length; slot++) {
            var stack = inputs[slot];
            if (stack != null && !stack.isEmpty()) {
                left = Math.min(left, slot % size);
                right = Math.max(right, slot % size);
                top = Math.min(top, slot / size);
                bottom = Math.max(bottom, slot / size);
            }
        }
        var shape = recipe.shape();
        if (bottom - top + 1 != shape.size() || right - left + 1 != shape.getFirst().length()) {
            return false;
        }
        boolean direct = true;
        boolean mirror = true;
        int index = 0;
        for (int row = 0; row < shape.size(); row++) {
            String line = shape.get(row);
            int start = (top + row) * size;
            for (int x = 0; x < line.length(); x++) {
                boolean empty = line.charAt(x) == ' ';
                var forward = inputs[start + left + x];
                var reversed = inputs[start + right - x];
                direct = direct && (empty ? forward == null || forward.isEmpty() : matches(index, forward));
                mirror = mirror && (empty ? reversed == null || reversed.isEmpty() : matches(index, reversed));
                if (!direct && !mirror) {
                    return false;
                }
                if (!empty) {
                    index++;
                }
            }
        }
        return true;
    }

    /** 无序配方每项独占一个格子，候选交叠时通过增广路径挪动已分配的槽位。 */
    private boolean shapeless(@Nullable ItemStack[] inputs) {
        int count = recipe.inputs().size();
        if ((inputs.length != 4 && inputs.length != 9)
                || Arrays.stream(inputs).filter(stack -> stack != null && !stack.isEmpty()).count() != count) {
            return false;
        }
        int[] owners = new int[inputs.length];
        Arrays.fill(owners, -1);
        for (int index = 0; index < count; index++) {
            if (!assign(index, inputs, owners, new boolean[inputs.length])) {
                return false;
            }
        }
        return true;
    }

    /** 每次增广最多访问九格，同一格不会被两项需求同时使用。 */
    private boolean assign(int index, @Nullable ItemStack[] inputs, int[] owners, boolean[] visited) {
        for (int slot = 0; slot < inputs.length; slot++) {
            if (visited[slot] || !matches(index, inputs[slot])) {
                continue;
            }
            visited[slot] = true;
            if (owners[slot] < 0 || assign(owners[slot], inputs, owners, visited)) {
                owners[slot] = index;
                return true;
            }
        }
        return false;
    }
}
