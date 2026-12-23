package org.zexnocs.teaneko.core.command.metadata;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.DefaultValue;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.WildcardType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 在注册时解析指令参数。执行与补全共享同一份声明，调用数据和匹配进度只属于当次请求。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class CommandArgumentPlan {
    private final List<Argument> arguments;

    /**
     * 逆序统计每个位置之后的普通参数数目，保留默认值和变长参数的原有取值顺序。
     *
     * @param method 指令方法
     */
    public CommandArgumentPlan(Method method) {
        Parameter[] parameters = method.getParameters();
        var compiled = new Argument[parameters.length];
        int followingScalars = 0;
        for (int index = parameters.length - 1; index >= 0; index--) {
            var parameter = parameters[index];
            Class<?> type = parameter.getType();
            boolean list = List.class.isAssignableFrom(type);
            boolean context = CommandData.class.isAssignableFrom(type);
            Class<?> valueType = type;
            Class<?> contextType = null;
            if (list || context) {
                var generic = parameter.getParameterizedType() instanceof ParameterizedType declared
                        ? declared.getActualTypeArguments()[0] : null;
                if (list) {
                    valueType = generic instanceof Class<?> element ? element : String.class;
                } else if (generic instanceof Class<?> expected) {
                    contextType = expected;
                } else if (generic instanceof WildcardType wildcard && wildcard.getLowerBounds().length == 0
                        && wildcard.getUpperBounds()[0] instanceof Class<?> bound) {
                    contextType = bound;
                }
            }
            var defaultValue = parameter.getAnnotation(DefaultValue.class);
            var constants = new LinkedHashMap<String, Enum<?>>();
            if (valueType.isEnum()) {
                for (Object value : valueType.getEnumConstants()) {
                    var constant = (Enum<?>) value;
                    constants.put(constant.name(), constant);
                }
            }
            compiled[index] = new Argument(parameter, index, valueType, list, context, contextType,
                    defaultValue == null ? null : defaultValue.value(), followingScalars, constants);
            if (!list && !context) {
                followingScalars++;
            }
        }
        arguments = List.of(compiled);
    }

    /**
     * @return 按方法声明顺序排列的不可变参数列表
     */
    public List<Argument> arguments() {
        return arguments;
    }

    /**
     * 单个声明位置的预解析信息。列表以元素类型查找处理器，指令上下文不占用用户输入。
     *
     * @param parameter 原始声明，供扩展在初始化时读取注解
     * @param index 方法参数索引
     * @param valueType 普通参数类型或列表元素类型
     * @param list 是否接收列表
     * @param context 是否接收当前指令上下文
     * @param contextType 可接收的客户端类型，缺失或无法解析时为空
     * @param defaultValue 默认文本，执行时结合当前客户端转换
     * @param followingScalars 后续普通参数个数
     * @param enumValues 枚举名与常量的映射
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public record Argument(Parameter parameter, int index, Class<?> valueType, boolean list, boolean context,
                           @Nullable Class<?> contextType, @Nullable String defaultValue, int followingScalars,
                           Map<String, Enum<?>> enumValues) {
        public Argument {
            enumValues = Map.copyOf(enumValues);
        }
    }
}
