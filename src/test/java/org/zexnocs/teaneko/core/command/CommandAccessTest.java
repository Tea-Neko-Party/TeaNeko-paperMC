package org.zexnocs.teaneko.core.command;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.actuator.task.result.EmptyTaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.core.command.easydata.CommandEasyDataObject;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyData;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过指令模块的数据入口验证权限包与作用域的读写坐标和优先级。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
class CommandAccessTest {
    private final Map<List<String>, Boolean> records = new HashMap<>();
    private final Command declaration = Restricted.class.getAnnotation(Command.class);
    private final CommandData<String> request = request("甲", "用户");

    @Test
    void permissionRoundTripIsScopedAndDenialWinsOverAnExplicitGrant() throws Exception {
        records.put(List.of("command.permission.enable", "甲@测试包", "用户"), true);
        var permissions = new CommandPermissionManager(storage());
        assertFalse(permissions.hasPermission(declaration, request));
        permissions.addPermission("用户", "甲", "测试包").toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(permissions.hasPermission(declaration, request));
        assertEquals(Boolean.TRUE, records.get(List.of("command.permission.enable", "测试包", "甲@用户")));
        assertFalse(permissions.hasPermission(declaration, request("乙", "用户")));
        assertFalse(permissions.hasPermission(declaration, request("甲", "他人")));

        permissions.banPermission("用户", "甲", "测试包").toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(permissions.hasPermission(declaration, request));
        permissions.unbanPermission("用户", "甲", "测试包").toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(permissions.hasPermission(declaration, request));
        permissions.removePermission("用户", "甲", "测试包").toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(permissions.hasPermission(declaration, request));
    }

    @Test
    void independentContextsKeepTheirOwnScopeAndPermissionFlags() throws Exception {
        var storage = storage();
        var permissions = new CommandPermissionManager(storage);
        var scopes = new CommandScopeManager(storage);
        IEasyDataService otherStorage = mock();
        when(otherStorage.getEasyData(any(), anyString())).thenReturn(mock(IEasyDataDto.class));
        var otherPermissions = new CommandPermissionManager(otherStorage);
        var otherScopes = new CommandScopeManager(otherStorage);

        assertFalse(scopes.inScope(declaration, request));
        scopes.setScopeAllowed("/restricted", "甲", true).toCompletableFuture().get(1, TimeUnit.SECONDS);
        permissions.addPermission("用户", "甲", "测试包").toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(scopes.inScope(declaration, request));
        assertTrue(permissions.hasPermission(declaration, request));
        assertFalse(otherScopes.inScope(declaration, request));
        assertFalse(otherPermissions.hasPermission(declaration, request));
        assertFalse(scopes.inScope(declaration, request("乙", "用户")));

        scopes.setScopeBanned("/restricted", "甲", true).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(scopes.inScope(declaration, request));
        scopes.setScopeBanned("/restricted", "甲", false).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(scopes.inScope(declaration, request));
        scopes.setScopeAllowed("/restricted", "甲", false).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(scopes.inScope(declaration, request));
    }

    private CommandData<String> request(String scope, String user) {
        return CommandData.<String>builder().rawData("输入").clientClass(ICommandClient.class)
                .scope(CommandScope.GROUP).scopeId(scope).senderId(user).permission(CommandPermission.MEMBER).build();
    }

    /** 用实际命名空间、目标和键保存成功提交的写入，观察同一入口随后能否读回。 */
    private IEasyDataService storage() {
        ILogger logger = mock();
        IEasyDataService service = mock();
        when(service.getEasyData(any(), anyString())).thenAnswer(request -> {
            IEasyData data = request.getArgument(0);
            String target = request.getArgument(1);
            assertEquals(CommandEasyDataObject.class, data.getEntityClass());
            var namespace = data.getNamespace();
            IEasyDataDto dto = mock();
            when(dto.getBoolean(anyString())).thenAnswer(call ->
                    records.getOrDefault(List.of(namespace, target, call.getArgument(0, String.class)), false));
            when(dto.getTaskConfig(anyString())).thenAnswer(call -> {
                IEasyDataDtoTaskConfig task = mock();
                var pending = new HashMap<List<String>, Boolean>();
                when(task.setBoolean(anyString(), anyBoolean())).thenAnswer(write -> {
                    pending.put(List.of(namespace, target, write.getArgument(0, String.class)), write.getArgument(1));
                    return task;
                });
                when(task.pushWithFuture()).thenAnswer(submit -> {
                    records.putAll(pending);
                    return new TaskFuture<>(logger, call.getArgument(0),
                            CompletableFuture.completedFuture(EmptyTaskResult.INSTANCE));
                });
                return task;
            });
            return dto;
        });
        return service;
    }

    /**
     * 需要额外授权才允许成员及群组访问的测试声明。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Command(value = "/restricted", permission = CommandPermission.ADMIN, permissionPackage = "测试包",
            scope = CommandScope.PRIVATE)
    static class Restricted {
    }
}
