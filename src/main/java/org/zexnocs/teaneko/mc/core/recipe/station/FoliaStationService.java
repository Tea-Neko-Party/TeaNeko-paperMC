package org.zexnocs.teaneko.mc.core.recipe.station;

import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 在全局生命周期内安装工作站配方和原料保护。特殊物品已可发放时必须有保护，即使没有任何配方声明。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
@TeaNekoInitializer(priority = 640, required = true, dependsOn = {FoliaRecipeService.class, IFoliaItemRegistry.class})
public final class FoliaStationService implements ITeaNekoInitializer {
    private final FoliaRecipeService recipes;
    private final IFoliaItemRegistry items;
    private final RegistrationSlot<Binding> active = new RegistrationSlot<>("工作站配方保护", Binding::close);

    /**
     * @param recipes 已验证的配方索引
     * @param items 当前运行周期的物品身份服务
     */
    public FoliaStationService(FoliaRecipeService recipes, IFoliaItemRegistry items) {
        this.recipes = recipes;
        this.items = items;
    }

    /**
     * 在写入前检查所有标识，批量提交时只刷新一次服务端配方表。失败时回收已安装的监听和配方。
     *
     * @param plugin 当前插件
     * @throws IllegalStateException 与已有配方冲突、未完整注册或生命周期已结束
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        active.register(() -> {
            var server = plugin.getServer();
            Map<NamespacedKey, FoliaStationRule> rules = new LinkedHashMap<>();
            for (var entry : recipes.entries().values()) {
                if (entry.recipe() instanceof FoliaStationRecipe station) {
                    if (server.hasRecipe(station.id())) {
                        throw new IllegalStateException("服务端已存在同名配方：" + station.id());
                    }
                    rules.put(station.id(), new FoliaStationRule(entry, station));
                }
            }
            return new Binding(server, items, Collections.unmodifiableMap(rules));
        }, binding -> {
            var nativeRecipes = binding.rules.values().stream().map(FoliaStationRule::create).toList();
            active.checkPending();
            binding.server.getPluginManager().registerEvents(binding.listener, plugin);
            if (!nativeRecipes.isEmpty()) {
                active.checkPending();
                binding.started = true;
                if (!binding.server.addRecipes(nativeRecipes)
                        || !binding.rules.keySet().stream().allMatch(binding.server::hasRecipe)) {
                    throw new IllegalStateException("服务端未完整接收插件工作站配方。");
                }
            }
        });
    }

    /** 只撤回当前插件安装的配方，不清空其他插件或原版配方。 */
    @Override
    public void close() {
        active.close();
    }

    /**
     * 持有一次全局注册的所有权，登记中止时也能按预检通过的标识回收部分写入。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    private static final class Binding implements AutoCloseable {
        private final Server server;
        private final FoliaStationListener listener;
        private final Map<NamespacedKey, FoliaStationRule> rules;
        private boolean started;

        private Binding(Server server, IFoliaItemRegistry items, Map<NamespacedKey, FoliaStationRule> rules) {
            this.server = server;
            this.listener = new FoliaStationListener(items, rules);
            this.rules = rules;
        }

        /** 生命周期槽只交付一次释放，即使撤销监听失败也必须清理已写入的配方。 */
        @Override
        public void close() {
            rules.values().forEach(FoliaStationRule::retire);
            try {
                HandlerList.unregisterAll(listener);
            } finally {
                if (started) {
                    var registered = rules.keySet().stream().filter(server::hasRecipe).toList();
                    if (!registered.isEmpty()) {
                        server.removeRecipes(registered);
                        var remaining = registered.stream().filter(server::hasRecipe).toList();
                        if (!remaining.isEmpty()) {
                            throw new IllegalStateException("服务端未撤回全部插件配方：" + remaining);
                        }
                    }
                }
            }
        }
    }
}
