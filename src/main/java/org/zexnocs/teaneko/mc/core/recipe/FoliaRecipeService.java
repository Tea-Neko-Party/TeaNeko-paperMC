package org.zexnocs.teaneko.mc.core.recipe;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaInventorySlots;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;
import org.zexnocs.teaneko.mc.core.recipe.interfaces.IFoliaRecipeDeclarations;
import org.zexnocs.teaneko.view.RecipeCatalog;

import java.util.*;
import java.util.stream.Stream;

/**
 * 统一发布工作站与机器配方、产物及用途索引。机器可在同时拥有输入和输出库存的执行域内计算及提交加工。
 * 从统一内容目录取得配方工厂，初始化依赖优先级为 700 的物品服务。
 * 高频路径只读取已发布的范围索引，不再查询 Spring 提供器。
 * 服务不拥有调用方的库存，也不持有可被关闭释放的库存资源。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.11.0
 */
@TeaNekoInitializer(priority = 650, dependsOn = {IFoliaRecipeDeclarations.class, IFoliaItemRegistry.class})
public final class FoliaRecipeService implements ITeaNekoInitializer {
    private final IFoliaRecipeDeclarations declarations;
    private final IFoliaItemRegistry items;
    private final RegistrationSlot<Snapshot> recipes = new RegistrationSlot<>("配方服务");

    /**
     * @param declarations 初始化时读取的配方工厂来源
     * @param items 自定义物品身份服务
     */
    public FoliaRecipeService(IFoliaRecipeDeclarations declarations, IFoliaItemRegistry items) {
        this.declarations = declarations;
        this.items = items;
    }

    /**
     * 一次性验证并发布完整的规则表。失败时保留此前发布的完整版本。
     *
     * @param plugin 当前插件
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        recipes.refresh(this::compileRecipes);
    }

    /** @return 通过提供器与原料校验的完整配方索引 */
    private Snapshot compileRecipes() {
        Map<NamespacedKey, IFoliaRecipe> declared = new TreeMap<>(Comparator.comparing(NamespacedKey::asString));
        for (IFoliaRecipeProvider provider : declarations.recipeProviders()) {
            for (var recipe : Objects.requireNonNull(provider.recipes(items), "配方提供器不能返回空值。")) {
                Objects.requireNonNull(recipe, "配方提供器不能包含空规则。");
                if (!(recipe instanceof FoliaProcessingRecipe || recipe instanceof FoliaStationRecipe)) {
                    throw new IllegalArgumentException("未支持的配方声明类型：" + recipe.getClass().getName());
                }
                if (declared.putIfAbsent(recipe.id(), recipe) != null) {
                    throw new IllegalArgumentException("配方标识重复：" + recipe.id());
                }
            }
        }
        Map<NamespacedKey, FoliaRecipeEntry> entries = new LinkedHashMap<>();
        Map<NamespacedKey, List<FoliaProcessingRecipe>> grouped = new HashMap<>();
        Map<IFoliaRecipeItem, List<FoliaRecipeEntry>> products = new HashMap<>();
        Map<IFoliaRecipeItem, List<FoliaRecipeEntry>> uses = new HashMap<>();
        var icons = items.recipeIcons();
        var catalog = new FoliaRecipeCatalog(icons, items.keys());
        var visible = new HashSet<FoliaRecipeEntry>();
        for (var recipe : declared.values()) {
            var entry = new FoliaRecipeEntry(recipe, items);
            entries.put(recipe.id(), entry);
            var ingredients = entry.ingredients();
            if (recipe instanceof FoliaProcessingRecipe processing) {
                grouped.computeIfAbsent(processing.scope(), ignored -> new ArrayList<>()).add(processing);
                if (icons.containsKey(processing.scope())) {
                    ingredients.add(new IFoliaRecipeItem.Registered(processing.scope()));
                }
            }
            var results = recipe.outputs();
            var identities = results.stream().map(entry::itemOf).toList();
            identities.stream().distinct()
                    .forEach(key -> products.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry));
            ingredients.forEach(key -> uses.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry));
            if (catalog.collect(entry, ingredients, identities, results)) {
                visible.add(entry);
            }
        }
        var listings = new HashMap<NamespacedKey, PublicRecipes>();
        for (var key : icons.keySet()) {
            var item = new IFoliaRecipeItem.Registered(key);
            listings.put(key, new PublicRecipes(
                    products.getOrDefault(item, List.of()).stream().filter(visible::contains).toList(),
                    uses.getOrDefault(item, List.of()).stream().filter(visible::contains).toList()));
        }
        return new Snapshot(Collections.unmodifiableMap(entries), freeze(grouped), freeze(products), freeze(uses),
                catalog.snapshot(), Map.copyOf(listings));
    }

    /** 同时冻结索引和每个标识下按配方顺序排列的结果。 */
    private static <K, T> Map<K, List<T>> freeze(Map<K, List<T>> groups) {
        groups.replaceAll((key, entries) -> List.copyOf(entries));
        return Map.copyOf(groups);
    }

    /** @return 按标识排序的完整声明索引，供工作站在初始化时一次性注册 */
    public Map<NamespacedKey, FoliaRecipeEntry> entries() {
        return recipes.requireReady().byId();
    }

    /**
     * @return 本轮成功发布的公开目录。只含纯数据，可在异步域按快照身份共享编码结果。
     * @since MC-1.11.0
     */
    public RecipeCatalog catalog() {
        return recipes.requireReady().catalog();
    }

    /**
     * 按已发布的图鉴范围查阅。未公开物品不能作为反查入口，业务完整索引仍由制作与加工逻辑使用。
     *
     * @param item 当前查阅的注册物品
     * @return 与本轮公开目录一致的做法和用途
     * @since MC-1.11.0
     */
    public PublicRecipes browse(IFoliaRecipeItem.Registered item) {
        return recipes.requireReady().listings().getOrDefault(item.key(), PublicRecipes.EMPTY);
    }

    /**
     * 玩家图鉴中同一物品的两种查询结果。列表按钮和详情页使用同一份已筛选的索引。
     *
     * @param producing 允许查阅的做法
     * @param using 允许查阅的用途，包括以当前物品为加工设备的配方
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    public record PublicRecipes(List<FoliaRecipeEntry> producing, List<FoliaRecipeEntry> using) {
        private static final PublicRecipes EMPTY = new PublicRecipes(List.of(), List.of());

        public PublicRecipes {
            producing = List.copyOf(producing);
            using = List.copyOf(using);
        }
    }

    /** @return 产物与用途索引中出现的普通材料，按物品标识排序并去重 */
    public List<IFoliaRecipeItem> vanillaItems() {
        var current = recipes.requireReady();
        return Stream.concat(current.products().keySet().stream(), current.uses().keySet().stream())
                .filter(IFoliaRecipeItem.Vanilla.class::isInstance)
                .distinct()
                .sorted(Comparator.comparing(item -> item.key().asString()))
                .toList();
    }

    /**
     * @param item 已注册的物品身份或普通材料
     * @return 产出此物品的全部配方，重复产物只计一次
     */
    public List<FoliaRecipeEntry> producing(IFoliaRecipeItem item) {
        return recipes.requireReady().products().getOrDefault(item, List.of());
    }

    /**
     * @param item 已注册的物品身份或普通材料
     * @return 使用此物品作为原料、备选、催化剂或公开加工设备的全部配方
     */
    public List<FoliaRecipeEntry> using(IFoliaRecipeItem item) {
        return recipes.requireReady().uses().getOrDefault(item, List.of());
    }

    /**
     * @param scope 扩展定义的加工范围
     * @return 按标识排序的不可变配方列表
     * @throws IllegalStateException 尚未成功初始化或已经关闭时抛出
     */
    public List<FoliaProcessingRecipe> recipes(NamespacedKey scope) {
        return recipes.requireReady().byScope().getOrDefault(scope, List.of());
    }

    /**
     * @param id 配方标识
     * @return 已注册的机器加工配方
     */
    public Optional<FoliaProcessingRecipe> find(NamespacedKey id) {
        var entry = entries().get(id);
        return entry != null && entry.recipe() instanceof FoliaProcessingRecipe processing
                ? Optional.of(processing) : Optional.empty();
    }

    /**
     * 为指定范围内首条可完成的配方创建计划。匹配与容量计算均不写入库存。
     * 必须在同时拥有两组库存的执行域内调用，并保证两个视图的物理储物空间互不重叠。
     * 本方法不切换线程；重新进入所属执行域提交时仍会核对读取条件。
     *
     * @param scope 工作站或扩展的加工范围
     * @param input 可提供原料和催化剂的槽位
     * @param output 能自由放入成品的槽位
     * @return 完整原料和产物空间均满足时的单次计划
     * @throws IllegalArgumentException 同一库存中的输入与输出槽重叠时抛出
     */
    public Optional<FoliaRecipePlan> plan(NamespacedKey scope, FoliaInventorySlots input,
                                         FoliaInventorySlots output) {
        Snapshot current = recipes.requireReady();
        checkDisjoint(input, output);
        ItemStack[] sources = capture(input);
        ItemStack[] destinations = capture(output);
        int outputLimit = output.inventory().getMaxStackSize();
        for (FoliaProcessingRecipe recipe : current.byScope().getOrDefault(scope, List.of())) {
            int[] consumed = allocate(current.byId().get(recipe.id()), sources, input.inventory().getMaxStackSize());
            if (consumed == null) {
                continue;
            }
            ItemStack[] plannedOutput = place(recipe.outputs(), destinations, outputLimit);
            if (plannedOutput == null) {
                continue;
            }
            ItemStack[] plannedInput = sources.clone();
            for (int index = 0; index < sources.length; index++) {
                if (consumed[index] > 0) {
                    int left = sources[index].getAmount() - consumed[index];
                    plannedInput[index] = left == 0 ? null : sources[index].asQuantity(left);
                }
            }
            return Optional.of(new FoliaRecipePlan(recipe.id(), current, input.slots(), output.slots(),
                    sources, destinations, plannedInput, plannedOutput, outputLimit,
                    Arrays.stream(consumed).boxed().toList()));
        }
        return Optional.empty();
    }

    /**
     * 对仍属于当前配方版本的计划执行一次提交，原料和催化剂任一变化都会使本次提交失效。
     * 必须在同时拥有两组库存的执行域内调用。通过服务状态检查的同步提交允许完成，
     * 并发关闭不会中断已经开始的库存写入与必要回滚。
     *
     * @param plan 已计算的计划
     * @param input 原料槽位
     * @param output 成品槽位
     * @return 库存条件未变且成功写入时为 true，库存已变化时为 false
     * @throws IllegalStateException 计划已使用、服务已关闭或配方版本已变化时抛出
     */
    public boolean commit(FoliaRecipePlan plan, FoliaInventorySlots input, FoliaInventorySlots output) {
        checkDisjoint(input, output);
        return plan.commit(recipes.requireReady(), input, output);
    }

    /**
     * 清空注册表并拒绝新调用，之后重新初始化也不会接受旧版本的计划。
     * 已通过状态检查的同步提交继续使用自己的快照和调用方借用的库存完成，不阻塞等待它们。
     */
    @Override
    public void close() {
        recipes.close();
    }

    private static void checkDisjoint(FoliaInventorySlots input, FoliaInventorySlots output) {
        if (input.inventory().equals(output.inventory())
                && input.slots().stream().anyMatch(output.slots()::contains)) {
            throw new IllegalArgumentException("加工的输入槽与输出槽不能重叠。");
        }
    }

    /** 捕获独立副本，后续计算和陈旧检查不受库存镜像的原地修改影响。 */
    private static @Nullable ItemStack[] capture(FoliaInventorySlots view) {
        ItemStack[] result = new ItemStack[view.slots().size()];
        for (int index = 0; index < result.length; index++) {
            ItemStack stack = view.inventory().getItem(view.slots().get(index));
            result[index] = stack == null || stack.isEmpty() ? null : stack.clone();
        }
        return result;
    }

    /**
     * 将库存容量与各需求连接为整数流网络。反向边允许重新分配重叠候选，
     * 因而不依赖原料需求的声明顺序，也不按物品个数执行递归搜索。
     */
    private static int @Nullable [] allocate(FoliaRecipeEntry entry, @Nullable ItemStack[] sources,
                                             int inventoryLimit) {
        var ingredients = entry.recipe().inputs();
        int firstIngredient = sources.length + 1;
        int sink = firstIngredient + ingredients.size();
        long[][] remaining = new long[sink + 1][sink + 1];
        long requested = 0;
        for (int slot = 0; slot < sources.length; slot++) {
            ItemStack stack = sources[slot];
            if (stack != null && stack.getAmount() <= Math.min(inventoryLimit, stack.getMaxStackSize())) {
                remaining[0][slot + 1] = stack.getAmount();
            }
        }
        for (int index = 0; index < ingredients.size(); index++) {
            var ingredient = ingredients.get(index);
            requested += ingredient.amount();
            remaining[firstIngredient + index][sink] = ingredient.amount();
            for (int slot = 0; slot < sources.length; slot++) {
                if (remaining[0][slot + 1] > 0 && entry.matches(index, sources[slot])) {
                    remaining[slot + 1][firstIngredient + index] = remaining[0][slot + 1];
                }
            }
        }
        long delivered = 0;
        int[] parent = new int[sink + 1];
        while (delivered < requested) {
            Arrays.fill(parent, -1);
            parent[0] = 0;
            var frontier = new ArrayDeque<Integer>();
            frontier.add(0);
            while (!frontier.isEmpty() && parent[sink] == -1) {
                int node = frontier.remove();
                for (int next = 1; next <= sink; next++) {
                    if (parent[next] == -1 && remaining[node][next] > 0) {
                        parent[next] = node;
                        frontier.add(next);
                    }
                }
            }
            if (parent[sink] == -1) {
                return null;
            }
            long amount = requested - delivered;
            for (int node = sink; node != 0; node = parent[node]) {
                amount = Math.min(amount, remaining[parent[node]][node]);
            }
            for (int node = sink; node != 0; node = parent[node]) {
                remaining[parent[node]][node] -= amount;
                remaining[node][parent[node]] += amount;
            }
            delivered += amount;
        }
        int[] consumed = new int[sources.length];
        for (int index = 0; index < ingredients.size(); index++) {
            if (ingredients.get(index).consumed()) {
                for (int slot = 0; slot < sources.length; slot++) {
                    consumed[slot] += Math.toIntExact(remaining[firstIngredient + index][slot + 1]);
                }
            }
        }
        return consumed;
    }

    /** 在副本中先填已有同类堆，再填空槽，任何一个产物放不下都放弃整个候选。 */
    private static @Nullable ItemStack @Nullable [] place(List<ItemStack> products, @Nullable ItemStack[] original,
                                                          int inventoryLimit) {
        ItemStack[] planned = original.clone();
        for (ItemStack product : products) {
            if (FoliaInventoryPacking.fitBatches(planned, product, inventoryLimit, product.getAmount(), 1) == 0) {
                return null;
            }
        }
        return planned;
    }

    /**
     * 同次发布规则、加工范围、产物及用途索引与公开说明，其实例身份用于验证加工计划的版本。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.0.0
     * @version MC-1.11.0
     */
    private record Snapshot(Map<NamespacedKey, FoliaRecipeEntry> byId,
                            Map<NamespacedKey, List<FoliaProcessingRecipe>> byScope,
                            Map<IFoliaRecipeItem, List<FoliaRecipeEntry>> products,
                            Map<IFoliaRecipeItem, List<FoliaRecipeEntry>> uses, RecipeCatalog catalog,
                            Map<NamespacedKey, PublicRecipes> listings) {
    }
}
