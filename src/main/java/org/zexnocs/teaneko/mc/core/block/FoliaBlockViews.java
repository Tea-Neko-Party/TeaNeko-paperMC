package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockViewProvider;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 在方块恢复前建立可选的外观索引。提供器可注入方块服务，故只在全部单例就绪的初始化阶段收集。
 * 没有绑定的定义继续自行发布快照。外观故障不能改变已提交的实物。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.4.0
 * @version MC-1.8.0
 */
@TeaNekoInitializer(priority = 650, dependsOn = {IFoliaBlockDeclarations.class, FoliaRenderService.class})
public final class FoliaBlockViews implements ITeaNekoInitializer {
    private final IFoliaBlockDeclarations declarations;
    private final ObjectProvider<IFoliaBlockViewProvider> providers;
    private final FoliaRenderService render;
    private final ILogger logger;
    private final RegistrationSlot<Map<NamespacedKey, BiConsumer<Block, FoliaBlockInstance>>> bindings =
            new RegistrationSlot<>("方块外观绑定");

    /**
     * @param declarations 已收集的方块声明
     * @param providers 仅在初始化时展开的外观提供器
     * @param render 统一外观入口
     * @param logger 只记录外观生成故障
     */
    public FoliaBlockViews(IFoliaBlockDeclarations declarations, ObjectProvider<IFoliaBlockViewProvider> providers,
                           FoliaRenderService render, ILogger logger) {
        this.declarations = declarations;
        this.providers = providers;
        this.render = render;
        this.logger = logger;
    }

    /** 显式提供器优先。只有不需要选择模型、部件或方向的定义才自动采用静态绑定。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        bindings.register(() -> {
            var explicit = new HashMap<NamespacedKey, IFoliaBlockViewProvider>();
            providers.orderedStream().forEach(provider -> register(explicit, provider));
            var definitions = declarations.blockDefinitions();
            for (var definition : definitions) {
                if (definition instanceof IFoliaBlockViewProvider provider) {
                    register(explicit, provider);
                }
            }
            var result = new HashMap<NamespacedKey, BiConsumer<Block, FoliaBlockInstance>>();
            for (var definition : definitions) {
                var key = definition.key();
                var provider = explicit.remove(key);
                if (provider != null) {
                    result.put(key, (block, instance) -> {
                        var view = provider.view(block, instance);
                        if (view == null) {
                            render.remove(block, instance.instanceId());
                        } else if (view.instance().equals(instance.instanceId())) {
                            render.show(block, view, null);
                            render.showLabel(block, instance.instanceId(), provider.label(block, instance));
                        } else {
                            throw new IllegalArgumentException("外观实例与实物不一致：" + instance.instanceId());
                        }
                    });
                    continue;
                }
                var type = AopUtils.getTargetClass(definition);
                var views = type.getDeclaredAnnotationsByType(FoliaViewModel.class);
                if (views.length == 1 && !views[0].detail() && !views[0].value().isBlank()
                        && Arrays.equals(views[0].rotations(), new FoliaViewRotation[]{FoliaViewRotation.NONE})) {
                    var model = FoliaItemModelUtils.parse(views[0].value(), type.getName());
                    result.put(key, (block, instance) -> render.show(block,
                            new FoliaBlockView(instance.instanceId(), model, FoliaViewRotation.NONE, null), null));
                }
            }
            if (!explicit.isEmpty()) {
                var entry = explicit.entrySet().iterator().next();
                throw new IllegalArgumentException("外观提供器 " + AopUtils.getTargetClass(entry.getValue()).getName()
                        + " 引用了未注册的方块：" + entry.getKey());
            }
            return Map.copyOf(result);
        });
    }

    /** 一个定义也可能作为提供器被容器收集。只允许同一对象重复出现。 */
    private static void register(Map<NamespacedKey, IFoliaBlockViewProvider> index, IFoliaBlockViewProvider provider) {
        var key = provider.key();
        var previous = index.putIfAbsent(key, provider);
        if (previous != null && previous != provider) {
            throw new IllegalArgumentException("方块外观提供器重复：" + key + "，"
                    + AopUtils.getTargetClass(previous).getName() + " 与 " + AopUtils.getTargetClass(provider).getName());
        }
    }

    /** 提供器失败时可保留上一帧公开外观，无法核实的私有数据必须立即撤销。 */
    void refresh(Block block, FoliaBlockInstance instance) {
        var index = bindings.current();
        var provider = index == null ? null : index.get(instance.type());
        if (provider == null) {
            return;
        }
        try {
            provider.accept(block, instance);
        } catch (RuntimeException failure) {
            render.showLabel(block, instance.instanceId(), null);
            logger.error("方块渲染", "生成方块外观失败：" + instance.type(), failure);
        }
    }

    /** 只回收由本索引管理的外观，场景仍按实例拒绝旧移除。 */
    void remove(Block block, FoliaBlockInstance instance) {
        var index = bindings.current();
        if (index != null && index.containsKey(instance.type())) {
            render.remove(block, instance.instanceId());
        }
    }

    /** 关闭后不再调用扩展。场景及连接由渲染服务释放。 */
    @Override
    public void close() {
        bindings.close();
    }
}
