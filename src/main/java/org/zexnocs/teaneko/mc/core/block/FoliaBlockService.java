package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/**
 * 为物品放置和已有地形登记提供单格方块身份、区域生命周期和按实例合并的到期唤醒。
 * 依赖内容目录、物品和执行域服务，在声明收集完成后校验载体并接入世界事件。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(priority = 600, dependsOn = {
        IFoliaBlockDeclarations.class, IFoliaItemRegistry.class, FoliaExecutionService.class
})
public final class FoliaBlockService implements ITeaNekoInitializer {
    private final IFoliaBlockDeclarations declarations;
    private final IFoliaItemRegistry items;
    private final FoliaExecutionService execution;
    private final FoliaBlockViews views;
    private final RegistrationSlot<Binding> registrations = new RegistrationSlot<>("方块服务", Binding::close);

    /**
     * @param declarations 初始化时读取的方块定义来源
     * @param items 同键物品服务
     * @param execution 统一执行域
     * @param views 可选外观绑定，即使没有展示也允许实物运行
     */
    public FoliaBlockService(IFoliaBlockDeclarations declarations, IFoliaItemRegistry items,
                             FoliaExecutionService execution, FoliaBlockViews views) {
        this.declarations = declarations;
        this.items = items;
        this.execution = execution;
        this.views = views;
    }

    /** 在完整校验后发布注册表并接收方块事件，已加载区块随后在所属区域恢复。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        registrations.register(() -> prepare(plugin), binding -> {
            var started = binding.runtime;
            if (!started.registry().isEmpty() || !items.keys().isEmpty()) {
                var messages = FoliaMessages.load(plugin.getDataFolder().toPath(), "block");
                binding.listener = new FoliaBlockListener(started, items, messages);
                plugin.getServer().getPluginManager().registerEvents(binding.listener, plugin);
            }
            if (!started.registry().isEmpty()) {
                registrations.checkPending();
                binding.recovery = execution.forEachLoadedChunk(started::loaded).toCompletableFuture();
                binding.recovery.whenComplete((ignored, failure) -> {
                    if (failure != null && !binding.closed) {
                        plugin.getLogger().log(Level.SEVERE, "恢复已加载区块的扩展方块失败。", failure);
                    }
                });
            }
        });
    }

    /** 声明校验、事件注册和区块恢复共同属于本轮登记。 */
    private Binding prepare(JavaPlugin plugin) {
        Map<NamespacedKey, IFoliaBlockDefinition> indexed = new HashMap<>();
        for (var definition : declarations.blockDefinitions()) {
            NamespacedKey key = Objects.requireNonNull(definition.key(), "方块标识不能为空。");
            Material carrier = definition.carrier();
            if (carrier == null || !carrier.isBlock() || carrier.isAir()
                    || !definition.programmaticOnly() && items.create(key, 1).getType() != carrier) {
                throw new IllegalArgumentException("方块与同键物品的载体不一致：" + key);
            }
            if (indexed.putIfAbsent(key, definition) != null) {
                throw new IllegalArgumentException("重复的方块标识：" + key);
            }
        }
        var identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"), PersistentDataType.STRING);
        var started = new FoliaBlockRuntime(indexed, identities, items, execution, views, plugin.getLogger());
        return new Binding(started);
    }

    /** @return 完整注册表中方块类型的不可变集合 */
    public Set<NamespacedKey> keys() {
        return current().registry().keySet();
    }

    /**
     * 给已经放置的原版载体登记身份。调用方须处于所属区域并已完成放置权限校验。
     *
     * @param block 当前区域借用的载体
     * @param type 已注册的方块类型
     * @param sourceItem 实际放置物，程序化登记时传 null；平台校验身份并复制为单件后传给定义
     * @return 新身份
     */
    public FoliaBlockInstance attach(Block block, NamespacedKey type, @Nullable ItemStack sourceItem) {
        return current().attach(block, type, sourceItem);
    }

    /**
     * 读取原始持久身份，包括暂时没有定义的类型。读取失败会保留原数据并抛出。
     *
     * @param block 当前区域借用的方块
     * @return 此位置的可选身份
     */
    public Optional<FoliaBlockInstance> find(Block block) {
        return current().find(block);
    }

    /**
     * 按持久身份核对一个已加载区块，包括还未激活或激活失败的实例。只读取已登记的位置。
     *
     * @param chunk 所属 Region 内借用的已加载区块
     * @param type 需要核对的方块类型
     * @return 对应类型的位置和身份的不可变快照
     * @throws IllegalStateException 服务未就绪、区块不可读或有身份无法辨认
     * @since MC-1.8.0
     */
    public Map<FoliaBlockPosition, FoliaBlockInstance> findAll(Chunk chunk, NamespacedKey type) {
        return current().findAll(chunk, type);
    }

    /**
     * 在所属 Region 提交状态后调用。旧实例的迟到通知不会读取或替换新实例外观。
     *
     * @param block 当前方块
     * @param expected 提交状态时的实物身份
     * @since MC-1.4.0
     */
    public void refreshView(Block block, FoliaBlockInstance expected) {
        if (find(block).filter(expected::equals).isPresent() && block.getType() == expected.carrier()) {
            views.refresh(block, expected);
        }
    }

    /**
     * 解除身份并调用一次移除回调。实际方块与默认掉落由调用方的操作处理。
     *
     * @param block 当前区域借用的方块
     * @param reason 解除原因
     * @return 被解除的可选身份
     */
    public Optional<FoliaBlockInstance> detach(Block block, FoliaBlockRemoval reason) {
        return current().detach(block, reason);
    }

    /**
     * 在当前区域为同一实例安排一次唤醒，同位置的新请求取消前一个请求。
     *
     * @param block 当前区域借用的方块
     * @param instance 安排时确认的身份
     * @param delayTicks 至少一 tick 的延迟
     * @return 到期回调结果；被替换、卸载或关闭时以取消结束
     */
    public CompletionStage<Void> wakeAfter(Block block, FoliaBlockInstance instance, long delayTicks) {
        return ScopedStage.from(current().wakeAfter(block, instance, delayTicks));
    }

    /**
     * 当运行条件消失时撤销本实例尚未触发的唤醒，不影响同一坐标的新实例。
     *
     * @param block 当前区域借用的方块
     * @param instance 原来安排唤醒的方块身份
     */
    public void cancelWake(Block block, FoliaBlockInstance instance) {
        var runtime = current();
        if (runtime.find(block).filter(instance::equals).isPresent()) {
            runtime.cancelWake(FoliaBlockPosition.capture(block));
        }
    }

    /** 每次外部操作只取一次运行实例，服务未发布定义或已停用时拒绝访问世界数据。 */
    FoliaBlockRuntime current() {
        return registrations.requireReady().runtime;
    }

    /**
     * 停止接收事件并取消恢复和唤醒，持久身份由世界存档保留。
     */
    @Override
    public void close() {
        registrations.close();
    }

    /**
     * 独占一个启用周期的运行状态、监听器和恢复阶段，注册失败也按相同顺序清理。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Binding implements AutoCloseable {
        private final FoliaBlockRuntime runtime;
        private @Nullable FoliaBlockListener listener;
        private @Nullable CompletableFuture<Void> recovery;
        private volatile boolean closed;

        private Binding(FoliaBlockRuntime runtime) {
            this.runtime = runtime;
        }

        /** 先停止监听与恢复，再撤销运行状态拥有的唤醒和定义资源。 */
        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                if (listener != null) {
                    HandlerList.unregisterAll(listener);
                    listener.close();
                }
            } finally {
                if (recovery != null) {
                    recovery.cancel(false);
                }
                runtime.close();
            }
        }
    }
}
