package org.zexnocs.teaneko.core.command;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.core.framework.description.Description;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.regex.PatternSyntaxException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证前缀、正则和帮助索引的发布与失败隔离。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class CommandScannerTest {
    private final IBeanScanner beans = mock(IBeanScanner.class);
    private final CommandScanner scanner = new CommandScanner(beans);
    private final Map<String, Pair<Command, Object>> declarations = new LinkedHashMap<>();

    @Test
    void matchesOneGenerationWithoutRescanningAndKeepsItOnConflict() {
        when(beans.getBeansWithAnnotation(Command.class)).thenReturn(declarations);
        declare("prefix", Command.CommandMode.PREFIX, "/same", "/alias");
        declare("regexp", Command.CommandMode.REGEX, "/.* [0-9]+");
        scanner.init();
        var prefix = scanner.getPrefixCommand("/same");
        var regexp = scanner.getRegexpCommand("/.* [0-9]+");
        assertNotNull(prefix);
        assertNotNull(regexp);
        assertSame(prefix, scanner.getPrefixCommand("/alias"));
        assertEquals(2, scanner.getCommands().size());
        assertSame(prefix, scanner.getCommands().getFirst());
        assertSame(Example.class, prefix.getCommandType());
        assertEquals(1, prefix.getArgumentPlans().size());
        assertThrows(UnsupportedOperationException.class, () -> scanner.getCommands().clear());
        assertThrows(UnsupportedOperationException.class, () -> prefix.getArgumentPlans().clear());
        assertSame(prefix, scanner.match(request("/same", "7")));
        assertSame(regexp, scanner.match(request("/other", "7")));
        assertNull(scanner.match(request("/other", "none")));
        assertThrows(UnsupportedOperationException.class, () -> scanner.getRegexpCommandKeys().clear());
        verify(beans).getBeansWithAnnotation(Command.class);

        declare("duplicate", Command.CommandMode.PREFIX, "/same");
        assertThrows(IllegalStateException.class, scanner::reload);
        assertSame(prefix, scanner.match(request("/same", "7")));
        assertSame(regexp, scanner.match(request("/other", "7")));

        declarations.clear();
        declare("invalid", Command.CommandMode.REGEX, "[");
        assertThrows(PatternSyntaxException.class, scanner::reload);
        assertSame(prefix, scanner.getPrefixCommand("/same"));
        assertSame(regexp, scanner.match(request("/other", "7")));
        declarations.clear();
        scanner.reload();
        assertNull(scanner.getPrefixCommand("/same"));
        assertTrue(scanner.getRegexpCommandKeys().isEmpty());
    }

    @Test
    void invalidRegularExpressionArgumentsCannotReplaceThePublishedIndex() {
        when(beans.getBeansWithAnnotation(Command.class)).thenReturn(declarations);
        declare("prefix", Command.CommandMode.PREFIX, "/ok");
        scanner.init();
        var previous = scanner.getPrefixCommand("/ok");

        var bean = new InvalidRegularExpression();
        var metadata = InvalidRegularExpression.class.getAnnotation(Command.class);
        declarations.put("invalid", IndependentPair.of(metadata, bean));
        doReturn(InvalidRegularExpression.class).when(beans).getBeanClass(bean);
        assertThrows(IllegalStateException.class, scanner::reload);
        assertSame(previous, scanner.getPrefixCommand("/ok"));
        assertNull(scanner.getRegexpCommand(".*"));
    }

    /**
     * 正则指令不能接收位置参数。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Command(value = ".*", mode = Command.CommandMode.REGEX)
    static class InvalidRegularExpression {
        /** @return 仅用于校验声明的同步结果 */
        @DefaultCommand
        public CompletionStage<Void> invalid(String value) {
            return CompletableFuture.completedFuture(null);
        }
    }

    @Test
    void descriptionAliasesShareImmutableSubcommandsAcrossReloads() {
        when(beans.getBeansWithAnnotation(Command.class)).thenReturn(declarations);
        var declaration = declare("help", Command.CommandMode.PREFIX, "/read", "/r");
        scanner.init();
        var descriptions = new CommandDescriptionScanner(scanner);
        descriptions.init();
        var keys = descriptions.getDescriptionDataKeySet();
        var subcommands = descriptions.getDescriptionData(declaration).getSubCommandDescriptionMap();
        assertEquals(1, keys.size());
        assertEquals("说明", subcommands.values().iterator().next().value());
        assertThrows(UnsupportedOperationException.class, keys::clear);
        assertThrows(UnsupportedOperationException.class, subcommands::clear);
        declarations.clear();
        scanner.reload();
        descriptions.reload();
        assertTrue(descriptions.getDescriptionDataKeySet().isEmpty());
        assertEquals(1, keys.size());
    }

    private Command declare(String name, Command.CommandMode mode, String... aliases) {
        var command = mock(Command.class);
        when(command.mode()).thenReturn(mode);
        when(command.value()).thenReturn(aliases);
        var bean = new Example();
        doReturn(Example.class).when(beans).getBeanClass(bean);
        declarations.put(name, IndependentPair.of(command, bean));
        return command;
    }

    private static CommandData<String> request(String body, String argument) {
        return CommandData.<String>builder().body(body).args(new String[]{argument}).rawData(body).build();
    }

    /**
     * 提供带说明和别名的子指令。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Example {
        @SubCommand({"read", "r"})
        @Description("说明")
        public CompletionStage<Void> read() {
            return CompletableFuture.completedStage(null);
        }
    }
}
