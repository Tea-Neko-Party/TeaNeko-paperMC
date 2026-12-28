package org.zexnocs.teaneko.mc.core.recipe.sync;

import com.viaversion.viaversion.api.Via;
import io.netty.channel.Channel;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.bridge.IFoliaRecipeBridge;
import org.zexnocs.teaneko.mc.core.recipe.station.FoliaStationService;

import java.util.HashSet;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 将公开的服务端原生配方同步交给配套引导。与需要查阅权限的插件专属目录独立启停。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
@TeaNekoInitializer(dependsOn = FoliaStationService.class)
public final class FoliaRecipeSyncService implements ITeaNekoInitializer {
    private final FoliaRecipeService recipes;
    private final RegistrationSlot<Runnable> binding = new RegistrationSlot<>("原生配方同步", Runnable::run);

    /** @param recipes 已完成编译的专属配方目录 */
    public FoliaRecipeSyncService(FoliaRecipeService recipes) {
        this.recipes = recipes;
    }

    /** 全局初始化时读取开关和公开命名空间。未配套的旧引导保留原生行为。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        if (!Boolean.parseBoolean(System.getProperty("teaneko.recipeSync", "true"))) {
            return;
        }
        var server = plugin.getServer();
        var loader = server.getClass().getClassLoader();
        if (IFoliaRecipeBridge.class.getClassLoader() != loader) {
            return;
        }
        var via = server.getPluginManager().getPlugin("ViaVersion");
        if (via != null && !via.isEnabled()) {
            throw new IllegalStateException("ViaVersion 尚未启用，无法判定原生配方的目标协议。");
        }
        binding.register(() -> {
            var published = new HashSet<String>();
            var namespaces = System.getProperty("teaneko.recipeSync.publicNamespaces", "");
            if (!namespaces.isBlank()) {
                for (String raw : namespaces.split(",", -1)) {
                    var value = raw.strip();
                    if (!value.matches("[a-z0-9_.-]+")) {
                        throw new IllegalArgumentException("无效的公开配方命名空间：" + value);
                    }
                    published.add(value);
                }
            }
            var reserved = recipes.entries().keySet().stream().map(NamespacedKey::toString)
                    .collect(Collectors.toUnmodifiableSet());
            try {
                var bridges = ServiceLoader.load(IFoliaRecipeBridge.class, loader).iterator();
                if (!bridges.hasNext()) {
                    throw new IllegalStateException("未找到原生配方引导。");
                }
                var bridge = bridges.next();
                if (bridges.hasNext() || bridge.getClass().getClassLoader() != loader) {
                    throw new IllegalStateException("原生配方引导不唯一或来自其他类加载器。");
                }
                return bridge.bind(reserved, Set.copyOf(published),
                        via == null ? null : FoliaRecipeSyncService::viaProtocol);
            } catch (ServiceConfigurationError | LinkageError failure) {
                throw new IllegalStateException("无法连接配套的原生配方引导。", failure);
            }
        });
    }

    /** 握手可能已被 Via 改写。只有同账号且同一条网络通道才能提供当前玩家的真实协议。 */
    private static int viaProtocol(UUID id, Channel channel) {
        var connection = Via.getManager().getConnectionManager().getServerConnection(id);
        if (connection == null || connection.getChannel() != channel) {
            return -1;
        }
        var info = connection.getProtocolInfo();
        return id.equals(info.getUuid()) ? info.protocolVersion().getVersion() : -1;
    }

    /** 先撤回原生配方，再由工作站撤销动态配方。 */
    @Override
    public void close() {
        binding.close();
    }
}
