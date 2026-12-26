package org.zexnocs.teaneko.mc.feature.breeding.config;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToDoubleFunction;

/**
 * 将前缀表达式编译为限定变量的纯数值节点。布尔量只用于比较和分支，未命中的分支不求值。
 * 这里只定义阶段和运算语义，具体常数、曲线及门槛来自共享文件。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class HybridFormula {
    /** 数值语义随实现升级，与配置的原始字节摘要分开核对。 */
    public static final String ALGORITHM = "teaneko.hybrid.numeric/1";
    private static final Set<String> FLAGS = Set.of("poor", "bloom", "higherGap");
    private final Expression x;
    private final Expression initial;
    private final Expression sprout;
    private final Expression base;
    private final Expression fitness;
    private final Expression mutable;
    private final Expression weight;
    private final boolean additiveWeight;
    private final Expression retention;
    private final double plainRetention;
    private final double bloomRetention;
    private final ConcurrentHashMap<Integer, Double> initialRates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Double> tierRates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Inputs, Double> factors = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Gap, Double> retentions = new ConcurrentHashMap<>();

    HybridFormula(HybridNode formulas) {
        formulas.fields("x", "r0", "r", "B", "F", "U", "q", "R", "h");
        x = compile(formulas.get("x"), "L");
        initial = compile(formulas.get("r0"), "x");
        sprout = compile(formulas.get("r"), "r0", "A", "poor", "bloom");
        base = compile(formulas.get("B"), "t");
        fitness = compile(formulas.get("F"), "S", "threshold");
        mutable = compile(formulas.get("U"), "E", "N");
        var strength = formulas.get("q");
        weight = compile(strength, "H", "B", "D", "U", "F");
        // 仅在准确识别此语法树时才允许教程解释为每级相加。自定义写法仍照常执行。
        additiveWeight = strength.node().toString().equals("""
                ["*",["+",["+","H",["*","B","D"]],["*","B","U"]],"F"]""");
        retention = compile(formulas.get("R"), "higherGap", "F", "d");
        var bloom = compile(formulas.get("h"), "bloom");
        plainRetention = bloom.probability(0);
        bloomRetention = bloom.probability(1);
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
        return factors.computeIfAbsent(new Inputs(score, threshold), key -> fitness.probability(key.left, key.right));
    }

    /** @return 最高层每个目标获得的易变相对加成 */
    public double mutable(int level, int count) {
        return mutable.nonNegative(level, count);
    }

    /** @return 尚未参加组限与总限的原始分配权重 */
    public double weight(double hybrid, double rate, double boost, double bonus, double factor) {
        return weight.nonNegative(hybrid, rate, boost, bonus, factor);
    }

    /** @return 计算阶差后保留的比例 */
    public double retention(boolean higherGap, double factor, int distance) {
        return retentions.computeIfAbsent(new Gap(higherGap, factor, distance),
                key -> retention.probability(key.up ? 1 : 0, key.factor, key.distance));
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

    /** @return 是否能将定向和易变准确解释为基于基础率的两项加成 */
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
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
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
                throw new IllegalArgumentException(HybridNode.RESOURCE + " " + path + " " + failure.getMessage(),
                        failure);
            }
            if (!Double.isFinite(result)) {
                throw new IllegalArgumentException(HybridNode.RESOURCE + " " + path + " 出现除零或非有限运算。");
            }
            if (fixed) {
                folded = result;
            }
            return result;
        }

        double nonNegative(double... args) {
            double value = evaluate(args);
            if (value < 0) {
                throw new IllegalArgumentException(HybridNode.RESOURCE + " " + path + " 加成或权重不能为负数。");
            }
            return value;
        }

        double probability(double... args) {
            double value = nonNegative(args);
            if (value > 1) {
                throw new IllegalArgumentException(HybridNode.RESOURCE + " " + path + " 概率或保留比例超过 1。");
            }
            return value;
        }
    }
}
