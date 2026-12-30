package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jspecify.annotations.Nullable;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 用内存账本模拟同号重提、端点前后像和排空。物流主流程、匹配、路由、轮转和交付使用生产入口。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class WorkshopFixture implements IWorkshop, AutoCloseable {
    final UUID world = UUID.randomUUID();
    final UUID owner = UUID.randomUUID();
    final FoliaOnlinePlayerRef actor = new FoliaOnlinePlayerRef(owner, "Felix", UUID.randomUUID());
    final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    final FoliaBlockPersistence persistence = new FoliaBlockPersistence(mock(), execution, mock());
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
    final Map<MachineRef, Long> epochs = new HashMap<>();
    final Set<MachineRef> offline = new HashSet<>();
    final Set<MachineRef> held = new HashSet<>();
    final Set<MachineRef> due = new HashSet<>();
    final List<MachineRef> successes = new ArrayList<>();
    final List<DeliveryRound.Line> feedback = new ArrayList<>();
    final LogisticsSettings settings = new LogisticsSettings(this, containers, execution, items);
    final SiloAccess access = new SiloAccess(this, execution);
    final DeliveryRound round = new DeliveryRound(this, execution, containers, items, persistence,
            feedback::add, target -> {}, source -> {});
    final MockedStatic<ItemStack> factory;
    private final UUID archive = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final Map<UUID, Edit> attempts = new HashMap<>();
    private final Map<String, Long> sequences = new HashMap<>();
    private final Map<String, Long> committed = new HashMap<>();
    private volatile @Nullable CompletionStage<Void> draining;
    private String playerReceipt = "";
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
        factory.when(() -> ItemStack.of(Material.GRAVEL)).thenAnswer(call -> stack(11, 1));
        factory.when(() -> ItemStack.of(Material.SUGAR)).thenAnswer(call -> stack(12, 1));
        factory.when(() -> ItemStack.of(Material.SAND)).thenAnswer(call -> stack(13, 1));
        factory.when(() -> ItemStack.of(Material.COBBLESTONE)).thenAnswer(call -> stack(14, 1));
        var key = new NamespacedKey("teaneko", "cat_tail_ear");
        when(items.create(key, 1)).thenAnswer(call -> stack(1, 1));
        when(items.keyOf(any())).thenAnswer(call ->
                call.<ItemStack>getArgument(0).getType() == Material.PAPER ? Optional.of(key) : Optional.empty());
    }

    ItemStack stack(int id, int count) {
        var item = mock(ItemStack.class);
        when(item.getAmount()).thenReturn(count);
        when(item.getPersistentDataContainer()).thenReturn(mock());
        when(item.getMaxStackSize()).thenReturn(id == 4 ? 16 : 64);
        when(item.getType()).thenReturn(switch (id) {
            case 2 -> Material.WHEAT;
            case 11 -> Material.GRAVEL;
            case 12 -> Material.SUGAR;
            case 13 -> Material.SAND;
            case 14 -> Material.COBBLESTONE;
            default -> Material.PAPER;
        });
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

    /** 模拟同一实物重新加载，库存和入网票均不变。 */
    @Override
    public long loadEpoch(MachineRef ref) {
        return online(ref) ? epochs.getOrDefault(ref, 0L) : -1;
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
    public CompletionStage<Optional<Transfer>> receipt(UUID owner, UUID machineId, WorkshopRequest request) {
        throw new AssertionError("普通物流不应核销工业开批待办。");
    }

    @Override
    public CompletionStage<Transfer> submit(MachineRef entry, FoliaOnlinePlayerRef actor, WorkshopRequest request,
                                             Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        if (!this.actor.equals(actor) || !authorized(player, entry)) {
            return completedFuture(new Transfer(request.opId(), 0, Transfer.Status.REJECTED));
        }
        return submitOnce(entry, actor.uuid(), request, work);
    }

    @Override
    public CompletionStage<Transfer> submit(MachineRef entry, WorkshopRequest request,
                                             Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        return submitOnce(entry, null, request, work);
    }

    /** 对同一原始请求只执行一次工作，重提不消费后续场景的拦截器。 */
    private CompletionStage<Transfer> submitOnce(MachineRef entry, @Nullable UUID actorId, WorkshopRequest request,
                                                  Function<IWorkshopEdit, CompletionStage<Integer>> work) {
        Edit edit;
        synchronized (this) {
            if (draining != null) {
                return completedFuture(new Transfer(request.opId(), 0, Transfer.Status.REJECTED));
            }
            var previous = attempts.get(request.opId());
            if (previous != null) {
                if (!entry.equals(previous.entry) || !Objects.equals(actorId, previous.actorId)
                        || !request.equals(previous.request)) {
                    return CompletableFuture.failedStage(new IllegalStateException("同号工坊请求身份发生变化。"));
                }
                return previous.result.minimalCompletionStage();
            }
            edit = new Edit(entry, actorId, request);
            attempts.put(request.opId(), edit);
        }
        completedFuture(edit).thenCompose(current -> {
            var change = beforeSubmit;
            beforeSubmit = () -> {};
            change.run();
            if (!current.require(entry, revision(entry), true)) {
                return completedFuture(new Transfer(request.opId(), 0, Transfer.Status.REJECTED));
            }
            return work.apply(current).thenCompose(current::commit);
        }).whenComplete((receipt, failure) -> {
            if (failure == null) {
                edit.result.complete(receipt);
            } else {
                edit.result.completeExceptionally(failure);
            }
        });
        return edit.result.minimalCompletionStage();
    }

    /** 停止准入后等待实际结案和端点释放，未核清的交付不能作为正常排空。 */
    @Override
    public synchronized CompletionStage<Void> drain() {
        if (draining == null) {
            var pending = attempts.values().stream().map(edit -> edit.result.thenAccept(receipt -> {
                if (receipt.status() == Transfer.Status.UNCERTAIN) {
                    throw new IllegalStateException("模拟交付仍待核实：" + receipt.opId());
                }
            })).toArray(CompletableFuture<?>[]::new);
            draining = CompletableFuture.allOf(pending).minimalCompletionStage();
        }
        return draining;
    }

    /**
     * 隔离尚未提交的改动，以便模拟条件拒绝与不明回执。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.14.0
     */
    private final class Edit implements IWorkshopEdit {
        final MachineRef entry;
        final @Nullable UUID actorId;
        final WorkshopRequest request;
        final CompletableFuture<Transfer> result = new CompletableFuture<>();
        boolean invalid;
        boolean expired;
        @Nullable Set<MachineRef> unloaded;
        final List<Runnable> changes = new ArrayList<>();
        final Set<MachineRef> modified = new HashSet<>();
        final Map<MachineRef, Long> bound = new HashMap<>();
        final Set<String> permissions = new HashSet<>();
        Transfer.@Nullable Plan plan;
        @Nullable IWorkshopEndpoint endpoint;

        Edit(MachineRef entry, @Nullable UUID actorId, WorkshopRequest request) {
            this.entry = entry;
            this.actorId = actorId;
            this.request = request;
        }

        @Override
        public UUID opId() {
            return request.opId();
        }

        @Override
        public boolean requireLoadedSet() {
            unloaded = Set.copyOf(offline);
            invalid |= !ready;
            return !invalid;
        }

        @Override
        public boolean require(MachineRef ref, long version, boolean loaded) {
            invalid |= !ref.ownerId().equals(entry.ownerId()) || !data.containsKey(ref) || revision(ref) != version
                    || loaded && !online(ref) || pending(ref);
            if (loaded) {
                long epoch = loadEpoch(ref);
                var previous = bound.putIfAbsent(ref, epoch);
                invalid |= previous != null && previous != epoch;
            }
            return !invalid;
        }

        @Override
        public void requireSite(Predicate<Block> check) {
            throw new AssertionError("普通物流夹具未提供机身现场。");
        }

        @Override
        public void requirePermission(String node) {
            permissions.add(node);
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

        /** 与正式扣取一致，报价后任一已绑定来源到期都会让整笔操作失效。 */
        @Override
        public boolean take(Transfer.Offer offer, int amount) {
            var ref = offer.ref();
            assertEquals(offer, offer(ref));
            if (expired) {
                invalid = true;
                return false;
            }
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
            if (moved > 0) {
                int rest = expectedCount - moved;
                backpack(new Transfer.Slot(slot, sample, expectedCount, rest == 0 ? null : sample, rest));
            }
            return completedFuture(moved);
        }

        @Override
        public CompletionStage<Integer> withdraw(StackSample sample, int max) {
            int moved = Math.min(max, room);
            if (moved > 0) {
                backpack(new Transfer.Slot(0, null, 0, sample, moved));
            }
            return completedFuture(moved);
        }

        /** 测试背包以总数模拟实物，只有取得前像并认领成功才能改变总数。 */
        private void backpack(Transfer.Slot slot) {
            int delta = slot.afterCount() - slot.beforeCount();
            int original = carried;
            String playerId = "player:" + owner;
            var target = new Delivery.Target(playerId, playerId, playerId, playerReceipt, opId().toString());
            external(new Transfer.Plan(playerId, List.of(slot), Math.abs(delta)), new IWorkshopEndpoint() {
                @Override
                public Delivery.Target target() {
                    return target;
                }

                @Override
                public CompletionStage<Optional<Delivery.Proof>> capture(Delivery.Ticket ticket, BooleanSupplier valid) {
                    if (!valid.getAsBoolean() || carried != original || !target.beforeReceipt().equals(playerReceipt)) {
                        return completedFuture(Optional.empty());
                    }
                    return completedFuture(Optional.of(new Delivery.Proof(ticket, Delivery.Phase.BEFORE,
                            ticket.sequence() * 2 - 1, Integer.toString(original), Integer.toString(original + delta))));
                }

                @Override
                public CompletionStage<Optional<Delivery.Proof>> apply(Delivery.Permit permit) {
                    if (carried != original || !target.beforeReceipt().equals(playerReceipt) || !permit.claim()) {
                        return completedFuture(Optional.empty());
                    }
                    carried += delta;
                    playerReceipt = target.afterReceipt();
                    var before = permit.before();
                    return completedFuture(Optional.of(new Delivery.Proof(permit.ticket(), Delivery.Phase.AFTER,
                            before.generation() + 1, before.before(), Integer.toString(carried))));
                }

                @Override
                public CompletionStage<Void> release(Delivery.Ticket ticket, Transfer.Status status) {
                    assertEquals(target, ticket.target());
                    assertNotEquals(Transfer.Status.UNCERTAIN, status);
                    return completedFuture(null);
                }
            });
        }

        @Override
        public void external(Transfer.Plan plan, IWorkshopEndpoint endpoint) {
            assertNull(this.plan, "一笔操作只能登记一次外部交付。");
            this.plan = plan;
            this.endpoint = endpoint;
        }

        /** 认领前仍须复核当前操作。已认领后不因停服取消实存变动。 */
        private boolean current() {
            return draining == null && !invalid && !expired && online(entry) && !pending(entry)
                    && (actorId == null || authorized(player, entry))
                    && (permissions.isEmpty() || actorId != null && permissions.stream().allMatch(player::hasPermission))
                    && bound.entrySet().stream().allMatch(pair -> loadEpoch(pair.getKey()) == pair.getValue())
                    && (unloaded == null || ready && unloaded.equals(offline));
        }

        /** 先取得前像，再交由端点认领一次。端点结果不明时保留占用，明确终态才释放。 */
        private CompletionStage<Transfer> commit(int amount) {
            var change = beforeCommit;
            beforeCommit = () -> {};
            change.run();
            if (rejectNext || amount <= 0 || !current()) {
                rejectNext = false;
                return completedFuture(new Transfer(opId(), 0, Transfer.Status.REJECTED));
            }
            var adapter = endpoint;
            if (adapter == null) {
                return completedFuture(publish(Transfer.Status.COMMITTED, amount));
            }
            var transfer = Objects.requireNonNull(plan, "端点缺少对应的试装计划。");
            assertEquals(amount, transfer.amount());
            assertFalse(modified.isEmpty(), "外部交付必须包含机器库存变化。");
            var target = adapter.target();
            var unit = target.unit();
            var ticket = new Delivery.Ticket(archive, run, opId(), UUID.randomUUID(),
                    sequences.merge(unit, 1L, Long::sum), committed.getOrDefault(unit, 0L), target, transfer);
            return completedFuture(ticket).thenCompose(value -> adapter.capture(value, this::current))
                    .thenCompose(before -> {
                        if (before.isEmpty() || !current()) {
                            return completedFuture(Transfer.Status.REJECTED);
                        }
                        var proof = before.orElseThrow();
                        assertEquals(ticket, proof.ticket());
                        assertEquals(Delivery.Phase.BEFORE, proof.phase());
                        var permit = new Delivery.Permit(proof, this::current);
                        return completedFuture(permit).thenCompose(adapter::apply)
                                .whenComplete((ignored, failure) -> permit.revoke())
                                .thenApply(after -> {
                                    if (after.isEmpty()) {
                                        return Transfer.Status.REJECTED;
                                    }
                                    var written = after.orElseThrow();
                                    assertTrue(permit.claimed(), "端点未认领却返回了持久后像。");
                                    assertEquals(ticket, written.ticket());
                                    assertEquals(Delivery.Phase.AFTER, written.phase());
                                    assertTrue(written.generation() > proof.generation());
                                    assertEquals(proof.before(), written.before());
                                    assertEquals(proof.after(), written.after());
                                    committed.put(unit, ticket.sequence());
                                    return Transfer.Status.COMMITTED;
                                });
                    }).thenCompose(status -> {
                        var receipt = publish(status, amount);
                        return adapter.release(ticket, status).thenApply(ignored -> receipt);
                    }).exceptionally(failure -> {
                        if (TaskFuture.unwrapException(failure) instanceof Error error) {
                            throw error;
                        }
                        held.addAll(modified);
                        return new Transfer(opId(), 0, Transfer.Status.UNCERTAIN);
                    });
        }

        /** 内部成交或外部后像确认后一次发布全部机器变更。 */
        private Transfer publish(Transfer.Status status, int amount) {
            if (status == Transfer.Status.COMMITTED) {
                changes.forEach(Runnable::run);
                for (var ref : modified) {
                    revisions.merge(ref, 1L, Long::sum);
                }
            }
            return new Transfer(opId(), status == Transfer.Status.COMMITTED ? amount : 0, status);
        }
    }

    @Override
    public void close() {
        round.close();
        persistence.close();
        factory.close();
    }
}
