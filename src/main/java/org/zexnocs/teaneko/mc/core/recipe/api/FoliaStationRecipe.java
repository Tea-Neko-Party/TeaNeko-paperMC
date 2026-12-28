package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 由服务端工作站执行的固定产物配方。每个非空原料槽消耗一件，机器的跨槽数量与催化剂另行声明。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.11.0
 */
public final class FoliaStationRecipe implements IFoliaRecipe {
    /**
     * 明确服务端的工作站与匹配方式，同一种原料可在不同工作站产生不同结果。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    public enum Station {
        SHAPED, SHAPELESS, FURNACE, BLAST_FURNACE, SMOKER, CAMPFIRE, STONECUTTER, SMITHING
    }

    private final NamespacedKey id;
    private final Station station;
    private final List<FoliaIngredient> inputs;
    private final List<String> shape;
    private final ItemStack result;
    private final float experience;
    private final int ticks;
    private final boolean requiresWorkbench;
    private final int patternVersion;

    private FoliaStationRecipe(NamespacedKey id, Station station, List<IFoliaIngredientMatcher> conditions,
                               List<String> shape, ItemStack result, float experience, int ticks) {
        this.id = Objects.requireNonNull(id, "配方标识不能为空。");
        this.station = station;
        this.inputs = conditions.stream().map(matcher -> new FoliaIngredient(matcher, 1, true)).toList();
        this.shape = shape;
        if (result.isEmpty() || result.getAmount() < 1 || result.getAmount() > result.getMaxStackSize()) {
            throw new IllegalArgumentException("工作站产物必须是一个有效物品堆：" + id);
        }
        this.result = result.clone();
        this.experience = experience;
        this.ticks = ticks;
        this.requiresWorkbench = false;
        this.patternVersion = 0;
    }

    private FoliaStationRecipe(FoliaStationRecipe source, boolean requiresWorkbench, int patternVersion) {
        this.id = source.id;
        this.station = source.station;
        this.inputs = source.inputs;
        this.shape = source.shape;
        this.result = source.result;
        this.experience = source.experience;
        this.ticks = source.ticks;
        this.requiresWorkbench = requiresWorkbench;
        this.patternVersion = patternVersion;
    }

    /**
     * 限定手动工作台执行，保留原声明的原料、布局和图鉴身份。
     *
     * @return 不允许背包或自动合成器执行的独立声明
     * @throws IllegalStateException 当前声明并非合成配方或已允许样板制作
     */
    public FoliaStationRecipe workbenchOnly() {
        if (station != Station.SHAPED && station != Station.SHAPELESS) {
            throw new IllegalStateException("只有有序或无序合成能限定为手动工作台。");
        }
        if (patternVersion != 0) {
            throw new IllegalStateException("已允许样板制作的配方不能限定为手动工作台：" + id);
        }
        return requiresWorkbench ? this : new FoliaStationRecipe(this, true, 0);
    }

    /** @return 是否仅限玩家使用九格工作台 */
    public boolean requiresWorkbench() {
        return requiresWorkbench;
    }

    /**
     * 允许按样板制作。声明方须确认产物固定、原料完全消耗且无容器返还或额外副作用。
     *
     * @param version 做法兼容版本，改变制作语义时递增
     * @return 带样板许可的不可变声明
     * @throws IllegalArgumentException 版本不是正数
     * @throws IllegalStateException 配方已限定为手动工作台
     * @since MC-1.11.0
     */
    public FoliaStationRecipe allowPattern(int version) {
        if (version < 1) {
            throw new IllegalArgumentException("样板做法版本必须为正数：" + id);
        }
        if (requiresWorkbench) {
            throw new IllegalStateException("仅限手动工作台的配方不能允许样板制作：" + id);
        }
        return patternVersion == version ? this : new FoliaStationRecipe(this, false, version);
    }

    /**
     * @return 已允许的样板做法版本，零表示未授权
     * @since MC-1.11.0
     */
    public int patternVersion() {
        return patternVersion;
    }

    /**
     * 声明可平移和水平镜像的矩形配方，空格表示空槽。行列数均为一至三。
     *
     * @param id 配方标识
     * @param result 产物及单次产量
     * @param symbols 图案中的非空符号与条件
     * @param rows 自上而下的等宽图案
     * @return 有序合成声明
     * @throws IllegalArgumentException 图案越界、外围整行整列为空或符号表不符
     */
    public static FoliaStationRecipe shaped(NamespacedKey id, ItemStack result,
                                             Map<Character, IFoliaIngredientMatcher> symbols, String... rows) {
        var shape = List.of(rows);
        if (shape.isEmpty() || shape.size() > 3 || shape.getFirst().isBlank() || shape.getLast().isBlank()) {
            throw new IllegalArgumentException("有序合成图案必须有一至三行且首尾行非空：" + id);
        }
        int width = shape.getFirst().length();
        if (width > 3 || shape.stream().anyMatch(row -> row.length() != width)
                || shape.stream().allMatch(row -> row.charAt(0) == ' ')
                || shape.stream().allMatch(row -> row.charAt(width - 1) == ' ')) {
            throw new IllegalArgumentException("合成图案必须等宽且不能超过三列或保留空白边列：" + id);
        }
        var used = new HashSet<Character>();
        var conditions = new ArrayList<IFoliaIngredientMatcher>();
        for (String row : shape) {
            for (int column = 0; column < width; column++) {
                char symbol = row.charAt(column);
                if (symbol == ' ') {
                    continue;
                }
                var condition = symbols.get(symbol);
                if (condition == null) {
                    throw new IllegalArgumentException("合成图案缺少原料符号 " + symbol + "：" + id);
                }
                used.add(symbol);
                conditions.add(condition);
            }
        }
        if (!used.equals(symbols.keySet())) {
            throw new IllegalArgumentException("合成图案包含未使用的原料声明：" + id);
        }
        return new FoliaStationRecipe(id, Station.SHAPED, conditions, shape, result, 0, 0);
    }

    /**
     * @param id 配方标识
     * @param result 单次产物
     * @param conditions 每项占一格，重复原料需重复列出
     * @return 无序合成声明
     * @throws IllegalArgumentException 原料数不在一至九之间
     */
    public static FoliaStationRecipe shapeless(NamespacedKey id, ItemStack result,
                                                IFoliaIngredientMatcher... conditions) {
        if (conditions.length < 1 || conditions.length > 9) {
            throw new IllegalArgumentException("无序合成需要一至九个原料槽：" + id);
        }
        return new FoliaStationRecipe(id, Station.SHAPELESS, List.of(conditions), List.of(), result, 0, 0);
    }

    /**
     * @param id 配方标识
     * @param station 熔炉、高炉、烟熏炉或营火
     * @param result 单次产物
     * @param input 烧制原料
     * @param experience 非负的单次经验
     * @param ticks 正数烧制刻数
     * @return 指定工作站的烧制声明
     * @throws IllegalArgumentException 工作站、经验或刻数不适用于烧制
     */
    public static FoliaStationRecipe cooking(NamespacedKey id, Station station, ItemStack result,
                                              IFoliaIngredientMatcher input, float experience, int ticks) {
        if (station != Station.FURNACE && station != Station.BLAST_FURNACE
                && station != Station.SMOKER && station != Station.CAMPFIRE) {
            throw new IllegalArgumentException("指定工作站无法烧制物品：" + id);
        }
        if (!Float.isFinite(experience) || experience < 0 || ticks < 1) {
            throw new IllegalArgumentException("烧制经验必须为非负有限数且刻数必须为正数：" + id);
        }
        return new FoliaStationRecipe(id, station, List.of(input), List.of(), result, experience, ticks);
    }

    /**
     * @param id 配方标识
     * @param result 单次产物
     * @param input 切石原料
     * @return 切石配方
     */
    public static FoliaStationRecipe stonecutting(NamespacedKey id, ItemStack result, IFoliaIngredientMatcher input) {
        return new FoliaStationRecipe(id, Station.STONECUTTER, List.of(input), List.of(), result, 0, 0);
    }

    /**
     * 使用固定产物，不把原装备的身份或其他数据组件覆盖到产物上。
     *
     * @param id 配方标识
     * @param result 单次产物
     * @param template 锻造模板
     * @param equipment 待加工物品
     * @param addition 添加材料
     * @return 锻造转换配方
     */
    public static FoliaStationRecipe smithing(NamespacedKey id, ItemStack result, IFoliaIngredientMatcher template,
                                               IFoliaIngredientMatcher equipment, IFoliaIngredientMatcher addition) {
        return new FoliaStationRecipe(id, Station.SMITHING, List.of(template, equipment, addition),
                List.of(), result, 0, 0);
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey id() {
        return id;
    }

    /** @return 工作站类型 */
    public Station station() {
        return station;
    }

    /** {@inheritDoc} */
    @Override
    public List<FoliaIngredient> inputs() {
        return inputs;
    }

    /** @return 有序合成使用的矩形图案，其他工作站返回空列表 */
    public List<String> shape() {
        return shape;
    }

    /** {@inheritDoc} */
    @Override
    public List<ItemStack> outputs() {
        return List.of(result.clone());
    }

    /** @return 单次烧制经验 */
    public float experience() {
        return experience;
    }

    /** @return 烧制刻数，非烧制配方为零 */
    public int ticks() {
        return ticks;
    }
}
