package org.zexnocs.teaneko.core.command;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.exception.CommandDataTypeMismatchException;
import org.zexnocs.teaneko.core.command.metadata.CommandArgumentPlan;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 验证执行与补全对客户端数据的继承关系采用相同的检查。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
class CommandInheritanceTest {
    private final CommandArgumentProcessor processor = new CommandArgumentProcessor(
            mock(ILogger.class), new CommandArgumentTypeHandlerRegistry(List.of()));

    @Test
    void acceptsSubtypeAndRejectsIncompatibleClientBeforeMatching() throws Exception {
        var plan = new CommandArgumentPlan(getClass().getDeclaredMethod("numeric", CommandData.class, String.class));
        var accepted = CommandData.builder().rawData(42).build();
        var rejected = CommandData.builder().rawData("其他客户端").build();
        String[] args = {"abc"};

        assertArrayEquals(new Object[]{accepted, "abc"}, processor.process(plan, args, accepted));
        assertEquals(1, processor.findCompletionParameters(plan, null, accepted).size());
        assertThrows(CommandDataTypeMismatchException.class, () -> processor.process(plan, args, rejected));
        assertThrows(CommandDataTypeMismatchException.class,
                () -> processor.findCompletionParameters(plan, null, rejected));
    }

    private void numeric(CommandData<Number> data, String value) {
    }
}
