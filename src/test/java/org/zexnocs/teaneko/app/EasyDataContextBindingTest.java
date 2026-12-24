package org.zexnocs.teaneko.app;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.app.teauser.TeaUserService;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.database.configdata.ConfigDataRegisterService;
import org.zexnocs.teaneko.core.database.configdata.scanner.ConfigManager;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyDataObject;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证各上下文访问相同命名空间和目标时，用户映射和配置各自使用注入的服务。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
class EasyDataContextBindingTest {
    @Test
    void userMappingUsesItsOwnStorageForTheSamePlatformAccount() {
        var client = mock(ITeaNekoClient.class);
        when(client.getClientId()).thenReturn("mc");
        var firstId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var secondId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        var firstDto = mock(IEasyDataDto.class);
        var secondDto = mock(IEasyDataDto.class);
        when(firstDto.get("player")).thenReturn(firstId.toString());
        when(secondDto.get("player")).thenReturn(secondId.toString());
        var first = new TeaUserService(mock(ILogger.class), mock(ICacheService.class),
                storage("to_teaneko", "mc", firstDto));
        var second = new TeaUserService(mock(ILogger.class), mock(ICacheService.class),
                storage("to_teaneko", "mc", secondDto));

        assertEquals(secondId, second.get(client, "player"));
        assertEquals(firstId, first.get(client, "player"));
    }

    @Test
    void configRegistrationUsesItsOwnStorageForTheSameManager() {
        var manager = mock(ConfigManager.class);
        when(manager.value()).thenReturn("rule");
        var firstDto = mock(IEasyDataDto.class);
        var secondDto = mock(IEasyDataDto.class);
        var first = new ConfigDataRegisterService(mock(ILogger.class), storage("config", "rule", firstDto));
        var second = new ConfigDataRegisterService(mock(ILogger.class), storage("config", "rule", secondDto));

        assertSame(secondDto, second.getDto(manager));
        assertSame(firstDto, first.getDto(manager));
    }

    private static IEasyDataService storage(String namespace, String target, IEasyDataDto dto) {
        IEasyDataService service = mock();
        when(service.getEasyData(argThat(data -> data.getEntityClass() == GeneralEasyDataObject.class
                && namespace.equals(data.getNamespace())), eq(target))).thenReturn(dto);
        return service;
    }
}
