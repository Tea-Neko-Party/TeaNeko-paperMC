package org.zexnocs.teaneko.mc.core.command.completion;

import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.util.Pair;
import org.zexnocs.teaneko.core.command.CommandArgumentProcessor;
import org.zexnocs.teaneko.core.command.CommandArgumentTypeHandlerRegistry;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandConverter;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.*;
import org.zexnocs.teaneko.mc.core.command.completion.api.CommandComplete;
import org.zexnocs.teaneko.mc.core.command.completion.api.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.command.completion.api.IFoliaCommandArgumentTypeHandler;
import org.zexnocs.teaneko.mc.core.command.completion.api.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandIntrospectionUtils;

import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证 Folia 自动补全服务对注解、类型、权限和前缀的统一处理。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since paperMC-1.0.0alpha
 * @version MC-1.9.0
 */
class FoliaCommandCompletionServiceTest {
    private final TestValueTypeHandler typeHandler = new TestValueTypeHandler();
    private final TestCompletionProvider explicitProvider = new TestCompletionProvider();
    private CommandSender sender;
    private CommandMapData commandMapData;
    private FoliaCommandCompletionService completionService;

    /**
     * 构造每个测试共用的 Folia 与 Core 替身。
     */
    @BeforeEach
    void setUp() throws Exception {
        sender = mock(CommandSender.class);
        when(sender.getName()).thenReturn("测试发送者");

        IBeanScanner beanScanner = mock(IBeanScanner.class);
        when(beanScanner.getBeansOfType(IFoliaCommandCompletionProvider.class))
                .thenReturn(Map.of("testCompletionProvider", explicitProvider));
        doReturn(TestCompletionProvider.class)
                .when(beanScanner)
                .getBeanClass(explicitProvider);

        ILogger logger = mock(ILogger.class);
        CommandArgumentTypeHandlerRegistry registry =
                new CommandArgumentTypeHandlerRegistry(List.of(typeHandler));
        CommandArgumentProcessor argumentProcessor = new CommandArgumentProcessor(logger, registry);
        completionService = createCompletionService(
                beanScanner,
                argumentProcessor,
                registry,
                logger
        );
        commandMapData = createCommandMapData();
        completionService.prepareCommand(
                commandMapData,
                FoliaCommandIntrospectionUtils.getMinecraftSubCommandMetadata(TestCommand.class)
        );
    }

    /**
     * 验证静态、显式、特殊类型、布尔和枚举候选均由中央服务生成。
     */
    @Test
    void shouldCombineEveryCompletionSource() {
        assertEquals(List.of("alpha"), complete("static", "a"));
        assertEquals(List.of("dynamic-one", "dynamic-two"), complete("dynamic", "dynamic-"));
        assertEquals(List.of("typed-one", "typed-two"), complete("typed", "typed-"));
        assertEquals(
                List.of("dynamic-one", "dynamic-two", "static-one", "typed-one", "typed-two"),
                complete("combined", "")
        );
        assertEquals(List.of("static-only"), complete("without-type", ""));
        assertEquals(List.of("false", "true"), complete("boolean", ""));
        assertEquals(List.of("FIRST", "SECOND"), complete("enum", ""));
    }

    /**
     * 验证根补全和深入参数补全都不会泄露无权限子指令。
     */
    @Test
    void shouldHideUnauthorizedSubCommandsAndCandidates() {
        List<String> root = complete("");
        assertFalse(root.contains("admin"));
        assertEquals(List.of(), complete("admin", ""));

        when(sender.hasPermission("test.command.admin")).thenReturn(true);
        assertTrue(complete("").contains("admin"));
        assertEquals(List.of("1", "10", "5"), complete("admin", ""));
    }

    /**
     * 验证显式引用但未注册为 Spring Bean 的提供器会阻止指令注册。
     */
    @Test
    void shouldRejectMissingExplicitProvider() {
        IBeanScanner emptyScanner = mock(IBeanScanner.class);
        when(emptyScanner.getBeansOfType(IFoliaCommandCompletionProvider.class))
                .thenReturn(Map.of());
        ILogger logger = mock(ILogger.class);
        CommandArgumentTypeHandlerRegistry registry =
                new CommandArgumentTypeHandlerRegistry(List.of(typeHandler));
        FoliaCommandCompletionService service = createCompletionService(
                emptyScanner,
                new CommandArgumentProcessor(logger, registry),
                registry,
                logger
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.prepareCommand(commandMapData, Map.of())
        );
    }

    @Test
    void closingDuringProviderDiscoveryDoesNotBlockOrRepublishCancelledDefinitions() {
        var scanner = mock(IBeanScanner.class);
        var logger = mock(ILogger.class);
        var registry = new CommandArgumentTypeHandlerRegistry(List.of(typeHandler));
        var service = createCompletionService(
                scanner, new CommandArgumentProcessor(logger, registry), registry, logger);
        doReturn(TestCompletionProvider.class).when(scanner).getBeanClass(explicitProvider);
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            when(scanner.getBeansOfType(IFoliaCommandCompletionProvider.class))
                    .thenAnswer(call -> {
                        worker.submit(service::clear).get(2, TimeUnit.SECONDS);
                        return Map.of("test", explicitProvider);
                    }).thenReturn(Map.of("test", explicitProvider));
            assertThrows(IllegalStateException.class, () -> service.prepareCommand(commandMapData, Map.of()));
            assertTrue(service.complete(mock(FoliaCommandContext.class), commandMapData).isEmpty());
            service.prepareCommand(commandMapData, Map.of());
            verify(scanner, times(2)).getBeansOfType(IFoliaCommandCompletionProvider.class);
        } finally {
            service.clear();
        }
    }

    @Test
    void providerResolutionNeverScansAndRecursiveRegistrationCannotEnterTheCurrentBatch() {
        var scanner = mock(IBeanScanner.class);
        var providers = new FoliaCommandCompletionProviderRegistry(scanner);
        assertThrows(IllegalStateException.class, () -> providers.resolve(TestCompletionProvider.class));
        verifyNoInteractions(scanner);
        doReturn(TestCompletionProvider.class).when(scanner).getBeanClass(explicitProvider);
        when(scanner.getBeansOfType(IFoliaCommandCompletionProvider.class))
                .thenAnswer(call -> {
                    assertThrows(IllegalStateException.class, providers::initialize);
                    return Map.of("test", explicitProvider);
                }).thenReturn(Map.of("test", explicitProvider));
        providers.initialize();
        assertSame(explicitProvider, providers.resolve(TestCompletionProvider.class));
        providers.clear();
        assertThrows(IllegalStateException.class, () -> providers.resolve(TestCompletionProvider.class));
        verify(scanner).getBeansOfType(IFoliaCommandCompletionProvider.class);
    }

    /**
     * 执行一次指定参数序列的补全。
     */
    private List<String> complete(String... args) {
        Command command = TestCommand.class.getAnnotation(Command.class);
        TeaNekoMCCommand minecraftCommand =
                TestCommand.class.getAnnotation(TeaNekoMCCommand.class);
        Set<String> permissions = sender.hasPermission("test.command.admin")
                ? Set.of("test.command.admin")
                : Set.of();
        FoliaCommandActor actor = new FoliaCommandActor(
                null,
                sender.getName(),
                FoliaCommandActor.ActorType.OTHER,
                null,
                message -> CompletableFuture.completedFuture(null)
        );
        FoliaCommandContext context = new FoliaCommandContext(
                actor,
                null,
                command.value()[0],
                "test",
                args,
                command,
                minecraftCommand,
                "mc@测试服务器",
                CommandPermission.ALL,
                permissions,
                List.of(),
                List.of(),
                "MC-1.0.0",
                FoliaCommandFixture.display(TestCommand.class)
        );
        return completionService.complete(context, commandMapData);
    }

    /**
     * 按生产环境的职责组合方式创建补全服务。
     *
     * @param beanScanner Spring Bean 扫描器
     * @param argumentProcessor Core 参数处理器
     * @param registry 参数类型处理器注册表
     * @param logger 日志接口
     * @return 已完成依赖组装的补全服务
     */
    private FoliaCommandCompletionService createCompletionService(
            IBeanScanner beanScanner,
            CommandArgumentProcessor argumentProcessor,
            CommandArgumentTypeHandlerRegistry registry,
            ILogger logger) {
        FoliaCommandCompletionProviderRegistry providerRegistry =
                new FoliaCommandCompletionProviderRegistry(beanScanner);
        FoliaCommandCompletionDefinitionCompiler definitionCompiler =
                new FoliaCommandCompletionDefinitionCompiler(registry, providerRegistry);
        FoliaCommandCompletionCandidateResolver candidateResolver =
                new FoliaCommandCompletionCandidateResolver(
                        argumentProcessor,
                        new FoliaCommandConverter(),
                        logger
                );
        return new FoliaCommandCompletionService(definitionCompiler, candidateResolver);
    }

    /**
     * 从测试指令类构造 Core 扫描器等价的映射数据。
     */
    private CommandMapData createCommandMapData() throws Exception {
        TestCommand commandBean = new TestCommand();
        Method defaultMethod = TestCommand.class.getDeclaredMethod(
                "defaultCommand",
                CommandData.class,
                String.class
        );
        Map<String, Pair<SubCommand, Method>> subCommands = new LinkedHashMap<>();
        for (Method method : TestCommand.class.getDeclaredMethods()) {
            SubCommand annotation = method.getAnnotation(SubCommand.class);
            if (annotation == null) {
                continue;
            }
            for (String name : annotation.value()) {
                subCommands.put(name, Pair.of(annotation, method));
            }
        }
        return CommandMapData.builder()
                .command(commandBean)
                .commandType(TestCommand.class)
                .commandAnnotation(TestCommand.class.getAnnotation(Command.class))
                .defaultCommandMethod(defaultMethod)
                .defaultCommandAnnotation(defaultMethod.getAnnotation(DefaultCommand.class))
                .subCommandMap(subCommands)
                .build();
    }

    /**
     * 提供自动补全测试需要的各种参数声明。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    @Command(
            value = "/test",
            permission = CommandPermission.ALL,
            scope = CommandScope.ALL,
            supportedClients = FoliaCommandClient.class
    )
    @TeaNekoMCCommand
    private static final class TestCommand {
        @DefaultCommand
        private CompletionStage<Void> defaultCommand(CommandData<FoliaCommandContext> commandData,
                                    @CommandComplete({"default-one"}) String value) {
            return CompletableFuture.completedFuture(null);
        }

        @SubCommand("static")
        private CompletionStage<Void> staticValues(CommandData<FoliaCommandContext> commandData,
                                  @CommandComplete({"alpha", "beta"}) String value) {
            return CompletableFuture.completedFuture(null);
        }

        @SubCommand("dynamic")
        private CompletionStage<Void> dynamicValues(CommandData<FoliaCommandContext> commandData,
                                   @CommandComplete(providers = TestCompletionProvider.class)
                                   String value) {
            return CompletableFuture.completedFuture(null);
        }

        @SubCommand("typed")
        private CompletionStage<Void> typedValues(CommandData<FoliaCommandContext> commandData,
                                 TestValue value) {
            return CompletableFuture.completedFuture(null);
        }

        @SubCommand("combined")
        private CompletionStage<Void> combinedValues(
                CommandData<FoliaCommandContext> commandData,
                @CommandComplete(
                        value = "static-one",
                        providers = TestCompletionProvider.class
                ) TestValue value) {
            return CompletableFuture.completedFuture(null);
        }

        @SubCommand("without-type")
        private CompletionStage<Void> valuesWithoutTypeProvider(
                CommandData<FoliaCommandContext> commandData,
                @CommandComplete(value = "static-only", useTypeProvider = false)
                TestValue value) {
            return CompletableFuture.completedFuture(null);
        }

        @SubCommand("boolean")
        private CompletionStage<Void> booleanValues(CommandData<FoliaCommandContext> commandData,
                                   boolean value) {
            return CompletableFuture.completedFuture(null);
        }

        @SubCommand("enum")
        private CompletionStage<Void> enumValues(CommandData<FoliaCommandContext> commandData,
                                TestMode value) {
            return CompletableFuture.completedFuture(null);
        }

        @SubCommand(value = "admin", permission = CommandPermission.ADMIN)
        @TeaNekoMCSubCommand(permission = "test.command.admin")
        private CompletionStage<Void> adminValues(CommandData<FoliaCommandContext> commandData,
                                 @CommandComplete({"1", "5", "10"}) int value) {
            return CompletableFuture.completedFuture(null);
        }
    }

    /**
     * 表示自动类型补全测试值。
     *
     * @param value 原始值
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    private record TestValue(String value) {
    }

    /**
     * 表示枚举自动补全测试值。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    private enum TestMode {
        FIRST,
        SECOND
    }

    /**
     * 提供显式注解候选值。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    private static final class TestCompletionProvider
            implements IFoliaCommandCompletionProvider {
        /**
         * 返回动态测试候选。
         *
         * @param context 当前参数补全上下文
         * @return 动态候选
         */
        @Override
        public Collection<String> complete(FoliaCommandCompletionContext context) {
            return List.of("dynamic-one", "dynamic-two");
        }
    }

    /**
     * 提供可解析且可自动补全的测试类型。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    private static final class TestValueTypeHandler
            implements IFoliaCommandArgumentTypeHandler<TestValue> {
        /**
         * 获取测试目标类型。
         *
         * @return 测试值类型
         */
        @Override
        public Class<TestValue> targetType() {
            return TestValue.class;
        }

        /**
         * 转换测试值。
         *
         * @param input 原始参数文本
         * @param commandData 当前指令数据
         * @return 测试值
         */
        @Override
        public Optional<TestValue> parse(String input, CommandData<?> commandData) {
            return Optional.of(new TestValue(input));
        }

        /**
         * 返回类型默认候选。
         *
         * @param context 当前参数补全上下文
         * @return 类型候选
         */
        @Override
        public Collection<String> complete(FoliaCommandCompletionContext context) {
            return List.of("typed-one", "typed-two");
        }
    }
}
