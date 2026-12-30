package org.zexnocs.folia.storage.player;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.core.Holder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentTarget;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.minecraft.world.level.storage.TagValueOutput;
import org.bukkit.craftbukkit.inventory.CraftContainer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.spigotmc.SpigotConfig;
import org.zexnocs.folia.storage.FoliaNativeProof;
import org.zexnocs.folia.storage.FoliaStorageFiles;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Folia 26.3 第 31 构建的玩家文件接管。实体域只读取和深拷贝原生状态，
 * 正式发布由单玩家有序写者完成。登录代次和改槽权不会交给下一次连接。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public final class FoliaPlayerStorage {
    static final String GENERATION = "TeaNekoPlayerGeneration";
    private static final ConcurrentHashMap<UUID, FoliaPlayerWriter> WRITERS = new ConcurrentHashMap<>();
    private static final ExecutorService IO = Executors.newVirtualThreadPerTaskExecutor();

    private FoliaPlayerStorage() {
    }

    /** @return 当前实体使用的原版玩家文件，不能由客户端名称推导 */
    public static Path file(ServerPlayer player) {
        return path(player.level().getServer().getPlayerList().playerIo, player.getUUID());
    }

    private static Path path(PlayerDataStorage storage, UUID player) {
        return storage.getPlayerDir().toPath().toAbsolutePath().normalize().resolve(player + ".dat");
    }

    /**
     * 图腾和受击触发的附魔可以原地消耗手持物。逐手检查参与本次计划的装备，
     * 让未涉及的救命物品和护甲继续按原版生效。双手扣件还须保持选中原主手。
     *
     * @param player 即将捕获前像或执行改槽的原玩家
     * @param slots 本次参与交付的槽位，双手扣件时副手在前
     * @return 能否在不干扰现有装备受击效果的前提下保护全部参与槽
     */
    public static boolean ready(ServerPlayer player, int[] slots) {
        if (!ready(player)) {
            return false;
        }
        var inventory = player.getInventory();
        if (slots[0] == Inventory.SLOT_OFFHAND && slots.length == 2 && slots[1] != inventory.getSelectedSlot()) {
            return false;
        }
        for (int slot : slots) {
            if (slot != Inventory.SLOT_OFFHAND && slot != inventory.getSelectedSlot()) {
                continue;
            }
            var hand = slot == Inventory.SLOT_OFFHAND ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND;
            var item = inventory.getItem(slot);
            if (item.has(DataComponents.DEATH_PROTECTION)
                    || item.getEnchantments().keySet().stream().map(Holder::value)
                    .filter(enchantment -> enchantment.matchingSlot(hand))
                    .flatMap(enchantment -> enchantment.getEffects(EnchantmentEffectComponents.POST_ATTACK).stream())
                    .anyMatch(effect -> effect.enchanted() == EnchantmentTarget.VICTIM)) {
                return false;
            }
        }
        return true;
    }

    /** @return 只有玩家当前的储物槽可以独占且没有临时物品需要回收时才可开始交付 */
    public static boolean ready(ServerPlayer player) {
        TickThread.ensureTickThread(player, "必须在玩家实体域核对储物槽");
        return !SpigotConfig.disablePlayerDataSaving && player.getBukkitEntity().isPersistent()
                && player.isAlive() && !player.isRemoved() && !player.hasDisconnected()
                && !player.isChangingDimension() && player.connection != null && !player.connection.isDisconnected()
                && !player.isUsingItem() && !player.isFallFlying() && !player.isAutoSpinAttack()
                && !((IFoliaPlayerDeferred) player).teaneko$actions().pending()
                && !player.gameMode.hasDelayedDestroy && player.inventoryMenu.getCraftSlots().isEmpty()
                && player.inventoryMenu.getCarried().isEmpty() && player.containerMenu.getCarried().isEmpty()
                && (player.containerMenu == player.inventoryMenu || player.containerMenu instanceof CraftContainer)
                && player.level().getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }

    /**
     * 捕获前像时取得独占权，捕获后像时要求同连接、同票且已完成整份计划。
     *
     * @param player 当前持有玩家的实体域
     * @param fact 桥接层核实的本次票据
     * @param slots 本票实际写入顺序
     * @return 正式文件同步并精确复读后的完成阶段
     */
    public static CompletionStage<Void> save(ServerPlayer player, FoliaStorageFact fact, int[] slots) {
        // 领票改槽后的网络断开不得取消后像。文件、实体代和原票仍由写者复查。
        TickThread.ensureTickThread(player, "必须在玩家实体域捕获原生快照");
        if (fact.applied() ? SpigotConfig.disablePlayerDataSaving || !player.getBukkitEntity().isPersistent()
                : !ready(player)) {
            throw new IllegalStateException("当前玩家不能取得原生保存证明");
        }
        var id = player.getUUID();
        var file = file(player);
        var writer = WRITERS.computeIfAbsent(id, key -> {
            var created = new FoliaPlayerWriter(file, key, 0, null, IO);
            created.entity = player.getId();
            return created;
        });
        synchronized (writer) {
            if (!writer.file.equals(file)) {
                throw new IllegalStateException("玩家实际存储位置已经改变：" + id);
            }
            writer.reserve(player.getId(), fact);
            writer.offhand = slots[0] == Inventory.SLOT_OFFHAND;
            var completion = capture(writer, player, fact);
            writer.mutated = false;
            return completion;
        }
    }

    /**
     * 同一实体回调内的唯一改槽窗口。异常交回调用方验证回滚，授权在异常时也立即失效。
     *
     * @param player 原连接玩家
     * @param token 已取得的单元票
     * @param slots 正向写入的有序储物槽
     * @param action 含逆向回滚及业务回执的同步提交
     * @return 完整改槽返回真，尚未认领或已完整恢复返回假
     */
    public static boolean mutate(ServerPlayer player, UUID token, int[] slots, BooleanSupplier action) {
        var writer = WRITERS.get(player.getUUID());
        if (writer == null) {
            throw new IllegalStateException("玩家未受保护");
        }
        if (!ready(player, slots)) {
            return false;
        }
        synchronized (writer) {
            writer.begin(player.getId(), token, slots);
            try {
                writer.mutated = writer.mutation.execute(action);
                return writer.mutated;
            } finally {
                writer.mutation = null;
            }
        }
    }

    /**
     * 复用原版的物品转换和储物槽布局，跳过 CraftInventoryPlayer 对单槽立即发送的更新。
     *
     * @param player 原生背包所属玩家
     * @param slot 本票授权的储物槽
     * @param item 写入物品，空值表示清空
     * @return 已由原生窗口处理该写入
     */
    public static boolean setSlot(Player player, int slot, @Nullable ItemStack item) {
        var writer = WRITERS.get(player.getUUID());
        if (writer == null || writer.token == null) {
            return false;
        }
        synchronized (writer) {
            if (writer.entity != player.getId() || writer.mutation == null) {
                throw new IllegalStateException("玩家背包正在保存，不能写入其他物品");
            }
            writer.mutation.claim(slot);
            var inventory = player.getInventory();
            if (slot == inventory.getSelectedSlot() && item != null
                    && !item.isSimilar(player.getBukkitEntity().getInventory().getItem(slot))) {
                writer.hideSelected = true;
            }
            var stack = CraftItemStack.asNMSCopy(item);
            if (slot == Inventory.SLOT_OFFHAND) {
                inventory.equipment.set(EquipmentSlot.OFFHAND, stack);
            } else {
                inventory.getNonEquipmentItems().set(slot, stack);
            }
            return true;
        }
    }

    /** @return 此玩家的实物仍在等待持久化或业务结案 */
    public static boolean held(Player player) {
        var writer = WRITERS.get(player.getUUID());
        return writer != null && writer.token != null;
    }

    /** @return 本张未结案的票是否包含副手，其他票不干预装备更新 */
    public static boolean holdsOffhand(Player player) {
        var writer = WRITERS.get(player.getUUID());
        return writer != null && writer.token != null && writer.offhand;
    }

    /** @return 主手填空或换品后尚未结案，新物品暂不能用作战斗装备 */
    public static boolean unpublishedHand(Player player) {
        var writer = WRITERS.get(player.getUUID());
        return writer != null && writer.token != null && writer.hideSelected;
    }

    /**
     * 只在当前区域的断开分支或连接自身的断开检查调用，不干预其他登录阶段。
     *
     * @param connection 已经关闭的网络连接
     * @return 原实体上仍有必须先于离服保存执行的动作
     */
    public static boolean deferDisconnect(Connection connection) {
        var player = connection.getPlayer();
        return player != null && held(player) && ((IFoliaPlayerDeferred) player).teaneko$actions().pending();
    }

    /** @return 此玩家已经接管原版普通保存，禁止同步强制读写绕过保存队列 */
    public static boolean managed(UUID player) {
        return WRITERS.containsKey(player);
    }

    /** @return 正在提交的单元或尚未发布完毕的离服保存需要推迟新连接 */
    public static boolean busy(UUID player) {
        var writer = WRITERS.get(player);
        return writer != null && writer.busy();
    }

    /**
     * 在原版自动保存、离服和最终保存的调用点同步捕获，返回后写者独占脱离玩家的副本。
     *
     * @return 是否已经接管本次保存
     */
    public static boolean ordinary(PlayerDataStorage storage, Player player) {
        var writer = WRITERS.get(player.getUUID());
        if (writer == null) {
            return false;
        }
        synchronized (writer) {
            if (writer.entity != player.getId()) {
                return true;
            }
            if (writer.unmarked()) {
                return false;
            }
            try {
                if (!writer.file.equals(path(storage, writer.id)) || SpigotConfig.disablePlayerDataSaving
                        || writer.mutated || writer.mutation != null) {
                    throw new IllegalStateException("玩家原生保存被禁用或试图保存未完成的改槽：" + writer.id);
                }
                // 死亡事件尚未清空背包时，不能把零血量与未掉落的物品同时保存。释放时合并捕获。
                if (writer.token == null || !((IFoliaPlayerDeferred) player).teaneko$actions().dying()) {
                    capture(writer, player, null);
                }
            } catch (RuntimeException failure) {
                FoliaStorageFiles.fail(failure);
            }
        }
        return true;
    }

    /** 捕获期间禁止重入普通保存，原生编码报告任何遗漏都不能签发证明。 */
    private static CompletableFuture<Void> capture(FoliaPlayerWriter writer, Player player, FoliaStorageFact fact) {
        if (writer.capturing) {
            throw new IllegalStateException("重入玩家快照捕获：" + writer.id);
        }
        writer.capturing = true;
        try {
            var problems = new ProblemReporter.Collector(player.problemPath());
            var output = TagValueOutput.createWithContext(problems, player.registryAccess());
            player.saveWithoutId(output);
            var snapshot = output.buildResult().copy();
            if (!problems.isEmpty() || snapshot.readQuiet("UUID", UUIDUtil.CODEC).filter(writer.id::equals).isEmpty()
                    || snapshot.getList("Inventory").isEmpty() || snapshot.getInt("DataVersion").orElse(-1) != 5023) {
                throw new IllegalStateException("原生玩家快照编码不完整：" + writer.id + "，" + problems.getReport());
            }
            return writer.enqueue(snapshot, fact);
        } finally {
            writer.capturing = false;
        }
    }

    /**
     * 只解开匹配的票。异步线程仅从原生并发玩家目录取得调度器，所有实际玩家操作回到实体域。
     *
     * @param playerId 原玩家身份
     * @param token 本次已经结束的独占票
     * @return 原域续行或确认离线后的完成阶段
     */
    public static CompletionStage<Void> release(UUID playerId, UUID token) {
        var writer = WRITERS.get(playerId);
        if (writer == null) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> result;
        synchronized (writer) {
            if (!token.equals(writer.token)) {
                return CompletableFuture.completedFuture(null);
            }
            if (writer.releasing != null) {
                return writer.releasing.copy();
            }
            result = new CompletableFuture<>();
            writer.releasing = result;
        }
        try {
            var player = MinecraftServer.getServer().getPlayerList().getPlayer(playerId);
            if (player == null || !player.getBukkitEntityRaw().taskScheduler.schedule(
                    entity -> finish(writer, token, (ServerPlayer) entity, result),
                    retired -> finish(writer, token, null, result), 1L)) {
                finish(writer, token, null, result);
            }
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
            FoliaStorageFiles.fail(failure);
        }
        return result.copy();
    }

    /** 清除旧票后续行死亡和发物，原版重生会切换执行域，因此最后才允许重生。 */
    private static void finish(FoliaPlayerWriter writer, UUID token, @Nullable ServerPlayer player,
                               CompletableFuture<Void> result) {
        try {
            boolean resume;
            synchronized (writer) {
                resume = token.equals(writer.token) && player != null && writer.entity == player.getId();
                if (token.equals(writer.token)) {
                    writer.token = null;
                    writer.releasing = null;
                    writer.mutated = false;
                }
            }
            if (resume && player != null) {
                var actions = ((IFoliaPlayerDeferred) player).teaneko$actions();
                actions.resume(() -> {
                    if (actions.dying()) {
                        synchronized (writer) {
                            capture(writer, player, null);
                        }
                    }
                    if (!player.hasDisconnected() && !player.isRemoved() && !player.connection.isDisconnected()) {
                        player.containerMenu.sendAllDataToRemote();
                    }
                });
            }
            // 离服保存或刚续行的死亡掉落可能已有新捕获。不能在这些写者真正退出前回报本票排空。
            writer.completion().whenComplete((ignored, failure) -> {
                if (failure == null) {
                    result.complete(null);
                } else {
                    result.completeExceptionally(failure);
                }
            });
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
            FoliaStorageFiles.fail(failure);
        }
    }

    /** 记录 #31 首次装入的实体号。同服重生和跨维度保留同一原生玩家对象。 */
    public static void enter(ServerPlayer player) {
        var writer = WRITERS.get(player.getUUID());
        if (writer != null) {
            synchronized (writer) {
                writer.checkLogin(file(player));
                writer.entity = player.getId();
            }
        }
    }

    /** 离服保存完成捕获后注销实体代，旧实体迟到的保存不再有写权。 */
    public static void leave(ServerPlayer player) {
        var writer = WRITERS.get(player.getUUID());
        if (writer != null) {
            synchronized (writer) {
                if (writer.entity == player.getId()) {
                    writer.entity = 0;
                }
            }
        }
    }

    /**
     * 仅从受保护的正式路径装入同版本玩家档。首次登记后尚未发布任何快照时允许没有文件。
     *
     * @param storage 原版实际装档目录
     * @param profile 玩家登录身份
     * @param loaded 接管本次装档时同步提供正式文件，没有接管时由原版装档
     */
    public static void login(PlayerDataStorage storage, NameAndId profile, Consumer<Optional<CompoundTag>> loaded) {
        var writer = WRITERS.get(profile.id());
        if (writer == null && !managed(UUIDUtil.createOfflinePlayerUUID(profile.name()))) {
            return;
        }
        var path = path(storage, profile.id());
        if (writer != null) {
            writer.checkLogin(path);
        }
        try {
            var tag = read(path, false);
            if (writer != null) {
                writer.checkLoaded(path, tag);
            } else if (tag.isEmpty()) {
                throw new IOException("禁止将受保护玩家文件按旧名称改作其他身份");
            }
            loaded.accept(tag);
        } catch (IOException failure) {
            throw new UncheckedIOException("受保护的玩家文件不可回退：" + profile.id(), failure);
        }
    }

    /**
     * 不建立在线写者。物理代次与原生标记必须同时存在或同时缺失。
     *
     * @param file 独占的正式文件
     * @param repair 是否重新同步文件与目录
     * @return 实际存档，尚未保存时为空
     * @throws IOException 正式文件损坏、玩家身份或标记不符
     */
    public static Optional<CompoundTag> read(Path file, boolean repair) throws IOException {
        var current = new FoliaPlayerDisk(file.toAbsolutePath().getParent(), id(file)).recover(repair);
        if (current.isPresent()) {
            var root = current.get();
            if (FoliaNativeProof.read(root).isPresent() != (generation(root) > 0)) {
                throw new IOException("玩家保存代次与原生标记不匹配：" + file);
            }
        }
        return current;
    }

    /**
     * 原版世界开启前用持久登记恢复玩家写者。首次预留未发布过前像的文件交上层按水位裁定。
     *
     * @param file 登记的原版正式路径
     * @param repair 是否重新同步发布结果
     * @throws IOException 登记位置或玩家正式文件冲突
     */
    public static void recover(Path file, boolean repair) throws IOException {
        var id = id(file);
        var path = file.toAbsolutePath().normalize();
        var current = read(path, repair);
        var fact = current.isPresent() ? FoliaNativeProof.read(current.get()) : Optional.<FoliaStorageFact>empty();
        long generation = current.isPresent() ? generation(current.get()) : 0;
        var writer = new FoliaPlayerWriter(path, id, generation, fact.orElse(null), IO);
        var prior = WRITERS.putIfAbsent(id, writer);
        if (prior != null) {
            prior.checkLoaded(path, current);
        }
    }

    /** 旧档没有物理代次，已有代次的类型或数值错误必须显式拒绝。 */
    static long generation(CompoundTag tag) throws IOException {
        if (!tag.contains(GENERATION)) {
            return 0;
        }
        if (!(tag.get(GENERATION) instanceof LongTag value) || value.longValue() <= 0) {
            throw new IOException("玩家文件物理代次无效");
        }
        return value.longValue();
    }

    /** 防止外部登记通过错误文件名切换玩家身份。 */
    private static UUID id(Path file) throws IOException {
        String name = file.getFileName().toString();
        try {
            if (name.length() == 40 && name.endsWith(".dat")) {
                return UUID.fromString(name.substring(0, 36));
            }
        } catch (IllegalArgumentException failure) {
            throw new IOException("无法识别玩家文件名：" + name, failure);
        }
        throw new IOException("玩家文件名不符合原版格式：" + name);
    }

    /** 仅由原版所有玩家保存结束后的停服线程调用，不再依赖实体调度。 */
    public static void shutdown() {
        try {
            var completions = WRITERS.values().stream().map(FoliaPlayerWriter::completion)
                    .toArray(CompletableFuture<?>[]::new);
            CompletableFuture.allOf(completions).get(30, TimeUnit.SECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("停服等待玩家存档时被中断", failure);
        } catch (ExecutionException | TimeoutException failure) {
            throw new IllegalStateException("停服未能确认全部玩家存档", failure);
        } finally {
            IO.shutdown();
        }
    }
}
