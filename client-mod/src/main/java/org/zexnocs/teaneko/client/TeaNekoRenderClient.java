package org.zexnocs.teaneko.client;

import com.google.gson.Gson;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.zexnocs.teaneko.client.menu.LargeMenuClient;
import org.zexnocs.teaneko.client.preview.BlockPreview;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;
import org.zexnocs.teaneko.view.ViewPacketCodec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;

/**
 * 客户端资源、逐格选框和世界绘制入口。资源资格独立于绘制接管，未协商的服务器不建立世界订阅。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.4.0
 * @version MC-1.9.0
 */
public final class TeaNekoRenderClient implements ClientModInitializer, PreparableReloadListener {
    private static final Logger LOGGER = LoggerFactory.getLogger("TeaNeko Render");
    private static final Identifier CATALOG = Identifier.parse(ViewCatalog.RESOURCE);
    // Iris 编译光影时会同步暂停客户端。只计算游戏实际推进的客户端刻，不扣除编译或单帧阻塞时间。
    private static final int PREPARE_TICKS = 20 * 20;
    private static final int RENDER_TICKS = 5 * 20;
    private static @Nullable SelectionOutline outline;

    private static final Identifier MESSAGES = Identifier.parse("teaneko:i18n/zh_cn/render.properties");

    private Properties messages = new Properties();
    private volatile String fingerprint = "";
    private ViewCatalog catalog;
    private String digest;
    private ViewState state;
    private long request;
    private long token;
    private boolean enabled = Boolean.parseBoolean(System.getProperty("teaneko.render.client", "true"));
    private final BlockPreview preview = new BlockPreview(() -> enabled);
    // 从发出 Hello 到撤销订阅都归这一轮连接所有，包含只订阅选框和未收到应答的阶段。
    private @Nullable ClientPacketListener owner;
    private WorldMeshes meshes;
    private boolean fence;
    private boolean active;
    private boolean ready;
    private boolean iris;
    private boolean unknownIris;
    private @Nullable LevelRenderState terrainFrame;
    private boolean failed;
    private boolean local;
    private int prepareTicks;
    private int renderTicks;

    /** @return 当前世界已订阅的逐格选框，原版服务器和断线期间为空 */
    public static @Nullable SelectionOutline outline() {
        return outline;
    }

    /** 将目录读取与客户端资源生命周期绑定。 */
    @Override
    public void onInitializeClient() {
        iris = FabricLoader.getInstance().isModLoaded("iris");
        EarlyPackClient.register(() -> fingerprint);
        preview.register();
        LargeMenuClient.register();
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(CATALOG, this);
        PayloadTypeRegistry.clientboundPlay().register(ViewPayload.TYPE, ViewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ViewPayload.TYPE, ViewPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(ViewPayload.TYPE, (payload, context) ->
                receive(context.client(), payload));
        // DISCONNECT 可来自 Netty。只把事件所属连接交回客户端，排队期间玩家可能已重新进服。
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> client.execute(() -> {
            if (owner == connection) {
                clear(false);
            }
        }));
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear(false));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            if (state != null && level == Minecraft.getInstance().level) {
                state.unload(chunk.getPos().x(), chunk.getPos().z());
            }
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) ->
                dispatcher.register(ClientCommands.literal("teanekorender")
                        .executes(command -> status(command.getSource()))
                        .then(ClientCommands.literal("on").executes(command -> enable(command.getSource(), true)))
                        .then(ClientCommands.literal("off").executes(command -> enable(command.getSource(), false)))));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> clear(false));
        if (iris) {
            LevelRenderEvents.COLLECT_SUBMITS.register(this::collect);
        }
        // 未安装 Iris 时仍只订阅本版本的网格事件。有 Iris 时只消费本帧预先选中的一个通道。
        MeshPass.register(context -> {
            if (!iris || terrainFrame == context.levelState()) {
                terrainFrame = null;
                render(context, WorldMeshes::draw);
            }
        });
    }

    /**
     * 完整材质校验只在资源准备线程执行。清单失效不能中止原版加载，也不阻止使用真实下发的服务器包。
     *
     * @param state 当前资源管理器快照
     * @param background 游戏提供的资源准备执行器
     * @param barrier 本次重载的准备屏障
     * @param game 由游戏串行应用重载结果的执行器
     * @return 本次校验和应用均完成的阶段
     */
    @Override
    public CompletableFuture<Void> reload(SharedState state, Executor background, PreparationBarrier barrier,
                                          Executor game) {
        var manager = state.resourceManager();
        // 准备中的资源不能用于新连接。已登录玩家仍在使用上一帧的资源，同内容重载无需关闭菜单。
        fingerprint = "";
        Minecraft.getInstance().execute(() -> {
            preview.clear();
            clear(true);
            catalog = null;
            digest = null;
        });
        return CompletableFuture.supplyAsync(() -> {
            try {
                return BundledAssets.verify(manager);
            } catch (IOException | RuntimeException failure) {
                LOGGER.warn("无法校验内置资源，保留服务器推包。", failure);
                return "";
            }
        }, background).thenCompose(barrier::wait).thenAcceptAsync(verified -> {
            loadCatalog(manager);
            failed = false;
            if (catalog != null) {
                fingerprint = verified;
            }
        }, game).whenCompleteAsync((unused, failure) -> {
            if (failure != null) {
                fingerprint = "";
            }
            EarlyPackClient.refresh(fingerprint);
            if (!fingerprint.isEmpty()) {
                LOGGER.info("同源内置资源已就绪，指纹 {}。", fingerprint);
            }
        }, game);
    }

    /** 读取实际生效的外观目录和文案，覆盖包与内置包走同一条路径。 */
    private void loadCatalog(ResourceManager manager) {
        // 语言文件随客户端分发，资源包只需覆盖需要调整的键。命令回调不访问文件。
        var nextMessages = new Properties();
        for (var text : manager.getResourceStack(MESSAGES)) {
            try (var reader = text.openAsReader()) {
                var entries = new Properties();
                entries.load(reader);
                nextMessages.putAll(entries);
            } catch (IOException | IllegalArgumentException failure) {
                LOGGER.warn("无法加载本地渲染语言文件，来源为 {}。", text.sourcePackId(), failure);
            }
        }
        messages = nextMessages;
        var resource = manager.getResource(CATALOG);
        if (resource.isEmpty()) {
            return;
        }
        try (var input = resource.get().open()) {
            byte[] bytes = input.readNBytes(16 * 1024 * 1024 + 1);
            if (bytes.length > 16 * 1024 * 1024) {
                throw new IOException("外观目录过大。");
            }
            var next = new Gson().fromJson(new String(bytes, StandardCharsets.UTF_8), ViewCatalog.class);
            digest = ViewCatalog.digest(bytes);
            catalog = next;
            LOGGER.info("已读取 {} 个世界外观，目录摘要 {}。", next.models().size(), digest);
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("无法读取世界外观目录，保留原版展示。", failure);
        }
    }

    /** 关闭本地网格仍保留选框，手动开启时允许重新尝试上次失败的绘制通道。 */
    private int enable(FabricClientCommandSource source, boolean value) {
        enabled = value;
        if (!value) {
            preview.clear();
        }
        failed = false;
        if (!value || !active) {
            clear(true);
        }
        String key = value ? "render.command.on" : "render.command.off";
        source.sendFeedback(Component.literal(messages.getProperty(key, key)));
        return 1;
    }

    private int status(FabricClientCommandSource source) {
        if (active && meshes != null) {
            var template = messages.getProperty("render.status.local", "render.status.local");
            source.sendFeedback(Component.literal(meshes.status(template)));
        } else {
            String key = !enabled ? "render.status.off" : state == null ? "render.status.vanilla"
                    : !local ? "render.status.outline" : "render.status.pending";
            source.sendFeedback(Component.literal(messages.getProperty(key, key)));
        }
        return 1;
    }

    /** 服务端公开通道、资源和世界均就绪时才主动协商，普通服务器没有额外消息。 */
    private void tick(Minecraft client) {
        var connection = client.getConnection();
        if (owner != null && (owner != connection || !owner.isAcceptingMessages())) {
            clear(false);
        }
        if (client.level == null || client.player == null || connection == null
                || !connection.isAcceptingMessages() || catalog == null) {
            return;
        }
        if (!ClientPlayNetworking.canSend(ViewPayload.TYPE)) {
            if (owner != null) {
                clear(false);
            }
            return;
        }
        boolean draw = enabled && !failed && !unknownIris;
        if (owner != null && local != draw) {
            clear(true);
        } else if (prepareTicks > 0 && --prepareTicks == 0) {
            if (state == null) {
                // 无应答时不轮询。同一世界只由资源重载或主动启用重新尝试。
                return;
            }
            clear(true);
            failed = true;
            draw = false;
            LOGGER.warn("等待网格就绪超时，恢复原版展示并保留选框。");
        } else if (active && --renderTicks == 0) {
            clear(true);
            failed = true;
            draw = false;
            LOGGER.warn("世界绘制回调中断，恢复原版展示并保留选框。");
        }
        if (owner == null) {
            local = draw;
            owner = connection;
            prepareTicks = PREPARE_TICKS;
            request = ThreadLocalRandom.current().nextLong();
            send(new IViewPacket.Hello(request, digest));
        }
        if (state != null && meshes == null) {
            state.drain();
        }
    }

    /**
     * 在原版收集物品时读取一次当帧光影状态。切换只影响这一帧的本地提交点，
     * 不清空已上传网格、重订选框或等待服务端重建虚拟展示。
     */
    private void collect(LevelRenderContext context) {
        terrainFrame = null;
        if (meshes == null || unknownIris) {
            return;
        }
        boolean shaders;
        try {
            shaders = IrisApi.getInstance().isShaderPackInUse();
        } catch (LinkageError | RuntimeException failure) {
            unknownIris = true;
            clear(true);
            LOGGER.warn("无法读取当前光影状态，恢复原版展示与选框。", failure);
            return;
        }
        if (shaders) {
            render(context, WorldMeshes::submit);
        } else {
            terrainFrame = context.levelState();
        }
    }

    /** 首批网格全部上传后才应答。服务端确认撤销旧展示前，不提交任何本地绘制。 */
    private <T extends LevelTerrainRenderContext> void render(T context, BiConsumer<WorldMeshes, T> draw) {
        var level = Minecraft.getInstance().level;
        if (state == null || meshes == null || level == null) {
            return;
        }
        try {
            if (meshes.update(level, state) && fence) {
                fence = false;
                ready = true;
                prepareTicks = PREPARE_TICKS;
                send(new IViewPacket.Signal(token, IViewPacket.Action.READY));
            }
            if (active) {
                draw.accept(meshes, context);
                renderTicks = RENDER_TICKS;
            }
        } catch (RuntimeException | LinkageError failure) {
            clear(true);
            failed = true;
            LOGGER.warn("本地网格绘制失败，恢复原版展示并重新订阅选框。", failure);
        }
    }

    /** Fabric 已切回客户端线程。消息只影响本次协商的缓存，世界状态由原版同步。 */
    private void receive(Minecraft client, ViewPayload payload) {
        if (owner == null || owner != client.getConnection() || !owner.isAcceptingMessages()
                || client.level == null || catalog == null) {
            return;
        }
        try {
            var packet = ViewPacketCodec.decode(payload.data(), false);
            if (packet instanceof IViewPacket.Begin begin) {
                if (state == null && prepareTicks > 0 && begin.request() == request) {
                    token = begin.token();
                    state = new ViewState(catalog);
                    prepareTicks = 0;
                    var library = new MeshLibrary(client, catalog, local, iris);
                    outline = new SelectionOutline(state, library::outline);
                    if (local) {
                        meshes = new WorldMeshes(library);
                    } else {
                        send(new IViewPacket.Signal(token, IViewPacket.Action.OUTLINE));
                        LOGGER.info("世界外观使用原版展示，保留逐格模型选框。");
                    }
                }
                return;
            }
            if (state == null || packet.token() != token) {
                return;
            }
            switch (packet) {
                case IViewPacket.Layer layer -> {
                    if (client.level.hasChunk(layer.x(), layer.z()) && client.level.isInsideBuildHeight(layer.y())
                            && state.apply(layer)) {
                        send(new IViewPacket.Repair(token, layer.x(), layer.z()));
                    }
                }
                case IViewPacket.Forget forget -> state.forget(forget);
                case IViewPacket.Signal signal -> {
                    if (signal.action() == IViewPacket.Action.FENCE && meshes != null) {
                        ready = false;
                        fence = true;
                        prepareTicks = PREPARE_TICKS;
                    } else if (signal.action() == IViewPacket.Action.ACTIVATE) {
                        if (meshes == null || !ready || fence) {
                            throw new IllegalArgumentException("网格尚未上传完成，拒绝提前接管。");
                        }
                        active = true;
                        prepareTicks = 0;
                        renderTicks = RENDER_TICKS;
                        LOGGER.info("世界外观已切换到本地绘制。");
                    } else if (signal.action() == IViewPacket.Action.STOP) {
                        clear(false);
                    }
                }
                default -> throw new IllegalArgumentException("意外的外观控制消息。");
            }
        } catch (RuntimeException | LinkageError failure) {
            // 仅选框的协商也失败时保留本轮标识，避免每刻重发未能处理的请求。
            var rejected = local ? null : owner;
            clear(true);
            failed = true;
            owner = rejected;
            LOGGER.warn("世界外观同步失败，保留原版展示。", failure);
        }
    }

    private static void send(IViewPacket packet) {
        ClientPlayNetworking.send(new ViewPayload(ViewPacketCodec.encode(packet)));
    }

    /**
     * 只在客户端线程撤销。先摘下所有会话引用，重复回调和关闭异常都不能留下可用的旧状态。
     * 换世界、网络断开和客户端停机时由原版终结连接，不向后续连接发送旧令牌。
     *
     * @param notify 本地主动撤销时是否通知仍在线的原连接
     */
    private void clear(boolean notify) {
        var previous = owner;
        var previousMeshes = meshes;
        long previousToken = token;
        boolean subscribed = state != null;
        owner = null;
        meshes = null;
        state = null;
        request = 0;
        token = 0;
        terrainFrame = null;
        local = false;
        active = false;
        ready = false;
        fence = false;
        prepareTicks = 0;
        renderTicks = 0;
        outline = null;
        try (previousMeshes) {
            if (notify && subscribed && previous != null && previous == Minecraft.getInstance().getConnection()
                    && previous.isAcceptingMessages() && ClientPlayNetworking.canSend(ViewPayload.TYPE)) {
                send(new IViewPacket.Signal(previousToken, IViewPacket.Action.STOP));
            }
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.warn("世界外观已解绑，通知服务端或释放网格时发生异常。", failure);
        }
    }
}
