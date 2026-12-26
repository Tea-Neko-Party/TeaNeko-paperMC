package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.event.Listener;
import org.bukkit.packs.ResourcePack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewSwing;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayTransport;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;

import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.UUID;

/**
 * 区域内提交可见状态的入口。展示为可选能力，故障不能撤销实物、库存或存档操作。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.3.2
 * @version MC-1.8.0
 */
@TeaNekoInitializer(priority = 700, dependsOn = FoliaExecutionService.class)
public final class FoliaRenderService implements ITeaNekoInitializer {
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final ILogger logger;
    private volatile @Nullable FoliaPackResources resources;
    private final RegistrationSlot<FoliaRenderScene> scenes =
            new RegistrationSlot<>("方块渲染", FoliaRenderScene::close);

    /**
     * @param execution 延时动画和跨域发送使用的执行域
     * @param players 当前登录的安全身份
     * @param logger 可选渲染故障的记录入口
     */
    public FoliaRenderService(FoliaExecutionService execution, FoliaPlayerDirectory players, ILogger logger) {
        this.execution = execution;
        this.players = players;
        this.logger = logger;
    }

    /** 在方块恢复前注册区块卸载监听，关闭外观时实物照常运行。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        String mode = System.getProperty("teaneko.render", "auto");
        if (mode.equals("off")) {
            logger.info("方块渲染", "已关闭方块展示，实物与存档仍正常运行。");
            return;
        }
        var atlas = new FoliaDisplayAtlas();
        var server = plugin.getServer();
        var pack = server.getServerResourcePack();
        if (mode.equals("auto") && pack == null) {
            logger.info("方块渲染", "服务端未配置资源包，保留逐格展示。手动加载同版 ZIP 可显式选择 grid。");
            mode = "single";
        }
        var output = switch (mode) {
            case "single", "grid" -> new FoliaWorldDisplays(
                    pack != null && pack.getId() != null && atlas.digest().equalsIgnoreCase(pack.getHash())
                            ? new FoliaGlassProjection(execution, players, logger, pack.getId(), null) : null);
            case "auto", "virtual" -> selectOutput(server, pack, atlas.digest(), mode.equals("virtual"));
            default -> throw new IllegalArgumentException("未知方块渲染模式：" + mode);
        };
        var size = mode.equals("single") ? null : FoliaGridSize.parse(System.getProperty("teaneko.render.width", "4"));
        var merge = size == null ? FoliaGridMerge.FIXED
                : FoliaGridMerge.parse(System.getProperty("teaneko.render.merge", "fixed"), size);
        scenes.register(() -> new FoliaRenderScene(new FoliaVanillaRenderer(
                atlas, size, merge, output, execution, logger)), scene -> {
            var manager = server.getPluginManager();
            manager.registerEvents(scene, plugin);
            if (output instanceof Listener listener) {
                manager.registerEvents(listener, plugin);
            }
            var glass = output.glass();
            if (glass != null) {
                manager.registerEvents(glass, plugin);
            }
            if (output instanceof FoliaVirtualDisplays virtual) {
                virtual.open(plugin);
                resources = virtual.resources();
                for (var name : players.onlinePlayerNames()) {
                    players.findOnline(name).ifPresent(reference ->
                            execution.runForPlayer(reference, virtual::connect).whenComplete((ignored, failure) -> {
                                if (failure != null && players.isOnline(reference)) {
                                    logger.warn("方块渲染", "无法恢复玩家展示：" + reference.uuid(), failure);
                                }
                            }));
                }
            }
        });
        String label = output instanceof FoliaVirtualDisplays ? "虚拟组合" : size == null ? "单格实体" : "实体组合";
        String layout = size == null ? "" : "，基础网格 " + size.width() + "×" + size.depth() + switch (merge) {
            case FIXED -> "，固定分组";
            case RECTANGLE -> "，相邻合并至 8×4 或 4×8";
            case SQUARE -> "，相邻合并至多 8×8";
        };
        logger.info("方块渲染", "已启用" + label + layout + "。");
    }

    /** 两种组合方式共用同一份选择表。自动模式只在资源包匹配、缺少引导时回退到实体组合。 */
    private IFoliaDisplayOutput selectOutput(Server server, @Nullable ResourcePack pack, String digest,
                                             boolean requireVirtual) {
        if (pack == null || !digest.equalsIgnoreCase(pack.getHash())) {
            throw new IllegalStateException("服务端未下发同版资源包，请核对 resource-pack 和 resource-pack-sha1。");
        }
        try {
            var loader = server.getClass().getClassLoader();
            var transport = ServiceLoader.load(IFoliaDisplayTransport.class, loader).findFirst();
            if (transport.isPresent()) {
                return new FoliaVirtualDisplays(execution, players, transport.get(), pack.getId(), digest, logger);
            }
        } catch (ServiceConfigurationError | LinkageError failure) {
            throw new IllegalStateException("服务端展示适配器与当前插件不匹配，已停止展示。", failure);
        }
        if (requireVirtual) {
            throw new IllegalStateException("服务端未启用独立区块通知引导，无法启用指定的虚拟展示。");
        }
        logger.info("方块渲染", "未启用独立区块通知引导，使用同版资源包的实体组合。");
        return new FoliaWorldDisplays(new FoliaGlassProjection(execution, players, logger, pack.getId(), null));
    }

    /**
     * 在所属 Region 完成实物提交后调用。重复发布可恢复已经丢失的展示。
     *
     * @param block 当前区域临时借用的方块
     * @param view 可从存档重建的可见状态
     * @param swing 此次变化需要的局部摆动，普通更新和恢复时传空
     */
    public void show(Block block, FoliaBlockView view, @Nullable FoliaViewSwing swing) {
        var scene = scenes.current();
        if (scene != null) {
            try {
                scene.show(block, view, swing);
            } catch (RuntimeException failure) {
                logger.error("方块渲染", "发布外观失败，实例 " + view.instance(), failure);
            }
        }
    }

    /**
     * 在方块所属 Region 更新私有标牌。只有已发布的相同实例可以接收标牌。
     *
     * @param block 已提交公开外观的方块
     * @param instance 放置实例
     * @param label 限定观察者的外观，空值撤下标牌
     */
    public void showLabel(Block block, UUID instance, @Nullable FoliaPrivateLabel label) {
        var scene = scenes.current();
        if (scene != null) {
            try {
                scene.label(block, instance, label);
            } catch (RuntimeException failure) {
                logger.error("方块渲染", "更新私有标牌失败，实例 " + instance, failure);
            }
        }
    }

    /**
     * @param block 解除身份的位置
     * @param instance 已移除的实物实例
     */
    public void remove(Block block, UUID instance) {
        var scene = scenes.current();
        if (scene != null) {
            try {
                scene.remove(block, instance);
            } catch (RuntimeException failure) {
                logger.error("方块渲染", "回收外观失败，实例 " + instance, failure);
            }
        }
    }

    /** @return 当前虚拟输出的内置资源登记。普通实体输出、旧引导或关闭时没有登记 */
    public @Nullable FoliaPackResources resources() {
        return resources;
    }

    /** 关闭先撤回可见场景，再解绑所有展示资源。 */
    @Override
    public void close() {
        resources = null;
        scenes.close();
    }
}
