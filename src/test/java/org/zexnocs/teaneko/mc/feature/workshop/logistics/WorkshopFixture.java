package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jspecify.annotations.Nullable;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 替代工坊公共账务和游戏借用边界，按一次提交同时发布盆、仓、玩家实交和关系。
 * 物流主流程、匹配、路由、轮转和交付使用生产入口。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorkshopFixture implements IWorkshop, AutoCloseable {
    final UUID world = UUID.randomUUID();
    final UUID owner = UUID.randomUUID();
    final FoliaOnlinePlayerRef actor = new FoliaOnlinePlayerRef(owner, "Felix", UUID.randomUUID());
    final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    final ContainerTarget containers = mock(ContainerTarget.class);
    final IFoliaItemRegistry items = mock(IFoliaItemRegistry.class);
    final Player player = mock(Player.class);
    final PlayerInventory inventory = mock(PlayerInventory.class);
    final StackSample ear = new StackSample(1, "AQ==", 64);
    final StackSample wheat = new StackSample(1, "Ag==", 64);
    final StackSample renamed = new StackSample(1, "Aw==", 64);
    final StackSample small = new StackSample(1, "BA==", 16);
    final Map<MachineRef, Map<String, Object>> data = new LinkedHashMap<>();
    final Map<MachineRef, Transfer.Offer> products = new LinkedHashMap<>();
    final Map<MachineRef, Long> revisions = new HashMap<>();
    final Set<MachineRef> offline = new HashSet<>();
    final Set<MachineRef> held = new HashSet<>();
    final Set<MachineRef> due = new HashSet<>();
    final List<MachineRef> successes = new ArrayList<>();
    final List<DeliveryRound.Line> feedback = new ArrayList<>();
    final LogisticsSettings settings = new LogisticsSettings(this, containers, execution, items);
    final SiloAccess access = new SiloAccess(this, execution);
    final DeliveryRound round = new DeliveryRound(this, execution, containers, items,
            feedback::add, target -> {});
    final MockedStatic<ItemStack> factory;
    int room = 64;
    int carried;
    boolean permitted = true;
    boolean ready = true;
    Runnable beforeCommit = () -> {};
    boolean rejectNext;
    Runnable beforeSubmit = () -> {};

    WorkshopFixture() {
        FoliaMenuTypeFixture.initialize();
        when(player.getInventory()).thenReturn(inventory);
        when(player.getUniqueId()).thenReturn(owner);
        when(execution.runAtBlock(any(), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            action.accept(mock(Block.class));
            return completedFuture(null);
        });
        when(execution.supplyForPlayer(any(), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            return completedFuture(action.apply(player));
        });
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                .thenAnswer(call -> stack(call.<byte[]>getArgument(0)[0], 1));
        factory.when(() -> ItemStack.of(Material.WHEAT)).thenAnswer(call -> stack(2, 1));
        var key = new NamespacedKey("teaneko", "cat_tail_ear");
        when(items.create(key, 1)).thenAnswer(call -> stack(1, 1));
        when(items.keyOf(any())).thenAnswer(call ->
                call.<ItemStack>getArgument(0).getType() == Material.PAPER ? Optional.of(key) : Optional.empty());
    }

    ItemStack stack(int id, int count) {
        var item = mock(ItemStack.class);
        when(item.getAmount()).thenReturn(count);
        when(item.getMaxStackSize()).thenReturn(id == 4 ? 16 : 64);
        when(item.getType()).thenReturn(id == 2 ? Material.WHEAT : Material.PAPER);
        when(item.serializeAsBytes()).thenReturn(new byte[]{(byte) id});
        when(item.clone()).thenAnswer(call -> stack(id, 1));
        when(item.isSimilar(any())).thenAnswer(call -> call.<ItemStack>getArgument(0).serializeAsBytes()[0] == id);
        return item;
    }

    MachineRef place(NamespacedKey key, int x, int z) {
        return register(new MachineRef(new FoliaBlockPosition(world, x, 65, z), key, UUID.randomUUID(), owner));
    }

    MachineRef register(MachineRef ref) {
        data.put(ref, new HashMap<>());
        revisions.put(ref, 1L);
        return ref;
    }

    void route(MachineRef machine, Object configuration) {
        data.get(machine).put(NetworkRoutes.KEY, configuration);
        revisions.merge(machine, 1L, Long::sum);
    }

    void product(MachineRef planter, StackSample sample, int amount) {
        revisions.merge(planter, 1L, Long::sum);
        products.put(planter, new Transfer.Offer(planter, revision(planter), sample, amount));
    }

    int count(MachineRef planter) {
        return products.get(planter).available();
    }

    static <T> T await(CompletionStage<T> work) throws Exception {
        return work.toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    @Override
    public IWorkshopSites sites() {
        throw new AssertionError("物流不应直接操作公用落点。");
    }

    @Override
    public List<MachineRef> machines(UUID owner) {
        return data.keySet().stream().filter(ref -> owner.equals(ref.ownerId())).toList();
    }

    @Override
    public @Nullable MachineRef at(FoliaBlockPosition position) {
        return data.keySet().stream().filter(ref -> ref.position().equals(position)).findFirst().orElse(null);
    }

    @Override
    public @Nullable MachineRef find(UUID id) {
        return data.keySet().stream().filter(ref -> ref.instanceId().equals(id)).findFirst().orElse(null);
    }

    @Override
    public boolean ready() {
        return ready;
    }

    @Override
    public boolean online(MachineRef ref) {
        return data.containsKey(ref) && !offline.contains(ref);
    }

    @Override
    public boolean pending(MachineRef ref) {
        return held.contains(ref);
    }

    @Override
    public long revision(MachineRef ref) {
        return revisions.getOrDefault(ref, -1L);
    }

    @Override
    public <T> T read(MachineRef ref, String key, Class<T> type, T initial) {
        return type.cast(data.get(ref).getOrDefault(key, initial));
    }

    @Override
    public Transfer.@Nullable Offer offer(MachineRef ref) {
        var value = products.get(ref);
        return online(ref) && !pending(ref) && value != null && value.available() > 0
                ? new Transfer.Offer(ref, revision(ref), value.sample(), value.available()) : null;
    }

    @Override
    public void advance(MachineRef ref) {
        throw new AssertionError("模拟测试的产量由各场景预置，不应额外推进生长。");
    }

    @Override
    public boolean authorized(Player player, MachineRef entry) {
        return permitted && entry.ownerId().equals(player.getUniqueId());
    }

    @Override
    public CompletionStage<Transfer> submit(MachineRef entry, FoliaOnlinePlayerRef actor, UUID opId,
                                             Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        if (!this.actor.equals(actor) || !authorized(player, entry)) {
            return completedFuture(new Transfer(opId, 0, Transfer.Status.REJECTED));
        }
        return submit(entry, opId, work);
    }

    @Override
    public CompletionStage<Transfer> submit(MachineRef entry, UUID opId,
                                             Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        beforeSubmit.run();
        beforeSubmit = () -> {};
        var edit = new Edit(opId, entry.ownerId());
        if (!edit.require(entry, revision(entry), true)) {
            return completedFuture(new Transfer(opId, 0, Transfer.Status.REJECTED));
        }
        return work.apply(edit).thenCompose(amount -> {
            var change = beforeCommit;
            beforeCommit = () -> {};
            change.run();
            if (rejectNext || amount <= 0 || edit.invalid || edit.expired
                    || edit.unloaded != null && (!ready || !edit.unloaded.equals(offline))) {
                rejectNext = false;
                return completedFuture(new Transfer(opId, 0, Transfer.Status.REJECTED));
            }
            return edit.external.get().thenApply(status -> {
                if (status == Transfer.Status.COMMITTED) {
                    edit.changes.forEach(Runnable::run);
                    for (var ref : edit.modified) {
                        revisions.merge(ref, 1L, Long::sum);
                    }
                } else if (status == Transfer.Status.UNCERTAIN) {
                    held.addAll(edit.modified);
                }
                return new Transfer(opId, status == Transfer.Status.COMMITTED ? amount : 0, status);
            });
        });
    }

    /**
     * 隔离尚未提交的改动，以便模拟条件拒绝与不明回执。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    final class Edit implements IWorkshopEdit {
        final UUID id;
        final UUID owner;
        boolean invalid;
        boolean expired;
        @Nullable Set<MachineRef> unloaded;
        final List<Runnable> changes = new ArrayList<>();
        final Set<MachineRef> modified = new HashSet<>();
        Supplier<CompletionStage<Transfer.Status>> external = () -> completedFuture(Transfer.Status.COMMITTED);

        Edit(UUID id, UUID owner) {
            this.id = id;
            this.owner = owner;
        }

        @Override
        public UUID opId() {
            return id;
        }

        @Override
        public boolean requireLoadedSet() {
            unloaded = Set.copyOf(offline);
            invalid |= !ready;
            return !invalid;
        }

        @Override
        public boolean require(MachineRef ref, long version, boolean loaded) {
            invalid |= !ref.ownerId().equals(owner) || !data.containsKey(ref) || revision(ref) != version
                    || loaded && !online(ref) || pending(ref);
            return !invalid;
        }

        @Override
        public <T> T read(MachineRef ref, String key, Class<T> type, T initial) {
            assertTrue(require(ref, revision(ref), false));
            return WorkshopFixture.this.read(ref, key, type, initial);
        }

        @Override
        public void write(MachineRef ref, String key, Object value) {
            assertTrue(require(ref, revision(ref), false));
            modified.add(ref);
            changes.add(() -> data.get(ref).put(key, value));
        }

        @Override
        public Transfer.@Nullable Offer offer(MachineRef ref) {
            expired |= due.contains(ref);
            return WorkshopFixture.this.offer(ref);
        }

        @Override
        public boolean take(Transfer.Offer offer, int amount) {
            var ref = offer.ref();
            assertEquals(offer, offer(ref));
            assertTrue(amount > 0 && amount <= offer.available());
            modified.add(ref);
            changes.add(() -> {
                successes.add(ref);
                products.put(ref, new Transfer.Offer(ref, offer.revision() + 1, offer.sample(),
                        offer.available() - amount));
            });
            return true;
        }

        @Override
        public CompletionStage<Integer> deposit(int slot, StackSample sample, int expectedCount, int max) {
            var actual = inventory.getItem(slot);
            if (actual == null || actual.getAmount() != expectedCount || !sample.similar(StackSample.of(actual))) {
                return completedFuture(0);
            }
            int moved = Math.min(max, carried);
            changes.add(() -> carried -= moved);
            return completedFuture(moved);
        }

        @Override
        public CompletionStage<Integer> withdraw(StackSample sample, int max) {
            int moved = Math.min(max, room);
            changes.add(() -> carried += moved);
            return completedFuture(moved);
        }

        @Override
        public void external(Transfer.Plan plan, Supplier<CompletionStage<Transfer.Status>> execute) {
            external = execute;
        }
    }

    @Override
    public void close() {
        round.close();
        factory.close();
    }
}
