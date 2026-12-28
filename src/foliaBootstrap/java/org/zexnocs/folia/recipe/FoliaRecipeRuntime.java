package org.zexnocs.folia.recipe;

import io.netty.channel.Channel;
import io.papermc.paper.configuration.GlobalConfiguration;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.jspecify.annotations.Nullable;
import org.spigotmc.SpigotConfig;
import org.zexnocs.teaneko.mc.core.recipe.bridge.IFoliaRecipeBridge;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToIntBiFunction;

/**
 * 在工作站完成登记及原生配方广播前发布同代的只读正文。网络线程只核对连接、协议及原版包的代次标记。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
public final class FoliaRecipeRuntime implements IFoliaRecipeBridge {
    private static final System.Logger LOGGER = System.getLogger(FoliaRecipeRuntime.class.getName());
    private static final AtomicReference<Binding> ACTIVE = new AtomicReference<>();

    /**
     * 会话只保存独立令牌。解绑后旧连接不会持有插件的协议查询函数，也不能继承新一轮资格。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Binding(Object token, Set<String> reserved, Set<String> publicNamespaces, Set<Identifier> serializers,
                           @Nullable ToIntBiFunction<UUID, Channel> protocol, AtomicReference<Snapshot> snapshot) {
    }

    /**
     * #31 每次最终化都会新建两份对象，原版初发与广播包原样引用它们。仅比较身份，不跨线程读内容。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Snapshot(WeakReference<Object> properties, WeakReference<Object> stonecutting,
                            Map<Integer, FoliaRecipePayload> targets) {
        boolean matches(Object sets, Object cutters) {
            return properties.refersTo(sets) && stonecutting.refersTo(cutters);
        }
    }

    /** 只接受真实直连或本机可核对的转换连接。上级代理可能再次改变协议，不能按本站握手猜测。 */
    @Override
    public Runnable bind(Set<String> reserved, Set<String> publicNamespaces,
                         @Nullable ToIntBiFunction<UUID, Channel> protocol) {
        var proxies = GlobalConfiguration.get().proxies;
        if (SpigotConfig.bungee || proxies.velocity.enabled || proxies.proxyProtocol) {
            throw new IllegalStateException("代理转发场景无法在本机确认最终客户端协议，已停用原生配方同步。");
        }
        var binding = new Binding(new Object(), Set.copyOf(reserved), Set.copyOf(publicNamespaces),
                Set.copyOf(BuiltInRegistries.RECIPE_SERIALIZER.keySet()), protocol, new AtomicReference<>());
        if (!ACTIVE.compareAndSet(null, binding)) {
            throw new IllegalStateException("原生配方同步已绑定。");
        }
        try {
            refresh(MinecraftServer.getServer());
            return () -> ACTIVE.compareAndSet(binding, null);
        } catch (RuntimeException | Error failure) {
            ACTIVE.compareAndSet(binding, null);
            throw failure;
        }
    }

    /**
     * 仅在服务端生命周期及 #31 的原版配方发布边界同步取值。注册来源随重载发布，无需在此扫描磁盘。
     * 数据包可覆盖原版键，故核对当前生效值、原始值和来源。运行时添加、同名替换和插件声明均不可导出。
     *
     * @param server 即将提供原版同步对象的服务器
     */
    public static void refresh(MinecraftServer server) {
        var binding = ACTIVE.get();
        if (binding == null) {
            return;
        }
        synchronized (binding) {
            try {
                var manager = server.getRecipeManager();
                var properties = manager.getSynchronizedItemProperties();
                var stonecutting = manager.getSynchronizedStonecutterRecipes();
                var previous = binding.snapshot().get();
                if (previous != null && previous.matches(properties, stonecutting)) {
                    return;
                }
                binding.snapshot().set(null);
                var source = server.reloadableRegistries().lookup().lookupOrThrow(Registries.RECIPE);
                if (!(source instanceof Registry<Recipe<?>> registry)) {
                    throw new IllegalStateException("当前配方注册表不提供可核对的来源。");
                }
                var visible = new ArrayList<RecipeHolder<?>>();
                for (var holder : manager.getRecipes()) {
                    var id = holder.id();
                    var key = id.identifier().toString();
                    if (holder.runtimeAddedRecipe() || binding.reserved().contains(key)
                            || registry.getValue(id) != holder.value()) {
                        continue;
                    }
                    var info = registry.registrationInfo(id).orElse(null);
                    if (info == null || !binding.publicNamespaces().contains(id.identifier().getNamespace())
                            && info.knownPackInfo().filter(KnownPack::isVanilla).isEmpty()) {
                        continue;
                    }
                    // 服务端附加的精确组件或动态判定不能降格为只比较原版材料。
                    if (holder.value().placementInfo().ingredients().stream()
                            .anyMatch(ingredient -> ingredient.isExact() || ingredient.stackPredicate != null)) {
                        continue;
                    }
                    visible.add(holder);
                }
                var targets = new HashMap<Integer, FoliaRecipePayload>();
                var access = server.registryAccess();
                if (!visible.isEmpty()) {
                    try {
                        var nativeRecipes = FoliaRecipePayload.encode(access, visible, Map.of());
                        targets.put(777, nativeRecipes);
                        LOGGER.log(System.Logger.Level.INFO, "已生成 26.3 原生配方快照，" + nativeRecipes + "。");
                    } catch (RuntimeException | LinkageError failure) {
                        LOGGER.log(System.Logger.Level.WARNING, "本代 26.3 配方编码失败，保留原版更新。", failure);
                    }
                    if (binding.protocol() != null) {
                        try {
                            var previousVersion = FoliaRecipe262.encode(access, List.copyOf(visible));
                            targets.put(776, previousVersion);
                            LOGGER.log(System.Logger.Level.INFO, "已生成 26.2 原生配方快照，" + previousVersion + "。");
                        } catch (RuntimeException | LinkageError failure) {
                            LOGGER.log(System.Logger.Level.WARNING, "本代 26.2 配方转换失败，保留原版更新。", failure);
                        }
                    }
                }
                if (manager != server.getRecipeManager() || properties != manager.getSynchronizedItemProperties()
                        || stonecutting != manager.getSynchronizedStonecutterRecipes()) {
                    throw new IllegalStateException("原生配方在生成快照期间已切换。");
                }
                binding.snapshot().set(new Snapshot(new WeakReference<>(properties), new WeakReference<>(stonecutting),
                        Map.copyOf(targets)));
            } catch (RuntimeException | LinkageError failure) {
                binding.snapshot().set(null);
                LOGGER.log(System.Logger.Level.WARNING, "无法同步本代原生配方，保留原版更新。", failure);
            }
        }
    }

    /** @return 本次启用的独立令牌，未绑定时为空 */
    static @Nullable Object token() {
        var binding = ACTIVE.get();
        return binding == null ? null : binding.token();
    }

    /** @return 只保留当前启动期可用的序列器名称，连接不能把任意扩展键留在会话中 */
    static Set<Identifier> recognized(Object token, Set<Identifier> offered) {
        var binding = ACTIVE.get();
        if (binding == null || binding.token() != token) {
            return Set.of();
        }
        var known = new HashSet<>(binding.serializers());
        known.retainAll(offered);
        return Set.copyOf(known);
    }

    /**
     * 就在原版更新写出前选择同代正文。安装了 Via 时，缺少当前连接记录不能退回到已改写的握手协议。
     *
     * @return 当前客户端可以完整读取的原生包，无法核实则为空
     */
    static @Nullable ClientboundCustomPayloadPacket select(Object token, UUID id, Channel channel, int handshake,
                                                           Set<Identifier> serializers,
                                                           ClientboundUpdateRecipesPacket update) {
        var binding = ACTIVE.get();
        if (binding == null || binding.token() != token) {
            return null;
        }
        var snapshot = binding.snapshot().get();
        if (snapshot == null || !snapshot.matches(update.itemSets(), update.stonecutterRecipes())) {
            return null;
        }
        int protocol = binding.protocol() == null ? handshake : binding.protocol().applyAsInt(id, channel);
        var target = snapshot.targets().get(protocol);
        if (target == null || binding != ACTIVE.get() || snapshot != binding.snapshot().get()) {
            return null;
        }
        return target.packet(serializers);
    }
}
