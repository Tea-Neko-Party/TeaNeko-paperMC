package org.zexnocs.teaneko;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.app.config.TeaNekoConfigKey;
import org.zexnocs.teaneko.app.utils.TeaNekoScopeService;
import org.zexnocs.teaneko.core.command.easydata.CommandEasyData;
import org.zexnocs.teaneko.core.database.easydata.cleanable.CleanableEasyData;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.debug.DebugEasyData;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 在同一类加载器内交错启停两个 Spring 上下文，检验兼容入口仅指向有效的登记。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class LegacyServiceLifecycleTest {
    @Test
    void closingAnEarlierContainerCannotRevokeNewerBindings() {
        var oldData = mock(IEasyDataService.class);
        var currentData = mock(IEasyDataService.class);
        var user = UUID.randomUUID();
        try (var old = start(oldData, user, "旧");
             var current = start(currentData, user, "新")) {
            old.close();
            GeneralEasyData.of("测试").get("玩家");
            CommandEasyData.of("测试").get("玩家");
            CleanableEasyData.of("测试").get("玩家");
            DebugEasyData.of("测试").get("玩家");
            verify(currentData, times(4)).getEasyData(any(), eq("玩家"));
            verifyNoInteractions(oldData);
            assertEquals("新", new TeaNekoConfigKey(user).getKey());
        }
        assertAll(
                () -> assertThrows(IllegalStateException.class, () -> GeneralEasyData.of("测试")),
                () -> assertThrows(IllegalStateException.class, () -> CommandEasyData.of("测试")),
                () -> assertThrows(IllegalStateException.class, () -> CleanableEasyData.of("测试")),
                () -> assertThrows(IllegalStateException.class, () -> DebugEasyData.of("测试")),
                () -> assertThrows(IllegalStateException.class, () -> new TeaNekoConfigKey(user)));
    }

    private static AnnotationConfigApplicationContext start(IEasyDataService data, UUID user, String scope) {
        var context = new AnnotationConfigApplicationContext();
        try {
            var scopes = mock(TeaNekoScopeService.class);
            when(scopes.getPrivateScopeId(user)).thenReturn(scope);
            context.registerBean(TeaNekoScopeService.class, () -> scopes);
            context.registerBean(IEasyDataService.class, () -> data);
            context.register(GeneralEasyData.class, CommandEasyData.class, CleanableEasyData.class,
                    DebugEasyData.class, TeaNekoConfigKey.class);
            context.refresh();
            return context;
        } catch (RuntimeException | Error failure) {
            context.close();
            throw failure;
        }
    }
}
