package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import io.papermc.paper.event.entity.EntityToggleSitEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Chest;
import org.bukkit.entity.Cat;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementEvents;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IBowPorts.Seals;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopSites;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.ContainerSeal.Ref;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * 按收集器、分弓接口和目标区块索引已确认的容器与面板观察位置。回到目标区域后才核对腾位。
 * 订阅表的短临界区不访问世界，不触发交付队列。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class ContainerEvents implements Listener, AutoCloseable {
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final IWorkshopSites sites;
    private final FoliaStorageService storage;
    private final Map<MachineRef, Ref> collectors = new HashMap<>();
    private final Map<MachineRef, Seals> ports = new HashMap<>();
    private final Map<ChunkKey, Map<FoliaBlockPosition, Watch>> chunks = new HashMap<>();
    private final Map<ChunkKey, Set<FoliaBlockPosition>> retiring = new HashMap<>();
    private final Set<CompletableFuture<Void>> revocations = new HashSet<>();
    private volatile boolean closed;

    ContainerEvents(FoliaExecutionService execution, ILogger logger, IWorkshopSites sites, FoliaStorageService storage) {
        this.execution = execution;
        this.logger = logger;
        this.sites = sites;
        this.storage = storage;
    }

    /** 同向重登保留加载代次和待收品，真实改向才撤销旧资格。 */
    synchronized void watch(MachineRef collector, Ref ref, Consumer<Ref> wake) {
        if (closed) {
            return;
        }
        if (!ref.equals(collectors.get(collector))) {
            unwatch(collector);
            collectors.put(collector, ref);
        }
        var watch = watchAt(ref.position());
        if (watch.subscribers.isEmpty()) {
            watch.lastId = ref.instanceId();
        }
        watch.subscribers.put(collector, wake);
        watch.checks.computeIfAbsent(ref, ignored -> new Check(null));
    }

    /** 三个固定位置只在同一回调借用，原签失效绝不自动补签。 */
    @Nullable Seals inspect(MachineRef machine, World world, boolean preview, int west, int east) {
        var origin = machine.position();
        var hopper = port(world, origin, BlockFace.UP, preview, 0);
        var left = port(world, origin, BlockFace.WEST, preview, west);
        var right = port(world, origin, BlockFace.EAST, preview, east);
        if (hopper == null || left == null || right == null || hopper.equals(left)
                || hopper.equals(right) || left.equals(right)) {
            return null;
        }
        return new Seals(hopper, left, right);
    }

    /** 只数真正的空槽。每把原件独占一格，保留弓的额外组件不能按普通弓估算合堆。 */
    private @Nullable UUID port(World world, FoliaBlockPosition origin, BlockFace face, boolean preview, int required) {
        var pos = adjacent(origin, face);
        if (!Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                || !world.isChunkLoaded(pos.chunkX(), pos.chunkZ()) || pos.y() >= world.getMaxHeight()
                || isUnloaded(pos)) {
            return null;
        }
        var block = world.getBlockAt(pos.x(), pos.y(), pos.z());
        Container container;
        if (face == BlockFace.UP) {
            container = ContainerSeal.hopper(block);
        } else if (block.getType() == Material.BARREL) {
            container = access(block, null).value();
        } else {
            return null;
        }
        if (container == null || !container.getInventory().getViewers().isEmpty()) {
            return null;
        }
        if (required > 0) {
            for (var stack : container.getInventory().getStorageContents()) {
                if ((stack == null || stack.isEmpty()) && --required == 0) {
                    break;
                }
            }
            if (required != 0) {
                return null;
            }
        }
        return identity(pos, container, preview);
    }

    private static FoliaBlockPosition adjacent(FoliaBlockPosition origin, BlockFace face) {
        return new FoliaBlockPosition(origin.worldId(), origin.x() + face.getModX(), origin.y() + face.getModY(),
                origin.z());
    }

    /** 按上、西、东的固定顺序绑定三处，订阅与进出使用相同的位置和签名。 */
    static List<Ref> targets(MachineRef machine, Seals seals) {
        var origin = machine.position();
        return List.of(new Ref(adjacent(origin, BlockFace.UP), Material.HOPPER, seals.hopper()),
                new Ref(adjacent(origin, BlockFace.WEST), Material.BARREL, seals.west()),
                new Ref(adjacent(origin, BlockFace.EAST), Material.BARREL, seals.east()));
    }

    /** 三处变更唤醒同一工艺。换签或停用时同步作废原机尚未认领的逐件计划。 */
    synchronized void update(MachineRef machine, @Nullable Seals seals, Runnable wake) {
        if (closed) {
            return;
        }
        var previous = ports.remove(machine);
        if (previous != null && !previous.equals(seals)) {
            for (var ref : targets(machine, previous)) {
                var watch = Objects.requireNonNull(find(ref.position()));
                watch.ports.remove(machine);
                watch.plans.remove(machine);
                release(ref.position(), watch);
            }
        }
        if (seals != null) {
            ports.put(machine, seals);
            for (var ref : targets(machine, seals)) {
                watchAt(ref.position()).ports.put(machine, wake);
            }
        }
    }

    /** 授权和目标都属于同一台机器。与收集器共用一次性计划及卸载撤销。 */
    synchronized boolean preparePort(MachineRef machine, Seals seals, Ref ref, Transfer.Plan plan) {
        var watch = find(ref.position());
        if (watch == null || watch.unloaded || !seals.equals(ports.get(machine))
                || !targets(machine, seals).contains(ref)) {
            return false;
        }
        watch.plans.put(machine, new Pending(new WeakReference<>(plan), false));
        return true;
    }

    /** 每次登记独立令牌，多个页面共用回调时也只能关闭自己的登记。 */
    synchronized AutoCloseable observe(FoliaBlockPosition position, Runnable changed) {
        if (closed) {
            throw new IllegalStateException("箱桶观察已停止。");
        }
        var token = new Object();
        watchAt(position).observers.put(token, changed);
        return () -> {
            synchronized (this) {
                var watch = find(position);
                if (watch != null && watch.observers.remove(token) != null) {
                    release(position, watch);
                }
            }
        };
    }

    /** 调用方持有订阅锁。选择面板与已选目标共用一次区域复读。 */
    private Watch watchAt(FoliaBlockPosition position) {
        var positions = chunks.computeIfAbsent(new ChunkKey(position), ignored -> new HashMap<>());
        return positions.computeIfAbsent(position, ignored -> new Watch());
    }

    /** 最后一个订阅撤销时一并取消迟到的复读，并回收空的区块索引。 */
    synchronized void unwatch(MachineRef collector) {
        var ref = collectors.remove(collector);
        if (ref == null) {
            return;
        }
        var watch = chunks.get(new ChunkKey(ref.position())).get(ref.position());
        watch.subscribers.remove(collector);
        watch.plans.remove(collector);
        if (!subscribed(watch, ref)) {
            watch.waiting.remove(ref);
            watch.checks.remove(ref);
        }
        if (watch.subscribers.isEmpty()) {
            watch.lastId = null;
        }
        release(ref.position(), watch);
    }

    /** 收集器和面板都撤销时才取消复读，避免其中一个离开后另一个收不到变化。 */
    private void release(FoliaBlockPosition position, Watch watch) {
        if (!watch.subscribers.isEmpty() || !watch.observers.isEmpty() || !watch.ports.isEmpty()) {
            return;
        }
        var key = new ChunkKey(position);
        var positions = chunks.get(key);
        positions.remove(position);
        if (positions.isEmpty()) {
            chunks.remove(key);
        }
        watch.cancel();
    }

    /** 跨域试装之前登记本次请求。卸载或撤销再重绑同一箱子，也不接收之前发出的复读。 */
    synchronized @Nullable Pending request(MachineRef collector, Ref ref) {
        if (!ref.equals(collectors.get(collector))) {
            return null;
        }
        var watch = chunks.get(new ChunkKey(ref.position())).get(ref.position());
        if (watch.unloaded) {
            return null;
        }
        var request = new Pending(null, false);
        watch.plans.put(collector, request);
        return request;
    }

    /** 同一端点串行出货。每台机器只认本轮试装结果，另记放不下的品种供事件复查。 */
    synchronized boolean prepare(MachineRef collector, Ref ref, Pending request,
                                 Transfer.@Nullable Plan plan, Transfer.Offer offer) {
        var watch = find(ref.position());
        if (watch == null || watch.plans.get(collector) != request) {
            return false;
        }
        if (plan == null) {
            watch.plans.remove(collector);
            full(ref, offer.sample());
        } else {
            // 只有提交方持有计划。保留库存被拒绝而不调用执行闭包时，订阅不延长计划的寿命。
            watch.plans.put(collector, new Pending(new WeakReference<>(plan), plan.amount() < offer.available()));
        }
        return true;
    }

    /** 只允许原执行闭包认领一次。新订阅即使对相同槽位试装出等值计划，也不能放行旧回调。 */
    synchronized @Nullable Pending pending(MachineRef collector, Ref ref, Transfer.Plan plan, boolean claim) {
        var watch = find(ref.position());
        if (watch == null) {
            return null;
        }
        var authorized = watch.plans.get(collector);
        if (authorized == null || authorized.plan() == null || !authorized.plan().refersTo(plan)) {
            return null;
        }
        return claim ? watch.plans.remove(collector) : authorized;
    }

    /** 部分接收只有真正交付后才算满。被账务拒绝或已回滚的试装不订阅腾位。 */
    synchronized void full(Ref ref, StackSample sample) {
        var watch = find(ref.position());
        if (watch != null && subscribed(watch, ref)) {
            watch.waiting.computeIfAbsent(ref, ignored -> new HashSet<>()).add(sample);
        }
    }

    /** 相同位置可能同时留有新旧箱的收集器，只比较实际封签。 */
    private boolean subscribed(Watch watch, Ref ref) {
        return watch.subscribers.keySet().stream().anyMatch(collector -> ref.equals(collectors.get(collector)));
    }

    /** 跨域前仅取当前订阅的核验结果。未订阅或已收到卸载事件时不再靠调度取消推断状态。 */
    synchronized @Nullable Check checkpoint(Ref ref) {
        var watch = find(ref.position());
        return watch == null || watch.unloaded ? null : watch.checks.get(ref);
    }

    /** 若订阅晚于区块卸载，首次跨域被取消就是唯一的离线信号。不给旧取消覆盖后续实测的机会。 */
    synchronized void unavailable(Ref ref, Check previous) {
        var watch = find(ref.position());
        if (watch != null && !watch.unloaded && watch.checks.get(ref) == previous) {
            watch.checks.put(ref, new Check("unloaded"));
            watch.lastId = null;
        }
    }

    /** 未产货时也记下已换箱、拒绝存取等原因。仅保留仍有收集器订阅的实际目标。 */
    synchronized void checked(Ref ref, @Nullable String reason) {
        var watch = find(ref.position());
        if (watch != null && !watch.unloaded && watch.checks.containsKey(ref)) {
            watch.checks.put(ref, new Check(reason));
        }
    }

    /** 显示和新盆选路使用最后一次现场核对，实际发货仍须到目标区重新验签。 */
    synchronized @Nullable String problem(Ref ref) {
        var watch = find(ref.position());
        if (watch == null) {
            return null;
        }
        if (watch.unloaded) {
            return "unloaded";
        }
        var check = watch.checks.get(ref);
        return check == null ? null : check.reason();
    }

    /** 访问条件失效时即使未能读库存，也要在合法开箱后重新检查。 */
    synchronized void denied(FoliaBlockPosition position) {
        var watch = find(position);
        if (watch != null) {
            watch.lastId = null;
        }
    }

    /** 抢先改槽时已确认实际变化，原计划作废后只重算这个目标。 */
    void changed(Ref ref) {
        Consumer<Ref> wake = null;
        synchronized (this) {
            var watch = find(ref.position());
            if (watch != null) {
                for (var entry : watch.subscribers.entrySet()) {
                    if (ref.equals(collectors.get(entry.getKey()))) {
                        wake = entry.getValue();
                        break;
                    }
                }
            }
        }
        if (wake != null) {
            wake.accept(ref);
        }
    }

    /** @param event 点击和快捷移动都可能改变上方容器 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void clicked(InventoryClickEvent event) {
        inventoryChanged(event.getInventory(), Change.SLOTS);
    }

    /** @param event 拖动后的实物在下一次目标区域回调中检查 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dragged(InventoryDragEvent event) {
        inventoryChanged(event.getInventory(), Change.SLOTS);
    }

    /** @param event 关闭时补核玩家最后一次取货 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void closed(InventoryCloseEvent event) {
        inventoryChanged(event.getInventory(), Change.ACCESS);
    }

    /** @param event 容器重新可访问时复核待收产品 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void opened(InventoryOpenEvent event) {
        inventoryChanged(event.getInventory(), Change.ACCESS);
    }

    /** @param event 漏斗可能在交付之间改变实际容量 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void moved(InventoryMoveItemEvent event) {
        inventoryChanged(event.getSource(), Change.SLOTS);
        inventoryChanged(event.getDestination(), Change.SLOTS);
    }

    /** @param event 原版漏斗从地面吸入物品，不经过容器间的移动事件 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pickedUp(InventoryPickupItemEvent event) {
        inventoryChanged(event.getInventory(), Change.SLOTS);
    }

    /** @param event 漏斗解除红石锁时复核已存入的原件 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void powered(BlockPhysicsEvent event) {
        if (event.getBlock().getType() == Material.HOPPER) {
            schedule(FoliaBlockPosition.capture(event.getBlock()), Change.ACCESS);
        }
    }

    /** 从事件借用的库存只提取所在位置，不跨域持有库存或位置对象。 */
    private void inventoryChanged(Inventory inventory, Change change) {
        if (inventory.getType() != InventoryType.CHEST && inventory.getType() != InventoryType.BARREL
                && inventory.getType() != InventoryType.HOPPER) {
            return;
        }
        if (inventory instanceof DoubleChestInventory doubleChest) {
            // 双箱位置是中点，临时面板可能观察任一半。禁止把组合库存当作供货目标。
            if (change == Change.ACCESS) {
                inventoryChanged(doubleChest.getLeftSide(), change);
                inventoryChanged(doubleChest.getRightSide(), change);
            }
            return;
        }
        var location = inventory.getLocation();
        if (location != null && location.getWorld() != null) {
            schedule(new FoliaBlockPosition(location.getWorld().getUID(), location.getBlockX(),
                    location.getBlockY(), location.getBlockZ()), change);
        }
    }

    /** @param event 确认放置后，同材质新箱及合箱的另一半都不能继承原封签 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void placed(BlockPlaceEvent event) {
        FoliaPlacementEvents.after(event, placed -> {
            if (!placed.isCancelled() && placed.canBuild()) {
                replaced(placed.getBlockPlaced());
            }
        });
    }

    /** @param event 在双箱拆开前即可确定其曾发生合并 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void broken(BlockBreakEvent event) {
        replaced(event.getBlock());
    }

    /** @param event 烧毁挡块与手动拆掉挡块采用同一现场复核 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void burned(BlockBurnEvent event) {
        if (!event.isCancelled()) {
            replaced(event.getBlock());
        }
    }

    /** @param event 原版用箱顶一格与坐猫碰撞箱的交集判定遮挡，姿势未变的重复通知无需复读 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void catPose(EntityToggleSitEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof Cat cat)
                || !Bukkit.isOwnedByCurrentRegion(cat) || cat.isSitting() == event.getSittingState()) {
            return;
        }
        var world = cat.getWorld().getUID();
        var bounds = cat.getBoundingBox();
        for (int x = (int) Math.floor(bounds.getMinX()); x < bounds.getMaxX(); x++) {
            for (int z = (int) Math.floor(bounds.getMinZ()); z < bounds.getMaxZ(); z++) {
                for (int y = (int) Math.floor(bounds.getMinY()); y < bounds.getMaxY(); y++) {
                    schedule(new FoliaBlockPosition(world, x, y - 1, z), Change.ACCESS);
                }
            }
        }
    }

    /** @param event 伸出时活塞本体、头部和推块前后格都可能改变下方箱子的开盖条件 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void extended(BlockPistonExtendEvent event) {
        if (!event.isCancelled()) {
            piston(event.getBlock(), event.getDirection(), event.getBlocks());
        }
    }

    /** @param event 非黏性活塞或空拉的移动列表为空，仍须核对收回的活塞头 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void retracted(BlockPistonRetractEvent event) {
        if (!event.isCancelled()) {
            piston(event.getBlock(), event.getDirection(), event.getBlocks());
        }
    }

    /** 拉块时移动方向与活塞朝向相反。仅从本体读取朝向，跨区的落点按坐标计算。 */
    private void piston(Block base, BlockFace movement, List<Block> moved) {
        synchronized (this) {
            if (chunks.isEmpty()) {
                return;
            }
        }
        var world = base.getWorld().getUID();
        var facing = base.getBlockData() instanceof Directional piston ? piston.getFacing() : movement;
        var affected = new HashSet<FoliaBlockPosition>();
        affected.add(below(world, base, BlockFace.SELF));
        affected.add(below(world, base, facing));
        for (var block : moved) {
            affected.add(below(world, block, BlockFace.SELF));
            affected.add(below(world, block, movement));
        }
        affected.forEach(position -> schedule(position, Change.PISTON));
    }

    /** 坐标来自事件的原位置，绝不通过相邻方块读取目标区块。 */
    private static FoliaBlockPosition below(UUID world, Block block, BlockFace offset) {
        return new FoliaBlockPosition(world, block.getX() + offset.getModX(),
                block.getY() + offset.getModY() - 1, block.getZ() + offset.getModZ());
    }

    /** @param event 只处理最终爆炸清单 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exploded(BlockExplodeEvent event) {
        event.blockList().forEach(this::replaced);
    }

    /** @param event 实体爆炸和方块爆炸采用同一身份规则 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exploded(EntityExplodeEvent event) {
        event.blockList().forEach(this::replaced);
    }

    /**
     * 新放半箱已有确定的连接方向，邻箱可能尚未更新形态。即使收集器暂时卸载也必须废掉旧签。
     * 上方遮挡的变化只重新验权，不改变原箱身份。
     */
    private void replaced(Block block) {
        var pos = FoliaBlockPosition.capture(block);
        schedule(new FoliaBlockPosition(pos.worldId(), pos.x(), pos.y() - 1, pos.z()), Change.STRUCTURE);
        if (block.getType() != Material.CHEST && block.getType() != Material.BARREL
                && block.getType() != Material.HOPPER) {
            return;
        }
        invalidate(block);
        if (!(block.getBlockData() instanceof Chest chest) || chest.getType() == Chest.Type.SINGLE) {
            return;
        }
        int side = chest.getType() == Chest.Type.LEFT ? 1 : -1;
        var facing = chest.getFacing();
        var other = new FoliaBlockPosition(pos.worldId(), pos.x() - side * facing.getModZ(), pos.y(),
                pos.z() + side * facing.getModX());
        var world = block.getWorld();
        if (Bukkit.isOwnedByCurrentRegion(world, other.chunkX(), other.chunkZ())
                && execution.visitLoadedBlock(world, other, this::invalidate)) {
            return;
        }
        synchronized (this) {
            if (closed || !retiring.computeIfAbsent(new ChunkKey(other), ignored -> new HashSet<>()).add(other)) {
                return;
            }
            scheduleRevocation(other);
        }
    }

    /** 调用方持有订阅锁。目标区块当时不可用时，由下次实际加载事件继续撤签。 */
    private void scheduleRevocation(FoliaBlockPosition position) {
        var task = execution.runAtBlock(position, block -> revokePending(position, block)).toCompletableFuture();
        revocations.add(task);
        task.whenComplete((ignored, failure) -> {
            synchronized (this) {
                revocations.remove(task);
            }
            report(position, failure);
        });
    }

    /** 邻箱撤签和旧交付到达目标区域的顺序不定。任一先到都须先撤签，卸载时保留待撤位置。 */
    void revokePending(FoliaBlockPosition position, Block block) {
        var key = new ChunkKey(position);
        Set<FoliaBlockPosition> positions;
        synchronized (this) {
            positions = retiring.get(key);
            if (positions == null || !positions.contains(position)) {
                return;
            }
        }
        if (block.getType() == Material.CHEST) {
            invalidate(block);
        }
        synchronized (this) {
            positions.remove(position);
            if (positions.isEmpty()) {
                retiring.remove(key, positions);
            }
        }
    }

    /** 已经取得交付票的实物由引导完成原动作，其封签在结案前不能被事件提前撤销。 */
    private boolean held(FoliaBlockPosition position) {
        return storage.bridge().held(position.worldId(), position.x(), position.y(), position.z());
    }

    /** 排队中的预览、换箱和撤签都只在目标域实际写入时领取本轮改签票。 */
    @Nullable UUID identity(FoliaBlockPosition position, Container container, boolean preview) {
        var current = ContainerSeal.identity(container);
        if (current != null || !preview || closed || held(position)) {
            return current;
        }
        return sites.editSeal(position, () -> ContainerSeal.sign(container)) ? ContainerSeal.identity(container) : null;
    }

    /** 对实时发现的合箱同样撤销旧签，查询本身不得绕过写者准入。 */
    ContainerSeal.Access access(Block block, @Nullable Ref expected) {
        var access = ContainerSeal.access(block, expected);
        if ("double_chest".equals(access.reason())) {
            revoke(block, FoliaBlockPosition.capture(block));
        }
        return access;
    }

    private void revoke(Block block, FoliaBlockPosition position) {
        if (!closed && !held(position) && block.getState(false) instanceof Container container
                && !container.isSnapshot() && container.getPersistentDataContainer().has(ContainerSeal.ID)) {
            sites.editSeal(position, () -> ContainerSeal.revoke(container));
        }
    }

    /** 撤签先于延后的通知，防止旧计划在原箱恢复单箱后落地。 */
    private void invalidate(Block block) {
        var position = FoliaBlockPosition.capture(block);
        revoke(block, position);
        schedule(position, Change.STRUCTURE);
    }

    /** @param event 撤销本轮加载的试装和复读，保留订阅及实物封签，立即通知失效 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void unloaded(ChunkUnloadEvent event) {
        var key = new ChunkKey(event.getChunk());
        List<Runnable> changes = new ArrayList<>();
        synchronized (this) {
            var positions = chunks.get(key);
            if (positions == null) {
                return;
            }
            for (var watch : positions.values()) {
                watch.unloaded = true;
                watch.plans.clear();
                watch.cancel();
                collect(watch, changes, true, true);
            }
        }
        notifyChanges(changes);
    }

    /** 卸载通知发出时区块可能尚未移除，禁止回调提前读出仍可交付的旧状态。 */
    synchronized boolean isUnloaded(FoliaBlockPosition position) {
        var watch = find(position);
        return watch != null && watch.unloaded;
    }

    /** @param event 只唤醒本区块涉及的位置，实际交付仍须重新核验封签 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void loaded(ChunkLoadEvent event) {
        var key = new ChunkKey(event.getChunk());
        List<FoliaBlockPosition> positions;
        synchronized (this) {
            var revoking = retiring.get(key);
            if (revoking != null) {
                List.copyOf(revoking).forEach(this::scheduleRevocation);
            }
            var watched = chunks.get(key);
            if (watched == null) {
                return;
            }
            for (var watch : watched.values()) {
                watch.unloaded = false;
                // 首次登记可能已错过卸载事件，加载本身也要使前一次访问的取消凭据失效。
                watch.checks.replaceAll((ref, previous) -> new Check(previous.reason()));
            }
            positions = List.copyOf(watched.keySet());
        }
        positions.forEach(position -> schedule(position, Change.STRUCTURE));
    }

    /** 同一位置的多个事件合并为一次复读，覆盖范围较大的通知优先。 */
    private synchronized void schedule(FoliaBlockPosition position, Change change) {
        var watch = find(position);
        if (watch == null || watch.unloaded || change == Change.SLOTS && watch.waiting.isEmpty()
                && watch.ports.isEmpty()) {
            return;
        }
        if (change.compareTo(watch.change) > 0) {
            watch.change = change;
        }
        if (watch.pending != null) {
            return;
        }
        long generation = watch.generation;
        var pending = execution.runAtBlock(position, block -> inspect(position, watch, generation, block))
                .toCompletableFuture();
        if (watch.pending == null) {
            track(position, watch, pending);
        }
    }

    /** 只清理当前这一段调度，避免首次到达目标区时结束了刚登记的活塞延后复读。 */
    private void track(FoliaBlockPosition position, Watch watch, CompletableFuture<Void> pending) {
        watch.pending = pending;
        pending.whenComplete((ignored, failure) -> {
            synchronized (this) {
                if (watch.pending == pending) {
                    watch.pending = null;
                }
            }
            report(position, failure);
        });
    }

    /** 面板只关心结构和开关事件。已选目标还要核验实际身份、访问变化和待收产品能否装入。 */
    private void inspect(FoliaBlockPosition position, Watch watch, long generation, Block block) {
        Change change;
        boolean bound;
        synchronized (this) {
            if (find(position) != watch || watch.generation != generation) {
                return;
            }
            change = watch.change;
            if (change == Change.PISTON) {
                watch.change = Change.STRUCTURE;
            } else {
                watch.change = Change.SLOTS;
                watch.pending = null;
            }
            bound = !watch.subscribers.isEmpty();
        }
        if (change == Change.PISTON) {
            // 26.3 活塞在两次半格移动后才落定。每批事件只在目标区延后复读，不把移动中的方块当空气。
            var pending = execution.runAtBlockLater(block, 3,
                    current -> inspect(position, watch, generation, current)).toCompletableFuture();
            synchronized (this) {
                if (find(position) == watch && watch.generation == generation) {
                    track(position, watch, pending);
                } else {
                    pending.cancel(false);
                }
            }
            return;
        }
        Set<StackSample> ready = new HashSet<>();
        var container = bound ? access(block, null).value() : null;
        var id = container == null ? null : ContainerSeal.identity(container);
        var ref = id == null ? null : new Ref(position, block.getType(), id);
        Set<StackSample> waiting;
        synchronized (this) {
            // 新箱可能已由别的页面签过名，不能用旧箱的等候产品探查它的库存。
            waiting = ref == null ? Set.of() : Set.copyOf(watch.waiting.getOrDefault(ref, Set.of()));
        }
        if (container != null && !waiting.isEmpty()) {
            var inventory = ContainerSeal.inventory(container);
            for (var sample : waiting) {
                if (FoliaInventoryPacking.fitBatches(inventory.getStorageContents(), sample.item(1),
                        inventory.getMaxStackSize(), 1, 1) > 0) {
                    ready.add(sample);
                }
            }
        }
        List<Runnable> changes = new ArrayList<>();
        synchronized (this) {
            if (find(position) != watch || watch.generation != generation) {
                return;
            }
            boolean wake = change == Change.STRUCTURE || !ready.isEmpty() || !Objects.equals(watch.lastId, id);
            if (ref != null && !ready.isEmpty()) {
                var remaining = watch.waiting.get(ref);
                if (remaining != null) {
                    remaining.removeAll(ready);
                    if (remaining.isEmpty()) {
                        watch.waiting.remove(ref);
                    }
                }
            }
            if (bound) {
                watch.lastId = id;
            }
            collect(watch, changes, bound && wake, change != Change.SLOTS);
        }
        notifyChanges(changes);
    }

    /** 同一实物只需唤醒一次物流，页面按独立订阅通知。调用方持有订阅锁。 */
    private void collect(Watch watch, List<Runnable> changes, boolean wake, boolean refresh) {
        changes.addAll(watch.ports.values());
        if (wake) {
            Set<Ref> targets = new HashSet<>();
            watch.subscribers.forEach((collector, notify) -> {
                var ref = collectors.get(collector);
                if (targets.add(ref)) {
                    changes.add(() -> notify.accept(ref));
                }
            });
        }
        if (refresh) {
            // 前一条通知也可能关闭页面，交给菜单之前按登记令牌再确认一次。
            watch.observers.keySet().forEach(token -> changes.add(() -> {
                Runnable changed;
                synchronized (this) {
                    changed = closed ? null : watch.observers.get(token);
                }
                if (changed != null) {
                    changed.run();
                }
            }));
        }
    }

    /** 在订阅锁之外逐项通知，一个已失效的页面不能阻断其他机器或页面复核。 */
    private void notifyChanges(List<Runnable> changes) {
        for (var change : changes) {
            try {
                change.run();
            } catch (RuntimeException failure) {
                logger.error("工坊物流", "箱桶变化通知失败。", failure);
            }
        }
    }

    /** 调用方持有订阅锁，只检查实际涉及的区块和位置。 */
    private @Nullable Watch find(FoliaBlockPosition position) {
        var positions = chunks.get(new ChunkKey(position));
        return positions == null ? null : positions.get(position);
    }

    /** 目标区块卸载属于正常暂停，其他失败带位置记录。 */
    private void report(FoliaBlockPosition position, @Nullable Throwable failure) {
        if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
            logger.error("工坊物流", "核对箱桶现场失败：" + position, TaskFuture.unwrapException(failure));
        }
    }

    /** 撤监听并清理待执行的复读任务，重复关闭不重复注销。 */
    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            HandlerList.unregisterAll(this);
            retiring.clear();
            Set.copyOf(revocations).forEach(task -> task.cancel(false));
            revocations.clear();
            chunks.values().forEach(positions -> positions.values().forEach(Watch::cancel));
            collectors.clear();
            ports.clear();
            chunks.clear();
        }
    }

    /**
     * 每次现场核对或重新加载都发布独立结果。原因相同也按实例区分，避免迟到的取消污染新结果。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Check(@Nullable String reason) {
    }

    /**
     * 跨域请求在试装前没有计划。试装成功后只弱引用执行闭包所持计划，并标记是否有剩余产品。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Pending(@Nullable WeakReference<Transfer.Plan> plan, boolean partial) {
    }

    /**
     * 分世界的区块索引，目标订阅与原版交付队列共用同一物理单元。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record ChunkKey(UUID world, int x, int z) {
        ChunkKey(FoliaBlockPosition position) {
            this(position.worldId(), position.chunkX(), position.chunkZ());
        }

        private ChunkKey(Chunk chunk) {
            this(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        }
    }

    /**
     * 按复读优先级递增排列，活塞移动须在目标区域待方块落定后复核结构。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private enum Change {
        SLOTS, ACCESS, STRUCTURE, PISTON
    }

    /**
     * 单个现场的收集、分弓订阅及待复核品种，均由本轮监听实例保护。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.14.0
     */
    private static final class Watch {
        private final Map<MachineRef, Consumer<Ref>> subscribers = new HashMap<>();
        private final Map<MachineRef, Runnable> ports = new HashMap<>();
        private final Map<Object, Runnable> observers = new HashMap<>();
        private final Map<MachineRef, Pending> plans = new HashMap<>();
        private final Map<Ref, Check> checks = new HashMap<>();
        private final Map<Ref, Set<StackSample>> waiting = new HashMap<>();
        private @Nullable CompletableFuture<Void> pending;
        private Change change = Change.SLOTS;
        private @Nullable UUID lastId;
        private boolean unloaded;
        private long generation;

        /** 取消完成阶段后，已经领取的旧回调仍须凭代次拒绝。 */
        private void cancel() {
            generation++;
            if (pending != null) {
                pending.cancel(false);
                pending = null;
            }
            change = Change.SLOTS;
        }
    }
}
