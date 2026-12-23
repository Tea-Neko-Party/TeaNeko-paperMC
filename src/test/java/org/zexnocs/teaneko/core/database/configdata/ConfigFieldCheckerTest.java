package org.zexnocs.teaneko.core.database.configdata;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.database.configdata.api.IConfigFieldChecker;
import org.zexnocs.teaneko.core.database.configdata.api.default_config.BooleanDefaultConfigData;
import org.zexnocs.teaneko.core.database.configdata.exception.ConfigFieldCheckerFailureException;
import org.zexnocs.teaneko.core.database.configdata.interfaces.IConfigDataGetService;
import org.zexnocs.teaneko.core.database.configdata.scanner.ConfigFieldCheckerScanner;
import org.zexnocs.teaneko.core.database.configdata.scanner.ConfigManager;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过写入入口验证配置检查器的选择和失败处理。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class ConfigFieldCheckerTest {
    private final IBeanScanner beans = mock(IBeanScanner.class);
    private final ConfigFieldCheckerScanner scanner = new ConfigFieldCheckerScanner(beans);

    @Test
    void rejectsWritesIfDeclaredCheckerIsUnavailableOrRejectsValue() {
        var reads = mock(IConfigDataGetService.class);
        var writes = mock(ConfigDataRegisterService.class);
        var service = new ConfigDataSetService(reads, mock(ILogger.class), mock(ObjectMapper.class), scanner, writes);
        var manager = mock(ConfigManager.class);
        doReturn(RequiredChecker.class).when(manager).fieldChecker();
        var config = new BooleanDefaultConfigData();
        when(reads.getConfigData(manager, "key")).thenReturn(Optional.of(config));
        assertThrows(IllegalStateException.class, () -> service.setRuleConfigField(manager, "key", "value", "true"));

        scanner.init();
        assertThrows(IllegalStateException.class, () -> service.setRuleConfigField(manager, "key", "value", "true"));

        IConfigFieldChecker proxy = mock(IConfigFieldChecker.class);
        when(proxy.isValid("value", "true")).thenReturn("拒绝修改");
        when(beans.getBeansOfType(IConfigFieldChecker.class)).thenReturn(Map.of("proxy", proxy));
        doReturn(RequiredChecker.class).when(beans).getBeanClass(proxy, IConfigFieldChecker.class);
        scanner.reload();
        assertSame(proxy, scanner.get(RequiredChecker.class));
        var failure = assertThrows(ConfigFieldCheckerFailureException.class,
                () -> service.setRuleConfigField(manager, "key", "value", "true"));
        assertEquals("拒绝修改", failure.getText());
        assertFalse(config.isValue());
        verifyNoInteractions(writes);
    }

    @Test
    void acceptsDefaultMarkerAndStandaloneNoArgChecker() {
        scanner.init();
        assertNull(scanner.get(IConfigFieldChecker.class));
        assertInstanceOf(StandaloneChecker.class, scanner.get(StandaloneChecker.class));
    }

    /**
     * 必须由容器提供的检查器。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record RequiredChecker(String message) implements IConfigFieldChecker {
        @Override
        public String isValid(String field, String value) {
            return message;
        }
    }

    /**
     * 按约定允许无参创建的独立检查器。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public static final class StandaloneChecker implements IConfigFieldChecker {
        @Override
        public String isValid(String field, String value) {
            return "仅用于验证检查器的构造路径。";
        }
    }
}
