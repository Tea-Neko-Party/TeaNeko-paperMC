package org.zexnocs.teaneko.client.jei;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.registration.IAdvancedRegistration;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IModIngredientRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.runtime.IJeiRuntime;
import mezz.jei.api.runtime.IRecipesGui;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ServerboundPlayChannelEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalogCodec;

import java.util.List;

/**
 * 仅由 JEI 的 Fabric 入口加载。初始注册不依赖服务器，游戏连接和 JEI 运行期同时有效才订阅。
 * 所有目录、侧栏和窗口操作均在客户端线程完成，无配方转移或发物入口。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
public final class TeaNekoJei implements IModPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(TeaNekoJei.class);
    private static final Identifier PLUGIN = Identifier.parse("teaneko:recipes");
    private final RecipeIndex index = new RecipeIndex();
    private @Nullable IJeiRuntime runtime;
    private @Nullable ClientPacketListener owner;
    private @Nullable RecipeSubscription subscription;
    private @Nullable RecipeCatalog installed;

    /** JEI 在客户端初始化时收集一次插件，之后可以为同一插件多次启动和释放运行期。 */
    public TeaNekoJei() {
        PayloadTypeRegistry.clientboundPlay().register(RecipePayload.TYPE, RecipePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RecipePayload.TYPE, RecipePayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(RecipePayload.TYPE, (payload, context) -> {
            var client = context.client();
            if (subscription == null || context.player() != client.player || context.player().connection != owner
                    || client.getConnection() != owner || !owner.isAcceptingMessages()
                    || !ClientPlayNetworking.canSend(RecipePayload.TYPE)) {
                return;
            }
            try {
                subscription.receive(payload.data(), System.nanoTime());
            } catch (IllegalArgumentException malformed) {
                LOGGER.debug("忽略无效的公开配方消息。", malformed);
            }
            update(client, subscription.catalog());
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> client.execute(() -> {
            if (owner == connection) {
                disconnect(client);
            }
        }));
        ServerboundPlayChannelEvents.UNREGISTER.register((connection, sender, client, channels) -> {
            if (channels.contains(RecipePayload.TYPE.id())) {
                client.execute(() -> {
                    if (owner == connection) {
                        disconnect(client);
                    }
                });
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(this::disconnect);
        // 26.2 没有 JEI 的运行期刷新回调。两版资源变动都从新订阅重建物品模型。
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(PLUGIN,
                (ResourceManagerReloadListener) resources -> disconnect(Minecraft.getInstance()));
        // 26.2 不公开当前分类。只记录 JEI 自身界面最近一帧是否绘制了本服分类。
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            index.displayed = false;
            if (screen instanceof IRecipesGui) {
                ScreenEvents.beforeExtract(screen).register((current, graphics, x, y, partial) -> index.displayed = false);
            }
        });
    }

    @Override
    public Identifier getPluginUid() {
        return PLUGIN;
    }

    /** 注册专属类型，不改写原版载体的子类型解释器。 */
    @Override
    public void registerIngredients(IModIngredientRegistration registration) {
        var ingredients = index.ingredients;
        registration.register(TeaIngredients.TYPE, List.of(), ingredients, ingredients, ingredients.codec);
    }

    /** 分类在网络同步前完成登记，目录到达后只改变可见性。 */
    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        var gui = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeCategories(new RecipeCategory(index, RecipeIndex.CRAFTING, gui),
                new RecipeCategory(index, RecipeIndex.PROCESSING, gui));
    }

    @Override
    public void registerAdvanced(IAdvancedRegistration registration) {
        registration.addRecipeManagerPlugin(index);
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGenericGuiContainerHandler(AbstractContainerScreen.class, index);
    }

    /** 即便旧运行期没有正常关闭，新实例也不能继承旧目录或回包。 */
    @Override
    public void onRuntimeAvailable(IJeiRuntime next) {
        disconnect(Minecraft.getInstance());
        runtime = next;
    }

    /** 在 JEI 释放管理器之前撤销原料和可见页。 */
    @Override
    public void onRuntimeUnavailable() {
        disconnect(Minecraft.getInstance());
        runtime = null;
    }

    /** 两端就绪顺序不限。发送前重新核对本次连接，不携带玩家背包或指定物品。 */
    private void tick(Minecraft client) {
        var connection = client.getConnection();
        if (runtime == null || connection == null || !connection.isAcceptingMessages()
                || client.player == null || client.level == null || !ClientPlayNetworking.canSend(RecipePayload.TYPE)) {
            if (owner != null) {
                disconnect(client);
            }
            return;
        }
        if (connection != owner) {
            disconnect(client);
            owner = connection;
            subscription = new RecipeSubscription();
        }
        if (subscription == null) {
            return;
        }
        var hello = subscription.poll(System.nanoTime());
        update(client, subscription.catalog());
        if (hello != null && subscription != null && owner == client.getConnection()
                && connection.isAcceptingMessages() && ClientPlayNetworking.canSend(RecipePayload.TYPE)) {
            ClientPlayNetworking.send(new RecipePayload(RecipeCatalogCodec.encode(hello)));
        }
    }

    /** 换代前先关闭本服旧页。同版续期不重绘，安装失败时停用本连接的适配并回收半批原料。 */
    private void update(Minecraft client, @Nullable RecipeCatalog next) {
        if (runtime == null || installed == next) {
            return;
        }
        installed = null;
        try {
            var screen = client.gui.screen();
            if (index.displayed && screen instanceof IRecipesGui) {
                screen.onClose();
            }
            index.replace(runtime, next);
            installed = next;
        } catch (RuntimeException | LinkageError failure) {
            subscription = null;
            try {
                index.replace(runtime, null);
            } catch (RuntimeException | LinkageError cleanup) {
                failure.addSuppressed(cleanup);
            }
            LOGGER.warn("JEI 公开配方更新失败，已停止本次订阅。", failure);
        }
    }

    /** 连接释放时先拒绝迟到的回调，再撤销已发布内容。 */
    private void disconnect(Minecraft client) {
        owner = null;
        subscription = null;
        update(client, null);
    }
}
