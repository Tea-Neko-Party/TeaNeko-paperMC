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
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;
import org.zexnocs.teaneko.view.ViewPacketCodec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 客户端资源入口。只读取当前资源栈中的数据目录，普通服务器没有目录时保持原版显示。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
public final class TeaNekoRenderClient implements ClientModInitializer, ResourceManagerReloadListener {
    private static final Logger LOGGER = LoggerFactory.getLogger("TeaNeko Render");
    private static final Identifier CATALOG = Identifier.parse(ViewCatalog.RESOURCE);

    private static final Identifier MESSAGES = Identifier.parse("teaneko:i18n/zh_cn/render.properties");

    private Properties messages = new Properties();
    private ViewCatalog catalog;
    private String digest;
    private ViewState state;
    private long request;
    private long token;
    private boolean enabled = Boolean.parseBoolean(System.getProperty("teaneko.render.client", "true"));
    private boolean offered;
    private MeshLibrary library;
    private WorldMeshes meshes;
    private boolean fence;
    private boolean active;

    /** 将目录读取与客户端资源生命周期绑定。 */
    @Override
    public void onInitializeClient() {
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(CATALOG, this);
        PayloadTypeRegistry.clientboundPlay().register(ViewPayload.TYPE, ViewPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ViewPayload.TYPE, ViewPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(ViewPayload.TYPE, (payload, context) ->
                receive(context.client(), payload));
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> clear(false));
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
        // 地形回调仍在原版绘制通道内。必须等主通道关闭后才能开始独立的缓冲绘制。
        LevelRenderEvents.AFTER_RENDER_PASS.register(this::render);
    }

    /** 资源管理器切换时读取本轮目录，损坏的目录不能影响原版资源包加载。 */
    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        clear(true);
        catalog = null;
        digest = null;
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

    /** 仅更改本次客户端进程的偏好，停用时先释放缓存再通知当前服务器。 */
    private int enable(FabricClientCommandSource source, boolean value) {
        enabled = value;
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
            String key = !enabled ? "render.status.off" : state == null ? "render.status.vanilla" : "render.status.pending";
            source.sendFeedback(Component.literal(messages.getProperty(key, key)));
        }
        return 1;
    }

    /** 服务端公开通道、资源和世界均就绪时才主动协商，普通服务器没有额外消息。 */
    private void tick(Minecraft client) {
        if (client.level == null || client.player == null || client.getConnection() == null || catalog == null) {
            return;
        }
        if (!enabled || !ClientPlayNetworking.canSend(ViewPayload.TYPE)) {
            if (offered) {
                clear(true);
            }
            return;
        }
        if (!offered) {
            offered = true;
            try {
                library = new MeshLibrary(client, catalog);
                request = ThreadLocalRandom.current().nextLong();
                send(new IViewPacket.Hello(request, digest));
            } catch (RuntimeException | LinkageError failure) {
                LOGGER.warn("世界模型准备失败，保留原版展示。", failure);
            }
        }
    }

    /** 首批网格全部上传后才应答。服务端确认撤销旧展示前，不提交任何本地绘制。 */
    private void render(LevelTerrainRenderContext context) {
        var level = Minecraft.getInstance().level;
        if (state == null || meshes == null || level == null) {
            return;
        }
        try {
            if (meshes.update(level, state) && fence) {
                fence = false;
                send(new IViewPacket.Signal(token, IViewPacket.Action.READY));
            }
            if (active) {
                meshes.draw(context);
            }
        } catch (RuntimeException | LinkageError failure) {
            clear(true);
            offered = true;
            LOGGER.warn("本地网格绘制失败，恢复原版展示。", failure);
        }
    }

    /** Fabric 已切回客户端线程。消息只影响本次协商的缓存，世界状态由原版同步。 */
    private void receive(Minecraft client, ViewPayload payload) {
        if (!offered || client.level == null || catalog == null) {
            return;
        }
        try {
            var packet = ViewPacketCodec.decode(payload.data(), false);
            if (packet instanceof IViewPacket.Begin begin) {
                if (state == null && begin.request() == request) {
                    token = begin.token();
                    state = new ViewState(catalog);
                    meshes = new WorldMeshes(library);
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
                    if (signal.action() == IViewPacket.Action.FENCE) {
                        fence = true;
                    } else if (signal.action() == IViewPacket.Action.ACTIVATE) {
                        active = true;
                        LOGGER.info("世界外观已切换到本地绘制。");
                    } else if (signal.action() == IViewPacket.Action.STOP) {
                        clear(false);
                    }
                }
                default -> throw new IllegalArgumentException("意外的外观控制消息。");
            }
        } catch (RuntimeException failure) {
            clear(true);
            offered = true;
            LOGGER.warn("世界外观同步失败，保留原版展示。", failure);
        }
    }

    private static void send(IViewPacket packet) {
        ClientPlayNetworking.send(new ViewPayload(ViewPacketCodec.encode(packet)));
    }

    /** 先清空本地引用，再通知仍在线的服务端。 */
    private void clear(boolean notify) {
        boolean connected = state != null;
        active = false;
        fence = false;
        if (meshes != null) {
            meshes.close();
            meshes = null;
        }
        library = null;
        offered = false;
        state = null;
        if (notify && connected && Minecraft.getInstance().getConnection() != null
                && ClientPlayNetworking.canSend(ViewPayload.TYPE)) {
            send(new IViewPacket.Signal(token, IViewPacket.Action.STOP));
        }
    }
}
