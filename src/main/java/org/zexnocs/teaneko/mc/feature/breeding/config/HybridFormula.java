package org.zexnocs.teaneko.mc.feature.breeding.config;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToDoubleFunction;

/**
 * 将前缀表达式编译为限定变量的纯数值节点。布尔量只用于比较和分支，未命中的分支不求值。
 * 这里只定义阶段和运算语义，具体常数、曲线及门槛来自共享文件。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public final class HybridFormula {
    private static final Set<String> FLAGS = Set.of("poor", "bloom", "higherGap");
    final boolean diversity;
    private final boolean extension;
    private final Expression x;
    private final Expression initial;
    private final Expression sprout;
    private final Expression base;
    private final Map<String, Expression> allocation;
    private final Expression mutable;
    private final Expression weight;
    private final boolean additiveWeight;
    private final double plainRetention;
    private final double bloomRetention;
    private final ConcurrentHashMap<Integer, Double> initialRates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Double> tierRates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Inputs, Double> factors = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Gap, Double> retentions = new ConcurrentHashMap<>();

    /** 只编译本版允许的分配阶段，所有版本共用相同的出苗、基础率和特性语义。 */
    HybridFormula(HybridNode formulas, boolean diversity, boolean extension) {
        this.extension = extension;
        this.diversity = diversity;
        if (diversity) {
            formulas.fields("x", "r0", "r", "B", "U", "q", "h", "intro", "direct", "explore",
                    "focus", "search", "reserve", "same", "adjacent", "width", "middle", "highShare");
            var stages = new HashMap<String, Expression>();
            for (var name : List.of("intro", "explore")) {
                stages.put(name, compile(formulas.get(name), "s"));
            }
            stages.put("direct", compile(formulas.get("direct"), "gap"));
            for (var name : List.of("focus", "search", "reserve")) {
                stages.put(name, compile(formulas.get(name), "best"));
            }
            for (var name : List.of("same", "adjacent")) {
                stages.put(name, compile(formulas.get(name), "down"));
            }
            stages.put("width", compile(formulas.get("width"), "d"));
            stages.put("middle", compile(formulas.get("middle"), "z"));
            stages.put("highShare", compile(formulas.get("highShare"), "d"));
            allocation = Map.copyOf(stages);
            if (highShare(0) != 0.5) {
                throw formulas.get("highShare").error("同阶时两株亲本必须平分回亲份额。");
            }
        } else {
            formulas.fields("x", "r0", "r", "B", "F", "U", "q", "R", "h");
            allocation = Map.of("F", compile(formulas.get("F"), "S", "threshold"),
                    "R", compile(formulas.get("R"), "higherGap", "F", "d"));
        }
        x = compile(formulas.get("x"), "L");
        initial = compile(formulas.get("r0"), "x");
        sprout = compile(formulas.get("r"), "r0", "A", "poor", "bloom");
        base = compile(formulas.get("B"), "t");
        var gain = formulas.get("U");
        var strength = formulas.get("q");
        // 新版普通需求不可引用易变，旧公式中的并列数也不能进入分组增益。
        if (extension) {
            mutable = compile(gain, "E");
            double previous = mutable.probability(0);
            if (previous != 0) {
                throw gain.error("未携带易变时增益必须为零。");
            }
            for (int level = 1; level <= 3; level++) {
                double next = mutable.probability(level);
                if (next < previous) {
                    throw gain.error("易变增益不能随等级降低。");
                }
                previous = next;
            }
            weight = compile(strength, "H", "B", "D", "F");
            additiveWeight = strength.node().toString().equals("""
                    ["*",["+","H",["*","B","D"]],"F"]""");
        } else {
            mutable = compile(gain, "E", "N");
            weight = compile(strength, "H", "B", "D", "U", "F");
            additiveWeight = strength.node().toString().equals("""
                    ["*",["+",["+","H",["*","B","D"]],["*","B","U"]],"F"]""");
        }
        var bloom = compile(formulas.get("h"), "bloom");
        plainRetention = bloom.probability(0);
        bloomRetention = bloom.probability(1);
    }

    /** @return 本次配置的数值算法标识，独立于发布名和原始字节摘要 */
    public String algorithm() {
        if (extension) {
            return "teaneko.hybrid.numeric/3";
        }
        return diversity ? "teaneko.hybrid.numeric/2" : "teaneko.hybrid.numeric/1";
    }

    /** @return 是否按固定参考计算需求并在普通分配后共享易变 */
    public boolean extension() {
        return extension;
    }

    /** @return 从两株生效性状推导的每检出苗率，突破沿用独立算法 */
    public double sprout(int potential, int affinity, boolean poor, boolean flowering) {
        // 缓存只属于本次编译。装配出苗矩阵时每个潜力只算一次 x 和 r0。
        double rate = initialRates.computeIfAbsent(potential, level -> initial.evaluate(x.evaluate(level)));
        return sprout.probability(rate, affinity, poor ? 1 : 0, flowering ? 1 : 0);
    }

    /** @return 未指定物种或配对覆盖值时的阶位基础率 */
    public double base(int tier) {
        return tier == 0 ? 0 : tierRates.computeIfAbsent(tier, level -> base.probability(level));
    }

    /** @return 通过门槛后按半分精度计算的吻合倍率 */
    public double fitness(double score, double threshold) {
        return factors.computeIfAbsent(new Inputs(score, threshold),
                key -> stage("F").probability(key.left, key.right));
    }

    /** @return 新版的分组易变增幅上限，旧版为最高层每个目标的相对加成 */
    public double mutable(int level, int count) {
        return mutable.nonNegative(level, count);
    }

    /** @return 尚未参加组限与总限的原始分配权重 */
    public double weight(double hybrid, double rate, double boost, double bonus, double factor) {
        return extension ? weight.nonNegative(hybrid, rate, boost, factor)
                : weight.nonNegative(hybrid, rate, boost, bonus, factor);
    }

    /** @return 计算阶差后保留的比例 */
    public double retention(boolean higherGap, double factor, int distance) {
        return retentions.computeIfAbsent(new Gap(higherGap, factor, distance),
                key -> stage("R").probability(key.up ? 1 : 0, key.factor, key.distance));
    }

    /** 跨版本调用必须显式失败，不能借用另一版的分配语义。 */
    private Expression stage(String name) {
        var expression = allocation.get(name);
        if (expression == null) {
            throw new IllegalStateException(algorithm() + " 不包含公式阶段 " + name);
        }
        return expression;
    }

    /**
     * @param distance 两株物种的阶差
     * @return 高阶亲本在剩余出苗机会中的占比，同阶为一半
     */
    public double highShare(int distance) {
        return stage("highShare").probability(distance);
    }

    /**
     * @param leftTier 第一株物种阶位
     * @param rightTier 第二株物种阶位
     * @param targetTier 已通过准入的目标阶位
     * @return 只按阶位计算的倍率，同种折减在分配时另算
     * @throws IllegalArgumentException 宽度无效或倍率运算超出可表示范围
     */
    public double tierMultiplier(int leftTier, int rightTier, int targetTier) {
        int distance = Math.abs(leftTier - rightTier);
        int down = Math.max(leftTier, rightTier) - targetTier;
        if (distance <= 1) {
            return stage(distance == 0 ? "same" : "adjacent").nonNegative(down);
        }
        var width = stage("width");
        double offset = targetTier - ((double) leftTier + rightTier) / 2;
        double z = width.divide(offset, width.nonNegative(distance));
        return stage("middle").nonNegative(z);
    }

    /**
     * @param score 已归一化的吻合度
     * @return 独立入门目标的份额，不占用普通一阶的分母
     */
    public double introduction(double score) {
        return stage("intro").probability(score);
    }

    /**
     * @param tier 普通候选所属阶位
     * @param numerators 同阶非空候选的吻合分子，满分 20000，按分子降序、目标标识升序排列
     * @return 与传入顺序一一对应的份额，尚未乘以基础率、阶位和特性倍率
     * @throws IllegalArgumentException 权重或分母无效，或者中间运算超出可表示范围
     */
    public double[] shares(int tier, double[] numerators) {
        var direct = stage("direct");
        var explore = stage("explore");
        var focus = stage("focus");
        var search = stage("search");
        double best = focus.divide(numerators[0], 20000);
        double focused = focus.nonNegative(best);
        double searched = search.nonNegative(best);
        int count = numerators.length;
        var a = new double[count];
        var b = new double[count];
        double sumA = 0;
        double sumB = 0;
        for (int i = 0; i < count; i++) {
            // 分子先作差再归一化，避免在定向边界上引入两次除法的舍入差。
            a[i] = direct.nonNegative(direct.divide(numerators[0] - numerators[i], 20000));
            b[i] = explore.nonNegative(explore.divide(numerators[i], 20000));
            sumA += a[i];
            sumB += b[i];
        }
        var result = new double[count];
        if (tier == 1) {
            // 自定义定向权重不一定随吻合度递增。稳定排序只影响分段分配，不改变求和或结果次序。
            var order = new Integer[count];
            Arrays.setAll(order, i -> i);
            Arrays.sort(order, Comparator.<Integer>comparingDouble(i -> a[i]).reversed());
            double suffix = 0;
            double next = 0;
            for (int i = count - 1; i >= 0; i--) {
                int index = order[i];
                suffix += direct.divide(a[index] - next, i + 1);
                result[index] = suffix;
                next = a[index];
            }
            sumB = Math.max(sumB, stage("reserve").nonNegative(best));
        }
        for (int i = 0; i < count; i++) {
            double directed = tier == 1 ? focus.product(focused, result[i])
                    : direct.divide(focus.product(focused, a[i]), sumA);
            double explored = explore.divide(search.product(searched, b[i]), sumB);
            result[i] = directed + explored;
            if (!Double.isFinite(result[i])) {
                throw new HybridValidationException(HybridNode.RESOURCE, "$.rules.formula", "同阶分配份额溢出。", null);
            }
        }
        return result;
    }

    /** @return 繁花影响新物种的保留比例 */
    public double bloom(boolean flowering) {
        return flowering ? bloomRetention : plainRetention;
    }

    private static Expression compile(HybridNode reader, String... variables) {
        var root = parse(reader, List.of(variables));
        if (root.flag) {
            throw reader.error("阶段输出必须为数值。");
        }
        return root;
    }

    /**
     * 仅以原始参考列求组内参考倍率。没有实际目标的阶不参与参考总额。
     *
     * @param tier 普通目标阶位
     * @param scores 同阶参考分子，降序排列，已按不同亲本各扣除一次同需求向量
     * @return 尚未折算默认基础率和亲本倍率的参考合计
     */
    public double referenceTotal(int tier, double[] scores) {
        if (scores.length == 0) {
            return 0;
        }
        double best = scores[0] / 20000;
        double ratio = 1;
        if (tier == 1) {
            double sum = 0;
            for (double score : scores) {
                sum += stage("explore").nonNegative(score / 20000);
            }
            var reserve = stage("reserve");
            ratio = Math.min(1, reserve.divide(sum, reserve.nonNegative(best)));
        }
        return stage("focus").nonNegative(best) + stage("search").nonNegative(best) * ratio;
    }

    /**
     * 每种只用自己的分数替代参考首项，不改变其他候选的分母。无参考时探索以满分权重归一化。
     *
     * @param tier 目标阶位
     * @param score 目标的整数吻合分子
     * @param scores 同阶降序参考分子
     * @return 目标在竞争前的普通分配倍率
     */
    public double referenceShare(int tier, double score, double[] scores) {
        var direct = stage("direct");
        var explore = stage("explore");
        double highest = scores.length == 0 ? score : Math.max(score, scores[0]);
        double best = highest / 20000;
        double directed = stage("focus").nonNegative(best);
        double explored = explore.product(stage("search").nonNegative(best), explore.nonNegative(score / 20000));
        if (scores.length == 0) {
            return directed + explore.divide(explored, explore.nonNegative(1));
        }
        double target = direct.nonNegative((highest - score) / 20000);
        double[] weights = new double[scores.length];
        double sumDirect = 0;
        double sumExplore = 0;
        for (int i = 0; i < scores.length; i++) {
            double units = i == 0 ? highest : scores[i];
            weights[i] = direct.nonNegative((highest - units) / 20000);
            sumDirect += weights[i];
            sumExplore += explore.nonNegative(units / 20000);
        }
        if (!Double.isFinite(sumDirect) || !Double.isFinite(sumExplore)) {
            throw new HybridValidationException(HybridNode.RESOURCE, "$.rules.reference", "参考权重合计溢出。", null);
        }
        if (tier == 1) {
            Arrays.sort(weights);
            double portion = 0;
            double last = 0;
            for (int i = 0; i < weights.length; i++) {
                double current = Math.min(target, weights[i]);
                portion += (current - last) / (weights.length - i);
                last = current;
            }
            directed = direct.product(directed, portion);
            sumExplore = Math.max(sumExplore, stage("reserve").nonNegative(best));
        } else {
            directed = direct.divide(direct.product(directed, target), sumDirect);
        }
        return directed + explore.divide(explored, sumExplore);
    }

    /** @return 是否能按标准表达式向玩家说明定向加成 */
    public boolean additiveWeight() {
        return additiveWeight;
    }

    /** 在装配阶段递归核验完整语法，两条分支均检查类型和可见变量。 */
    private static Expression parse(HybridNode reader, List<String> variables) {
        var value = reader.node();
        String path = reader.path();
        if (value.isNumber()) {
            double number = reader.constant();
            return new Expression(path, false, true, args -> number);
        }
        if (value.isString()) {
            String variable = reader.text();
            int index = variables.indexOf(variable);
            if (index < 0) {
                throw reader.error("本阶段没有变量 " + variable);
            }
            return new Expression(path, FLAGS.contains(variable), false, args -> args[index]);
        }
        if (!value.isArray() || value.isEmpty()) {
            throw reader.error("需要常量、变量或前缀表达式。");
        }
        String operator = reader.at(0).text();
        int arity = switch (operator) {
            case "ln" -> 1;
            case "+", "-", "*", "/", "pow", "min", "<=" -> 2;
            case "if" -> 3;
            default -> throw reader.error("不支持的运算符：" + operator);
        };
        if (value.size() != arity + 1) {
            throw reader.error(operator + " 应有 " + arity + " 个参数。");
        }
        var first = parse(reader.at(1), variables);
        if (operator.equals("if")) {
            var yes = parse(reader.at(2), variables);
            var no = parse(reader.at(3), variables);
            if (!first.flag || yes.flag != no.flag) {
                throw reader.error("if 需要布尔条件和同类型的两个分支。");
            }
            return new Expression(path, yes.flag, first.fixed && yes.fixed && no.fixed, args -> first.evaluate(args) == 1
                    ? yes.evaluate(args) : no.evaluate(args));
        }
        if (first.flag) {
            throw reader.error("运算参数必须是数值。");
        }
        if (operator.equals("ln")) {
            var values = new ConcurrentHashMap<Double, Double>();
            return new Expression(path, false, first.fixed, args ->
                    values.computeIfAbsent(first.evaluate(args), HybridMath::ln));
        }
        var second = parse(reader.at(2), variables);
        if (second.flag) {
            throw reader.error("运算参数必须是数值。");
        }
        boolean fixed = first.fixed && second.fixed;
        if (operator.equals("pow")) {
            // 非平凡的动态幂也按本代预检遇到的参数复用。平方及单位指数无需键或查表。
            var values = new ConcurrentHashMap<Inputs, Double>();
            return new Expression(path, false, fixed, args -> {
                double a = first.evaluate(args);
                double b = second.evaluate(args);
                if (b == 0 || b == 1 || b == 2) {
                    return HybridMath.pow(a, b);
                }
                return values.computeIfAbsent(new Inputs(a, b), key -> HybridMath.pow(key.left, key.right));
            });
        }
        return new Expression(path, operator.equals("<="), fixed, args -> {
            double a = first.evaluate(args);
            double b = second.evaluate(args);
            return switch (operator) {
                case "+" -> a + b;
                case "-" -> a - b;
                case "*", "/" -> {
                    double result = operator.equals("*") ? a * b : a / b;
                    if (result == 0 && a != 0 && b != 0) {
                        throw new ArithmeticException("非零乘除结果下溢。");
                    }
                    yield result;
                }
                case "min" -> Math.min(a, b);
                case "<=" -> a <= b ? 1 : 0;
                default -> throw new IllegalStateException("未知的已编译运算。");
            };
        });
    }

    /**
     * 双参数运算的完整输入。比较原始数值，不按显示精度合并。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Inputs(double left, double right) {
    }

    /**
     * 相同阶差可复用的保留率输入，升阶和非升阶分别缓存。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Gap(boolean up, double factor, int distance) {
    }

    /**
     * 一次求值只在根节点构造参数，子表达式共用只读数组。
     * 常量子树在准备阶段首次命中时折叠，避免提前执行未选中的无效分支。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.9.0
     */
    private static final class Expression {
        private final String path;
        private final boolean flag;
        private final boolean fixed;
        private final ToDoubleFunction<double[]> operation;
        private volatile double folded = Double.NaN;

        private Expression(String path, boolean flag, boolean fixed, ToDoubleFunction<double[]> operation) {
            this.path = path;
            this.flag = flag;
            this.fixed = fixed;
            this.operation = operation;
        }

        double evaluate(double... args) {
            if (fixed && !Double.isNaN(folded)) {
                return folded;
            }
            double result;
            try {
                result = operation.applyAsDouble(args);
            } catch (ArithmeticException failure) {
                throw new HybridValidationException(HybridNode.RESOURCE, path, failure.getMessage(), failure);
            }
            if (!Double.isFinite(result)) {
                throw new HybridValidationException(HybridNode.RESOURCE, path, "出现除零或非有限运算。", null);
            }
            if (fixed) {
                folded = result;
            }
            return result;
        }

        double nonNegative(double... args) {
            double value = evaluate(args);
            if (value < 0) {
                throw new HybridValidationException(HybridNode.RESOURCE, path, "加成或权重不能为负数。", null);
            }
            return value;
        }

        /** 组内乘法与表达式乘法使用相同的非零下溢判定。 */
        double product(double left, double right) {
            double value = left * right;
            if (!Double.isFinite(value) || value == 0 && left != 0 && right != 0) {
                throw new HybridValidationException(HybridNode.RESOURCE, path, "分配乘积溢出或下溢。", null);
            }
            return value;
        }

        /** 归一化分母可能来自权重累加，须在除法前排除累加溢出。 */
        double divide(double numerator, double denominator) {
            if (!(denominator > 0) || !Double.isFinite(denominator)) {
                throw new HybridValidationException(HybridNode.RESOURCE, path, "分母必须为正有限数。", null);
            }
            double value = numerator / denominator;
            if (!Double.isFinite(value) || value == 0 && numerator != 0) {
                throw new HybridValidationException(HybridNode.RESOURCE, path, "分配商溢出或下溢。", null);
            }
            return value;
        }

        double probability(double... args) {
            double value = nonNegative(args);
            if (value > 1) {
                throw new HybridValidationException(HybridNode.RESOURCE, path, "概率或保留比例超过 1。", null);
            }
            return value;
        }
    }
}
