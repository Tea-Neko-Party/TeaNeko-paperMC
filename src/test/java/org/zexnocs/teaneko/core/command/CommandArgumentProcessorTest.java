package org.zexnocs.teaneko.core.command;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.DefaultValue;
import org.zexnocs.teaneko.core.command.metadata.CommandArgumentPlan;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 验证普通值、默认值和列表的绑定顺序，不需要启动插件或数据库。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
class CommandArgumentProcessorTest {
    private final CommandArgumentProcessor processor = new CommandArgumentProcessor(
            mock(ILogger.class), new CommandArgumentTypeHandlerRegistry(List.of()));
    private final String[] args = {"arg1", "arg2", "123", "456", "true"};
    private final CommandData<String> data = CommandData.<String>builder().args(args).rawData("rawData").build();

    @Test
    void bindsOnlyDeclaredArgumentsAndChecksScalarTypes() throws Exception {
        assertNull(processor.process(plan("invalid"), args, data));
        assertArrayEquals(new Object[]{data, "arg1", "arg2", 123}, processor.process(plan("prefix"), args, data));
        assertArrayEquals(new Object[]{data, "arg1", "arg2", 123, 456, true},
                processor.process(plan("complete"), args, data));
    }

    @Test
    void reservesInputForFollowingParametersBeforeUsingExplicitValues() throws Exception {
        assertArrayEquals(new Object[]{"arg1", "arg2", "123", 456}, processor.process(plan("optional"), args, data));
        assertArrayEquals(new Object[]{"arg1", "arg2", "c", 123, 456, true},
                processor.process(plan("fallback"), args, data));
        assertArrayEquals(new Object[]{"arg1", "arg2", "c", 123, 456, true, List.of()},
                processor.process(plan("withRest"), args, data));
        assertArrayEquals(new Object[]{List.of(args)}, processor.process(plan("all"), args, data));
    }

    @Test
    void reusesPlanAcrossFallbackAndGreedyListBindings() throws Exception {
        var plan = plan("permissions");
        assertArrayEquals(new Object[]{List.of(CommandPermission.ADMIN), true},
                processor.process(plan, new String[]{"true"}, data));
        assertArrayEquals(new Object[]{List.of(CommandPermission.DEFAULT, CommandPermission.ADMIN), false},
                processor.process(plan, new String[]{"DEFAULT", "ADMIN", "false"}, data));
        assertNull(processor.process(plan, new String[]{"未知", "true"}, data));
        assertThrows(UnsupportedOperationException.class, () -> plan.arguments().clear());
    }

    private CommandArgumentPlan plan(String name) {
        return Arrays.stream(getClass().getDeclaredMethods())
                .filter(method -> method.getName().equals(name))
                .findFirst()
                .map(CommandArgumentPlan::new)
                .orElseThrow();
    }

    private void invalid(CommandData<String> data, String a, int b) {
    }

    private void prefix(CommandData<String> data, String a, String b, int c) {
    }

    private void complete(CommandData<String> data, String a, String b, int c, int d, boolean e) {
    }

    private void optional(String a, String b, @DefaultValue("c") String c, int d) {
    }

    private void fallback(String a, String b, @DefaultValue("c") String c, int d, int e, boolean f) {
    }

    private void all(List<String> a) {
    }

    private void withRest(String a, String b, @DefaultValue("c") String c, int d, int e, boolean f, List<String> g) {
    }

    private void permissions(@DefaultValue("ADMIN") List<CommandPermission> values, boolean enabled) {
    }
}
