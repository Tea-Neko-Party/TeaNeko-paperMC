package org.zexnocs.teaneko.mc.feature.workshop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.WorkshopProductionTest.Batch;
import org.zexnocs.teaneko.mc.feature.workshop.WorkshopProductionTest.Rule;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction.InvalidStateException;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 把同一方块事件的准入、平台终态、数据库回执和 Region 回调分别推进，验证排空等待真实写者。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class WorkshopSitesTest {
    private final WorkshopWriters writers = new WorkshopWriters();
    private final WorkshopStore store = mock();
    private final WorkshopEvents events = mock();
    private final WorkshopTransactions transactions = mock();
    private final FoliaBlockPersistence persistence = mock();
    private final FoliaBlockService blocks = mock();
    private final FoliaExecutionService execution = mock();
    private final WorkshopPresence presence = new WorkshopPresence(execution, blocks, store);
    private final Player actor = mock();
    private final WorkshopClaims claims = mock();
    private final UUID connection = UUID.randomUUID();
    private final UUID ticket = UUID.randomUUID();
    private final FoliaBlockInstance instance = new FoliaBlockInstance(
            new NamespacedKey("teaneko", "test_machine"), UUID.randomUUID(), Material.GLASS);
    private final FoliaBlockField<String> anchors = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
    private final CompletableFuture<Transfer> receipt = new CompletableFuture<>();
    private final CompletableFuture<Void> scheduled = new CompletableFuture<>();
    private final FoliaChunkDataFixture fixture = new FoliaChunkDataFixture(0, 0);
    private final Block block = fixture.block(3, 64, 7, Material.GLASS);
    private final MachineRef ref = new MachineRef(FoliaBlockPosition.capture(block), instance.type(),
            instance.instanceId(), UUID.randomUUID());
    private final MachineRecord row = new MachineRecord(ref, 1, Map.of(), "空机");
    private final Rule rule = spy(new Rule(instance.type(), "batch"));
    private final Batch stock = new Batch(Long.MAX_VALUE, new StackSample(1, "AQ==", 64), 4);
    private WorkshopProduction production;
    private WorkshopSites sites;
    private Consumer<Block> visit;

    @BeforeEach
    void start(@TempDir Path directory) {
        when(actor.isOnline()).thenReturn(true);
        when(actor.getName()).thenReturn("拆机者");
        when(store.archive()).thenReturn(UUID.randomUUID());
        when(claims.wrench(actor)).thenReturn(true);
        when(claims.sample(instance.type())).thenReturn(new StackSample(1, "AQ==", 64));
        when(claims.fits(eq(actor), any())).thenReturn(true);
        when(execution.visitOwnedPlayer(any(), any())).thenAnswer(call -> {
            BiConsumer<FoliaOnlinePlayerRef, Player> action = call.getArgument(1);
            action.accept(new FoliaOnlinePlayerRef(actor.getUniqueId(), actor.getName(), connection), actor);
            return true;
        });
        when(actor.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(actor.getUniqueId()).thenReturn(ref.ownerId());
        var eye = new Location(block.getWorld(), 3.5, 65, 7.5);
        when(actor.getEyeLocation()).thenReturn(eye);
        when(store.writers()).thenReturn(writers);
        when(store.<Transfer>serial(eq(ref.ownerId()), any())).thenAnswer(call -> {
            Supplier<CompletionStage<Transfer>> work = call.getArgument(1);
            return work.get();
        });
        var format = new IWorkshopRecords() {
            @Override
            public Set<NamespacedKey> machines() {
                return Set.of(instance.type());
            }

            @Override
            public Map<String, Field<?>> fields(NamespacedKey type) {
                return Map.of("batch", Field.inventory(Batch.class, null, batch -> batch.productCount() == 0));
            }
        };
        when(store.codec()).thenReturn(new WorkshopCodec(List.of(format)));
        production = new WorkshopProduction(store, List.of(rule));
        when(store.finish(any(), any())).thenReturn(receipt);
        when(execution.runAtBlock(eq(ref.position()), any())).thenAnswer(call -> {
            visit = call.getArgument(1);
            return scheduled;
        });
        when(persistence.checkpoint(any(), any(), any(), anyString(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(true));
        sites = new WorkshopSites(store, events, transactions, production, presence, blocks, persistence,
                execution, mock(), claims, directory.toString());
        // 冷启动守卫已经装配，接下来的断言只观察本例动作引发的区块写入。
        clearInvocations(persistence);
    }

    @AfterEach
    void stop() {
        try {
            sites.close();
            presence.close();
            writers.close();
        } finally {
            fixture.close();
        }
    }

    /** 把已有机器恢复到离线目录。模拟断电后还没完成拆除时，区块里只剩拆除标记。 */
    private void restore(boolean registered) {
        if (registered) {
            when(store.current(ref)).thenReturn(row);
        }
        sites.restore(new WorkshopStore.Recovery(registered ? List.of(ref) : List.of(), Map.of()));
        assertTrue(presence.scanned());
        presence.activate();
    }

    /** 即使没有上一轮许可，孤立实物也要持续挡住新放置，直到现场修复后重新核清。 */
    @ParameterizedTest
    @ValueSource(strings = {"缺锚", "坏锚", "坏身份"})
    void uncountedShellWithoutPermitHoldsPlacementUntilRescan(String scenario) throws Exception {
        restore(false);
        var area = WorkshopArea.at(ref.position());
        var type = PlanterTier.POWERED.key();
        var shell = new MachineRef(ref.position(), type, ref.instanceId(), ref.ownerId());
        var body = new FoliaBlockInstance(type, shell.instanceId(), Material.GLASS);
        if (scenario.equals("坏身份")) {
            anchors.write(fixture.chunk, shell.position(), new WorkshopAnchor(shell, ticket, 0).encode());
            var invalid = new IllegalStateException("无法辨认平台身份");
            when(blocks.find(block)).thenThrow(invalid);
            when(blocks.findAll(fixture.chunk, type)).thenThrow(invalid);
        } else {
            if (scenario.equals("坏锚")) {
                anchors.write(fixture.chunk, shell.position(), "1|缺少放置者");
            }
            when(blocks.findAll(fixture.chunk, type)).thenReturn(Map.of(shell.position(), body));
        }
        sites.scan(fixture.chunk);
        assertNull(presence.at(shell.position()));
        verifyNoInteractions(persistence);
        var target = fixture.block(4, 65, 7, Material.GLASS);
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        sites.warm(area);
        var operation = UUID.randomUUID();
        assertFalse(sites.reserve(target, actor, PlanterTier.AUTO.key(), operation));

        anchors.remove(fixture.chunk, shell.position());
        doReturn(Map.of()).when(blocks).findAll(fixture.chunk, type);
        sites.scan(fixture.chunk);
        assertTrue(sites.reserve(target, actor, PlanterTier.AUTO.key(), operation));
        sites.abort(FoliaBlockPosition.capture(target), operation, false);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    /** 现场和平台字段即使互相吻合，也不能把非玻璃方块当成可启用或可返还的盆。 */
    @ParameterizedTest
    @EnumSource(PlanterTier.class)
    void planterRejectsMatchingButUndeclaredCarrier(PlanterTier tier) {
        var machine = new MachineRef(ref.position(), tier.key(), ref.instanceId(), ref.ownerId());
        var body = new FoliaBlockInstance(tier.key(), machine.instanceId(), Material.STONE);
        when(block.getType()).thenReturn(Material.STONE);
        when(blocks.find(block)).thenReturn(Optional.of(body));
        when(blocks.findAll(fixture.chunk, tier.key())).thenReturn(Map.of(machine.position(), body));
        anchors.write(fixture.chunk, machine.position(), new WorkshopAnchor(machine, ticket, 0).encode());
        sites.restore(new WorkshopStore.Recovery(List.of(machine), Map.of()));
        sites.scan(fixture.chunk);
        verify(store).isolate(List.of(machine));
        verifyNoInteractions(persistence);
    }

    /** 旧壳与仅留放置锚的原号都要先保留可拆资格，核清周边后同一原文只能启用一次。 */
    @ParameterizedTest
    @ValueSource(strings = {"已登记", "仅有旧锚", "仅有新锚", "离线超额", "邻区未载", "核验中卸载", "核验中邻区复载"})
    void upgradedShellNeedsACompleteNeighborhoodBeforeProduction(String scenario) throws Exception {
        boolean missing = scenario.startsWith("仅有");
        boolean modern = scenario.equals("仅有新锚");
        var tier = missing ? PlanterTier.POWERED : PlanterTier.AUTO;
        var shell = new MachineRef(ref.position(), tier.key(), ref.instanceId(), ref.ownerId());
        var body = new FoliaBlockInstance(tier.key(), shell.instanceId(), Material.GLASS);
        WorkshopCodec codec;
        try (var context = new GenericApplicationContext()) {
            var scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AssignableTypeFilter(IWorkshopRecords.class));
            scanner.scan(WorkshopCodec.class.getPackageName() + ".planter");
            context.refresh();
            codec = new WorkshopCodec(List.of(context.getBean(IWorkshopRecords.class)));
        }
        var original = codec.recoverShell(shell);
        var current = new AtomicReference<>(missing ? null : original);
        when(store.codec()).thenReturn(codec);
        when(store.current(shell)).thenAnswer(call -> current.get());
        when(store.snapshot(shell.ownerId())).thenAnswer(call -> Map.of(shell.instanceId(), current.get()));
        when(store.workers()).thenReturn(Runnable::run);
        when(store.finish(any(), any())).thenAnswer(call -> {
            WorkshopStore.Batch batch = call.getArgument(0);
            var after = batch.after().get(shell.instanceId());
            if (batch.before().isEmpty()) {
                assertEquals(ticket, batch.operation());
                assertEquals(!modern, codec.legacyShell(after));
            } else {
                assertEquals(Map.of(shell.instanceId(), original), batch.before());
                assertFalse(codec.legacyShell(after));
            }
            current.set(codec.decode(shell.instanceId().toString(), after.raw()));
            return CompletableFuture.completedFuture(call.getArgument(1, Transfer.class));
        });
        when(claims.sample(tier.key())).thenReturn(stock.product());
        when(blocks.find(block)).thenReturn(Optional.of(body));
        when(blocks.findAll(fixture.chunk, tier.key())).thenReturn(Map.of(shell.position(), body));
        var encoded = new WorkshopAnchor(shell, ticket, 0).encode();
        assertTrue(encoded.startsWith("2|"));
        var anchor = modern ? encoded : "1" + encoded.substring(1);
        anchors.write(fixture.chunk, shell.position(), anchor);
        var neighbor = mock(Block.class);
        var neighborChunk = mock(Chunk.class);
        when(neighbor.getChunk()).thenReturn(neighborChunk);
        var unloaded = new AtomicBoolean(scenario.equals("邻区未载"));
        boolean reloading = scenario.equals("核验中邻区复载");
        var missed = new FoliaBlockPosition(fixture.worldId, -16, shell.position().y(), 0);
        var pause = new CompletableFuture<Void>();
        doAnswer(call -> {
            FoliaBlockPosition at = call.getArgument(0);
            Consumer<Block> action = call.getArgument(1);
            if (at.equals(shell.position())) {
                action.accept(block);
            } else if (unloaded.get() || reloading && at.equals(missed) && !pause.isDone()) {
                return CompletableFuture.failedFuture(new CancellationException());
            } else {
                action.accept(neighbor);
                if (scenario.equals("核验中卸载") || reloading) {
                    return pause;
                }
            }
            return CompletableFuture.completedFuture(null);
        }).when(execution).runAtBlock(any(), any());
        var access = new WorkshopAccess(presence, store, transactions, production, sites, execution, mock());
        var positions = new ArrayList<MachineRef>();
        if (!missing) {
            positions.add(shell);
        }
        if (scenario.equals("离线超额")) {
            positions.add(new MachineRef(new FoliaBlockPosition(fixture.worldId, 16, 20, 7),
                    PlanterTier.BASIC.key(), UUID.randomUUID(), UUID.randomUUID()));
            positions.add(new MachineRef(new FoliaBlockPosition(fixture.worldId, 17, 100, 7),
                    PlanterTier.POWERED.key(), UUID.randomUUID(), UUID.randomUUID()));
        }
        sites.restore(new WorkshopStore.Recovery(positions, Map.of()));
        sites.scan(fixture.chunk);
        sites.initialRegistrations().toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(presence.scanned());
        presence.activate();
        if (!modern) {
            assertTrue(access.machines(shell.ownerId()).isEmpty());
            assertTrue(access.pending(shell));
            assertFalse(access.authorized(actor, shell));
            assertThrows(ExecutionException.class, () -> access.submit(shell,
                    WorkshopRequest.of(UUID.randomUUID(), "logistics.first_load"),
                    edit -> fail("待核旧壳不能接入物流。")).toCompletableFuture().get(1, TimeUnit.SECONDS));
        }
        sites.activateShells(null);
        if (reloading) {
            // 一个邻区先取消，其余回调尚未交齐。期间同一邻区的多次通知只需补做一轮。
            sites.activateShells(WorkshopArea.at(missed));
            sites.activateShells(WorkshopArea.at(missed));
            assertEquals(original, current.get());
            pause.complete(null);
            verify(execution, times(2)).runAtBlock(eq(missed), any());
        }
        if (scenario.equals("核验中卸载")) {
            sites.unloaded(shell.position(), body);
            pause.complete(null);
            assertEquals(original, current.get());
            sites.loaded(block, body);
        }
        if (scenario.equals("离线超额") || unloaded.get()) {
            assertEquals(original, current.get());
            assertTrue(access.pending(shell));
            var owner = new FoliaOnlinePlayerRef(shell.ownerId(), actor.getName(), connection);
            assertNull(sites.actor(shell, owner));
            when(actor.getUniqueId()).thenReturn(UUID.randomUUID());
            assertFalse(sites.beginBreak(block, body, actor, ignored -> true));
            when(actor.getUniqueId()).thenReturn(shell.ownerId());
            assertTrue(sites.beginBreak(block, body, actor, ignored -> true));
            assertTrue(sites.verifyBreak(block, body, actor));
            sites.abortBreak(body);
            if (!unloaded.getAndSet(false)) {
                verify(store, never()).finish(any(), any());
                return;
            }
            sites.activateShells(WorkshopArea.at(shell.position()));
        }
        var activated = current.get();
        assertEquals(shell, activated.ref());
        assertEquals(modern ? 1 : 2, activated.revision());
        assertTrue(activated.fields().containsKey("growth"));
        assertTrue(codec.removable(activated));
        assertTrue(access.authorized(actor, shell));
        assertEquals(List.of(shell), access.machines(shell.ownerId()));
        sites.unloaded(shell.position(), body);
        sites.loaded(block, body);
        assertEquals(activated, current.get());
        verify(store, times(missing && !modern ? 2 : 1)).finish(any(), any());
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    /** 恢复已有成品的生产机，停在正式区块回读完成、首次 Region 复访尚未执行的时刻。 */
    private MachineRecord restoreProduction() {
        restore(true);
        var batch = store.codec().encode(ref, 3, Map.of("batch", stock));
        when(store.current(ref)).thenReturn(batch);
        var isolated = new AtomicBoolean();
        doAnswer(call -> {
            isolated.set(true);
            return null;
        }).when(store).isolate(List.of(ref));
        when(store.uncertain(ref)).thenAnswer(call -> isolated.get());
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, 0).encode());
        sites.scan(fixture.chunk);
        assertNotNull(visit);
        verify(rule, never()).validateLoad(any());
        return batch;
    }

    @ParameterizedTest
    @ValueSource(strings = {"首次复访", "补扫抢先", "卸载重载"})
    void invalidStockNeverOpensAndDoesNotStopAnotherMachine(String path) throws Exception {
        var original = restoreProduction();
        if ("卸载重载".equals(path)) {
            visit.accept(block);
            assertTrue(presence.authorized(actor, ref));
            sites.unloaded(ref.position(), instance);
            clearInvocations(rule, events);
        }
        doThrow(new InvalidStateException("样品与登记的产物不符。")).when(rule).validateLoad(stock);
        if (!"首次复访".equals(path)) {
            sites.loaded(block, instance);
        }
        if (!"卸载重载".equals(path)) {
            visit.accept(block);
        }
        sites.initialRegistrations().toCompletableFuture().get(1, TimeUnit.SECONDS);
        sites.scan(fixture.chunk);
        sites.loaded(block, instance);
        verify(rule).validateLoad(stock);
        verify(store).isolate(List.of(ref));
        verify(events, never()).changed(ref, Change.LOADED);
        verify(persistence).checkpoint(eq(ref.position()), eq(instance), any(), anyString(), isNull(), isNull());
        assertEquals(new WorkshopAnchor(ref, ticket, 0).encode(),
                anchors.read(fixture.chunk, ref.position()).orElseThrow());
        assertEquals(ref, presence.at(ref.position()));
        assertSame(original, store.current(ref));
        var access = new WorkshopAccess(presence, store, transactions, production, sites, execution, mock());
        assertTrue(access.pending(ref));
        assertFalse(access.online(ref));
        assertFalse(access.authorized(actor, ref));
        assertNull(access.offer(ref));
        access.advance(ref);
        verify(transactions, never()).advance(any(), anyLong());
        var identity = new WorkshopJournal.Identity(ref.ownerId(), null, ref.instanceId(), false,
                WorkshopRequest.of(UUID.randomUUID(), "test"));
        var edit = new WorkshopEdit(identity, original, null, presence, store, execution, mock(), production);
        assertFalse(edit.take(new Transfer.Offer(ref, original.revision(), stock.product(), stock.productCount()), 1));
        verify(rule, never()).takeProduct(any(), anyInt(), anyLong());
        verify(store, never()).finish(any(), any());

        // 同主新机器仍能取得放置许可、写入空机并发布在线代次。
        var other = fixture.block(4, 64, 7, Material.GLASS);
        var next = new FoliaBlockInstance(instance.type(), UUID.randomUUID(), Material.GLASS);
        var member = new MachineRef(FoliaBlockPosition.capture(other), next.type(), next.instanceId(), ref.ownerId());
        var operation = UUID.randomUUID();
        when(blocks.find(other)).thenReturn(Optional.of(next));
        when(execution.runAtBlock(eq(member.position()), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            action.accept(other);
            return CompletableFuture.completedFuture(null);
        });
        assertTrue(sites.reserve(other, actor, next.type(), operation));
        sites.placed(other, next);
        var committed = new Transfer(operation, 1, Transfer.Status.COMMITTED);
        verify(store).finish(any(), eq(committed));
        var empty = store.codec().initial(member);
        when(store.current(member)).thenReturn(empty);
        receipt.complete(committed);
        assertTrue(access.online(member));
        verify(events).changed(member, Change.LOADED);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void replacementDuringValidationDiscardsBothSuccessfulAndFailedOldResults(boolean oldInvalid) throws Exception {
        var current = new AtomicReference<>(restoreProduction());
        var updated = new Batch(Long.MAX_VALUE, stock.product(), 3);
        var replacement = store.codec().encode(ref, 4, Map.of("batch", updated));
        when(store.current(ref)).thenAnswer(call -> current.get());
        doAnswer(call -> {
            assertFalse(Thread.holdsLock(presence));
            assertFalse(Thread.holdsLock(store));
            assertEquals(-1, presence.epoch(ref));
            current.set(replacement);
            if (oldInvalid) {
                throw new InvalidStateException("旧修订样品失效。");
            }
            return null;
        }).when(rule).validateLoad(stock);
        if (!oldInvalid) {
            doThrow(new InvalidStateException("新修订样品失效。")).when(rule).validateLoad(updated);
        }
        sites.loaded(block, instance);
        visit.accept(block);
        sites.scan(fixture.chunk);
        sites.initialRegistrations().toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(rule).validateLoad(stock);
        verify(rule).validateLoad(updated);
        assertSame(replacement, store.current(ref));
        assertEquals(oldInvalid, presence.authorized(actor, ref));
        assertEquals(!oldInvalid, store.uncertain(ref));
        verify(events, times(oldInvalid ? 1 : 0)).changed(ref, Change.LOADED);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unknownValidationFailureAndUncertainWritesStillFailRegistration(boolean infrastructure) {
        restoreProduction();
        if (infrastructure) {
            doThrow(new IllegalStateException("物品还原服务不可用。")).when(rule).validateLoad(stock);
        } else {
            when(store.uncertain(ref)).thenReturn(true);
        }
        visit.accept(block);
        assertThrows(ExecutionException.class,
                () -> sites.initialRegistrations().toCompletableFuture().get(1, TimeUnit.SECONDS));
        assertThrows(ExecutionException.class, () -> writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS));
        verify(events, never()).changed(ref, Change.LOADED);
    }

    @Test
    void sealUpdateIsCountedUntilTheRegionCallbackActuallyReturns() throws Exception {
        assertFalse(sites.editSeal(ref.position(), () -> fail("尚未恢复不能改签。")));
        restore(false);
        assertTrue(sites.editSeal(ref.position(), () -> {
            assertFalse(writers.drain().toCompletableFuture().isDone());
            assertFalse(sites.editSeal(ref.position(), () -> fail("排空后不能再改签。")));
        }));
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(sites.editSeal(ref.position(), () -> fail("迟到的写入不能越过停服。")));
    }

    @Test
    void sealWriteErrorCannotProduceAHealthyDrain() {
        restore(false);
        assertThrows(IllegalStateException.class, () -> sites.editSeal(ref.position(), () -> {
            throw new IllegalStateException("模拟封签更新失败。");
        }));
        assertThrows(ExecutionException.class, () -> writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS));
    }

    /** 未注册过的新机型无需声明保存逻辑，重复加载不能抢在正式文件之前登记或开放库存。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publishedIdentityPrecedesBusinessStateAndIsReusedAcrossChunkReloads(boolean historical) throws Exception {
        restore(historical);
        var confirmed = new CompletableFuture<Boolean>();
        var anchor = new WorkshopAnchor(ref, ticket, 0);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        when(persistence.checkpoint(eq(ref.position()), eq(instance), any(), eq(anchor.encode()), isNull(), isNull()))
                .thenReturn(confirmed);
        if (historical) {
            anchors.write(fixture.chunk, ref.position(), anchor.encode());
        } else {
            assertTrue(sites.reserve(block, actor, instance.type(), ticket));
            sites.placed(block, instance);
        }
        sites.scan(fixture.chunk);
        sites.loaded(block, instance);
        assertTrue(presence.pending(ref));
        assertFalse(presence.authorized(actor, ref));
        assertEquals(-1, presence.epoch(ref));
        verify(store, never()).serial(any(), any());
        verify(events, never()).changed(ref, Change.LOADED);
        confirmed.complete(true);
        if (historical) {
            verify(store, never()).serial(any(), any());
        } else {
            verify(store).finish(any(), eq(new Transfer(ticket, 1, Transfer.Status.COMMITTED)));
            when(store.current(ref)).thenReturn(row);
            receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        }
        visit.accept(block);
        assertTrue(presence.authorized(actor, ref));
        sites.unloaded(ref.position(), instance);
        assertFalse(presence.authorized(actor, ref));
        sites.loaded(block, instance);
        assertTrue(presence.authorized(actor, ref));
        verify(persistence).checkpoint(eq(ref.position()), eq(instance), any(), eq(anchor.encode()), isNull(), isNull());
        verify(events, times(2)).changed(ref, Change.LOADED);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @Test
    void failedCheckpointBlocksTheDatabaseAndCannotProduceAHealthyStop() {
        restore(false);
        var pending = new CompletableFuture<Boolean>();
        when(persistence.checkpoint(any(), any(), any(), anyString(), isNull(), isNull())).thenReturn(pending);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        sites.placed(block, instance);
        var drain = writers.drain().toCompletableFuture();
        assertFalse(drain.isDone());
        pending.completeExceptionally(new IllegalStateException("模拟区块回读失败。"));
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
        verify(store, never()).serial(any(), any());
        verify(store).isolate(List.of(ref));
        assertEquals(-1, presence.epoch(ref));
        assertEquals(new WorkshopAnchor(ref, ticket, 0).encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
    }

    @Test
    void unloadBeforeCaptureResumesTheOriginalSiteAndOperation() throws Exception {
        restore(false);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        when(persistence.checkpoint(any(), any(), any(), anyString(), isNull(), isNull()))
                .thenReturn(CompletableFuture.completedFuture(false))
                .thenReturn(CompletableFuture.completedFuture(true));
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        sites.placed(block, instance);
        verify(store, never()).serial(any(), any());
        assertEquals(-1, presence.epoch(ref));
        sites.loaded(block, instance);
        var result = new Transfer(ticket, 1, Transfer.Status.COMMITTED);
        verify(store).finish(any(), eq(result));
        when(store.current(ref)).thenReturn(row);
        receipt.complete(result);
        visit.accept(block);
        assertTrue(presence.authorized(actor, ref));
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    /** 从真实玩家拆机入口取得本次写下的原号。区块回读和同主回执由各例独立推进。 */
    private WorkshopAnchor removeOnline() {
        restore(true);
        var edit = mock(WorkshopEdit.class);
        when(transactions.edit(any(), eq(row), isNull())).thenReturn(edit);
        when(transactions.settle(any(), any())).thenReturn(receipt);
        anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, 0).encode());
        assertTrue(presence.load(ref));
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        assertTrue(sites.verifyBreak(block, instance, actor));
        when(blocks.find(block)).thenReturn(Optional.empty());
        when(block.getType()).thenReturn(Material.AIR);
        sites.removed(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
        return WorkshopAnchor.decode(ref.position(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
    }

    /** 拒绝和取消不消费原资格。原生事件链中的容量、手持或模式变化都必须在真正移块前挡住。 */
    @Test
    void removalChecksTheSamePlayerAndCapacityAgainBeforeMovingTheBlock() throws Exception {
        restore(true);
        var original = new WorkshopAnchor(ref, ticket, 0).encode();
        anchors.write(fixture.chunk, ref.position(), original);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        assertTrue(presence.load(ref));
        when(actor.getUniqueId()).thenReturn(UUID.randomUUID());
        assertFalse(sites.beginBreak(block, instance, actor, ignored -> true));
        when(actor.getUniqueId()).thenReturn(ref.ownerId());
        when(claims.sample(instance.type())).thenThrow(new IllegalStateException("物品定义已变化。"))
                .thenReturn(new StackSample(1, "AQ==", 64));
        assertFalse(sites.beginBreak(block, instance, actor, ignored -> true));
        assertTrue(writers.accepting());
        when(claims.fits(eq(actor), any())).thenReturn(false);
        assertFalse(sites.beginBreak(block, instance, actor, ignored -> true));
        assertTrue(presence.authorized(actor, ref));
        when(claims.fits(eq(actor), any())).thenReturn(true, false, true);
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        assertFalse(sites.verifyBreak(block, instance, actor));
        sites.abortBreak(instance);
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        when(claims.wrench(actor)).thenReturn(false);
        assertFalse(sites.verifyBreak(block, instance, actor));
        sites.abortBreak(instance);
        when(claims.wrench(actor)).thenReturn(true);
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        when(actor.getGameMode()).thenReturn(GameMode.CREATIVE);
        assertFalse(sites.verifyBreak(block, instance, actor));
        sites.abortBreak(instance);
        assertTrue(presence.authorized(actor, ref));
        assertEquals(original, anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verifyNoInteractions(persistence);
        verify(store, never()).serial(any(), any());
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @Test
    void creativeRetiresWithoutIssuingAnItemOrTakingABagSlot() throws Exception {
        when(actor.getGameMode()).thenReturn(GameMode.CREATIVE);
        var marker = removeOnline();
        assertNotNull(marker.receipt());
        assertNull(marker.receipt().sample());
        when(store.retiredBy(ref.instanceId(), marker.operation())).thenReturn(true);
        receipt.complete(new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED));
        visit.accept(block);
        scheduled.complete(null);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
        verify(claims, never()).sample(any());
        verify(claims, never()).fits(any(), any());
        verify(claims, never()).claim(any(), any());
    }

    @Test
    void unloadedRemovalKeepsTheExactSampleAndNotifiesOnlyTheOriginalConnection() throws Exception {
        when(persistence.checkpoint(any(), any(), any(), anyString(), same(block), eq(Material.AIR)))
                .thenReturn(CompletableFuture.completedFuture(false));
        var marker = removeOnline();
        assertNotNull(marker.receipt().sample());
        verify(claims).verifying(new FoliaOnlinePlayerRef(ref.ownerId(), actor.getName(), connection));
        verify(store, never()).serial(any(), any());
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        sites.scan(fixture.chunk);
        verify(persistence).checkpoint(eq(ref.position()), isNull(), any(), eq(marker.encode()), isNull(), eq(Material.AIR));
        when(store.retiredBy(ref.instanceId(), marker.operation())).thenReturn(true);
        receipt.complete(new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED));
        visit.accept(block);
        scheduled.complete(null);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(claims, never()).claim(any(), any());
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
    }

    @Test
    void retirementCannotWriteUntilTheOriginalIdentityIsAbsentFromDisk() throws Exception {
        var confirmed = new CompletableFuture<Boolean>();
        when(persistence.checkpoint(eq(ref.position()), isNull(), any(), anyString(), same(block), eq(Material.AIR)))
                .thenReturn(confirmed);
        var marker = removeOnline();
        sites.scan(fixture.chunk);
        verify(persistence).checkpoint(eq(ref.position()), isNull(), any(), eq(marker.encode()), same(block), eq(Material.AIR));
        verifyNoMoreInteractions(persistence);
        assertFalse(sites.reserve(block, actor, instance.type(), UUID.randomUUID()));
        var occupied = FoliaMessages.bundled("workshop").text("workshop.teaneko.error.occupied");
        verify(actor).sendMessage(Component.text(occupied, NamedTextColor.YELLOW));
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verify(store, never()).serial(any(), any());
        var drain = writers.drain().toCompletableFuture();
        assertFalse(drain.isDone());
        confirmed.complete(true);
        var committed = new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED);
        verify(transactions).settle(any(), eq(committed));
        when(store.retiredBy(ref.instanceId(), marker.operation())).thenReturn(true);
        receipt.complete(committed);
        verify(execution).runAtBlock(eq(ref.position()), any());
        visit.accept(block);
        drain.get(1, TimeUnit.SECONDS);
        assertNull(presence.at(ref.position()));
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"放置", "加载补录", "扫描补录"})
    void registrationWaitsForActualPublicationEvenIfSchedulerCancelsDuringIt(String entry) throws Exception {
        restore(false);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        var anchor = new WorkshopAnchor(ref, ticket, 0);
        CompletableFuture<Void> drain;
        if ("放置".equals(entry)) {
            assertTrue(sites.reserve(block, actor, instance.type(), ticket));
            drain = writers.drain().toCompletableFuture();
            assertFalse(drain.isDone());
            sites.placed(block, instance);
        } else {
            anchors.write(fixture.chunk, ref.position(), anchor.encode());
            if ("加载补录".equals(entry)) {
                sites.loaded(block, instance);
            } else {
                sites.scan(fixture.chunk);
            }
            drain = writers.drain().toCompletableFuture();
        }
        assertEquals(anchor.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        assertFalse(drain.isDone());
        assertFalse(sites.reserve(block, actor, instance.type(), UUID.randomUUID()));
        when(store.current(ref)).thenReturn(row);
        receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        assertFalse(drain.isDone());
        doAnswer(call -> {
            scheduled.cancel(false);
            assertFalse(drain.isDone());
            return null;
        }).when(events).changed(ref, Change.LOADED);
        visit.accept(block);
        drain.get(1, TimeUnit.SECONDS);
        assertTrue(presence.epoch(ref) >= 0);
        verify(events).changed(ref, Change.LOADED);
        verify(store).finish(any(), eq(new Transfer(ticket, 1, Transfer.Status.COMMITTED)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void withdrawalCannotSettleAnUnconfirmedPlacement(boolean uncertain) throws Exception {
        restore(false);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        var drain = writers.drain().toCompletableFuture();
        sites.abort(ref.position(), UUID.randomUUID(), false);
        assertFalse(drain.isDone());
        sites.abort(ref.position(), ticket, uncertain);
        if (uncertain) {
            assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
        } else {
            drain.get(1, TimeUnit.SECONDS);
        }
        verify(store, never()).serial(any(), any());
    }

    @Test
    void missingPlatformCallbackCannotProduceSuccessfulDrain() {
        restore(false);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        var drain = writers.drain().toCompletableFuture();
        assertFalse(drain.isDone());
        sites.close();
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
    }

    @Test
    void failedRegistrationKeepsTheAnchorAndFailsDrain() {
        restore(false);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        sites.placed(block, instance);
        var drain = writers.drain().toCompletableFuture();
        receipt.completeExceptionally(new IllegalStateException("登记回执丢失"));
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
        assertEquals(new WorkshopAnchor(ref, ticket, 0).encode(),
                anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verify(store).isolate(List.of(ref));
        verify(execution, never()).runAtBlock(any(), any());
    }

    @Test
    void physicalReservationOnlyExcludesTheSameOwnerUntilCancellation() {
        restore(true);
        assertTrue(presence.load(ref));
        var neighbor = fixture.block(4, 64, 7, Material.GLASS);
        var other = fixture.block(5, 64, 7, Material.GLASS);
        var next = new FoliaBlockInstance(instance.type(), UUID.randomUUID(), Material.GLASS);
        var independent = new FoliaBlockInstance(instance.type(), UUID.randomUUID(), Material.GLASS);
        var same = new MachineRef(FoliaBlockPosition.capture(neighbor), next.type(), next.instanceId(), ref.ownerId());
        var second = new MachineRef(FoliaBlockPosition.capture(other), independent.type(), independent.instanceId(),
                UUID.randomUUID());
        for (var machine : List.of(same, second)) {
            when(store.current(machine)).thenReturn(new MachineRecord(machine, 1, Map.of(), "空机"));
            assertTrue(presence.register(machine));
            assertTrue(presence.load(machine));
        }
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        assertFalse(sites.beginBreak(neighbor, next, actor, ignored -> true));
        assertFalse(sites.beginBreak(other, independent, actor, ignored -> fail("不能拆除其他机主的机器。")));
        when(actor.getUniqueId()).thenReturn(second.ownerId());
        assertTrue(sites.beginBreak(other, independent, actor, ignored -> true));
        sites.abortBreak(instance);
        when(actor.getUniqueId()).thenReturn(ref.ownerId());
        assertTrue(sites.beginBreak(neighbor, next, actor, ignored -> true));
        sites.abortBreak(next);
        sites.abortBreak(independent);
        verify(store, never()).serial(any(), any());
        verifyNoInteractions(persistence);
    }

    @ParameterizedTest
    @ValueSource(strings = {"启动扫描", "玩家取消", "邻机缺锚"})
    void recoveredMarkerWaitsForScanOrPendingPlayerDecisionBeforeCleaningRelations(String outcome) {
        when(store.current(ref)).thenReturn(row);
        sites.restore(new WorkshopStore.Recovery(List.of(ref), Map.of()));
        var marker = new WorkshopAnchor(ref, ticket, row.revision());
        anchors.write(fixture.chunk, ref.position(), marker.encode());
        var other = new FoliaBlockInstance(instance.type(), UUID.randomUUID(), Material.GLASS);
        var neighbor = fixture.block(4, 64, 7, Material.GLASS);
        if (!"启动扫描".equals(outcome)) {
            assertTrue(presence.scanned());
            presence.activate();
            var member = new MachineRef(FoliaBlockPosition.capture(neighbor), other.type(), other.instanceId(),
                    ref.ownerId());
            when(store.current(member)).thenReturn(new MachineRecord(member, 1, Map.of(), "空机"));
            assertTrue(presence.register(member));
            assertTrue(presence.load(member));
            assertTrue(sites.beginBreak(neighbor, other, actor, ignored -> true));
            if ("邻机缺锚".equals(outcome)) {
                anchors.write(fixture.chunk, member.position(), new WorkshopAnchor(member, UUID.randomUUID(), 0).encode());
                when(blocks.find(neighbor)).thenReturn(Optional.of(other));
                assertTrue(sites.verifyBreak(neighbor, other, actor));
                anchors.remove(fixture.chunk, member.position());
                when(blocks.find(neighbor)).thenReturn(Optional.empty());
                when(neighbor.getType()).thenReturn(Material.AIR);
            }
        }
        var edit = mock(WorkshopEdit.class);
        when(transactions.edit(any(), eq(row), isNull())).thenReturn(edit);
        when(transactions.settle(any(), any())).thenReturn(receipt);
        sites.scan(fixture.chunk);
        assertTrue(presence.breaking(ref));
        verify(store, never()).serial(any(), any());
        verifyNoInteractions(persistence);
        if ("启动扫描".equals(outcome)) {
            assertTrue(sites.initialRegistrations().toCompletableFuture().isDone());
            assertTrue(presence.scanned());
        } else if ("邻机缺锚".equals(outcome)) {
            assertThrows(IllegalStateException.class,
                    () -> sites.removed(neighbor, other, FoliaBlockRemoval.PLAYER_BREAK));
            var drain = writers.drain().toCompletableFuture();
            assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
            verifyNoInteractions(persistence);
            verify(store, never()).serial(any(), any());
            assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
            return;
        } else {
            sites.abortBreak(other);
        }
        verify(persistence).checkpoint(eq(ref.position()), isNull(), any(), eq(marker.encode()), isNull(), isNull());
        verify(events).removing(ref, edit);
        when(store.retiredBy(ref.instanceId(), ticket)).thenReturn(true);
        receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        visit.accept(block);
        scheduled.complete(null);
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
    }

    @Test
    void declaredInventoryPreventsRemovalEvenWhenTheMachineAllowsIt() {
        var format = new IWorkshopRecords() {
            @Override
            public Set<NamespacedKey> machines() {
                return Set.of(instance.type());
            }

            @Override
            public Map<String, Field<?>> fields(NamespacedKey type) {
                return Map.of("stock", Field.inventory(Integer.class, () -> 0, count -> count == 0));
            }
        };
        when(store.codec()).thenReturn(new WorkshopCodec(List.of(format)));
        restore(true);
        when(store.current(ref)).thenReturn(new MachineRecord(ref, 1, Map.of("stock", 2), "非空"));
        assertTrue(presence.load(ref));
        assertFalse(sites.beginBreak(block, instance, actor, ignored -> true));
        assertFalse(presence.breaking(ref));

        assertTrue(presence.unload(ref));
        var marker = new WorkshopAnchor(ref, ticket, 1);
        anchors.write(fixture.chunk, ref.position(), marker.encode());
        sites.scan(fixture.chunk);
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verifyNoInteractions(persistence);
        verify(store, never()).serial(any(), any());
        verify(events, never()).removing(any(), any());
    }

    @Test
    void cancelledBreakEndsTheOriginalLeaseAndDrainingRejectsTheNextBreak() throws Exception {
        restore(true);
        assertTrue(presence.load(ref));
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        var drain = writers.drain().toCompletableFuture();
        assertFalse(drain.isDone());
        sites.abortBreak(instance);
        drain.get(1, TimeUnit.SECONDS);
        assertFalse(presence.breaking(ref));
        assertFalse(sites.beginBreak(block, instance, actor, ignored -> fail("排空后不应再次验空。")));
        verify(store, never()).serial(any(), any());
    }

    @Test
    void aFailureInsideTheClaimedVisitCannotBeMistakenForAnUnloadedChunk() {
        restore(false);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        sites.placed(block, instance);
        when(store.current(ref)).thenReturn(row);
        receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        var drain = writers.drain().toCompletableFuture();
        when(blocks.find(block)).thenAnswer(call -> {
            scheduled.cancel(false);
            throw new IllegalStateException("实物读取失败");
        });
        visit.accept(block);
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
        verify(store).isolate(List.of(ref));
        assertEquals(-1, presence.epoch(ref));
    }

    @Test
    void unloadingStillInvalidatesTheMachineWhileNewLoadsAreRefused() throws Exception {
        restore(true);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, 0).encode());
        assertTrue(presence.load(ref));
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
        sites.unloaded(ref.position(), instance);
        sites.loaded(block, instance);
        sites.scan(fixture.chunk);
        assertEquals(-1, presence.epoch(ref));
        verify(store, never()).serial(any(), any());
    }

    @Test
    void acceptedCancellationHandsOffToThePendingPermitRelease() throws Exception {
        restore(false);
        var area = WorkshopArea.at(ref.position());
        var released = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(released);
        sites.warm(area);
        assertTrue(sites.reserve(block, actor, PlanterTier.AUTO.key(), ticket));
        sites.unloading(area);
        var drain = writers.drain().toCompletableFuture();
        verify(store, never()).grant(eq(area.key()), anyString(), isNull());
        sites.abort(ref.position(), ticket, false);
        verify(store).grant(eq(area.key()), anyString(), isNull());
        assertFalse(drain.isDone());
        released.complete(null);
        drain.get(1, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void retirementAndRecoveryHoldUntilTheExactMarkerHasBeenRemoved(boolean resumed) throws Exception {
        restore(true);
        var edit = mock(WorkshopEdit.class);
        when(transactions.edit(any(), eq(row), isNull())).thenReturn(edit);
        when(transactions.settle(any(), any())).thenReturn(receipt);
        CompletableFuture<Void> drain;
        if (resumed) {
            anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, row.revision()).encode());
            sites.scan(fixture.chunk);
            drain = writers.drain().toCompletableFuture();
        } else {
            anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, 0).encode());
            assertTrue(presence.load(ref));
            assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
            when(blocks.find(block)).thenReturn(Optional.of(instance));
            assertTrue(sites.verifyBreak(block, instance, actor));
            when(blocks.find(block)).thenReturn(Optional.empty());
            when(block.getType()).thenReturn(Material.AIR);
            drain = writers.drain().toCompletableFuture();
            assertFalse(drain.isDone());
            sites.removed(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
            sites.abortBreak(instance);
        }
        var marker = WorkshopAnchor.decode(ref.position(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        assertEquals(row.revision(), marker.removalRevision());
        assertTrue(presence.breaking(ref));
        assertFalse(drain.isDone());
        var committed = new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED);
        verify(transactions).settle(any(), eq(committed));
        verify(events).removing(ref, edit);
        when(store.retiredBy(ref.instanceId(), marker.operation())).thenReturn(true);
        receipt.complete(committed);
        assertNull(presence.at(ref.position()));
        assertFalse(drain.isDone());
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verify(persistence).checkpoint(eq(ref.position()), isNull(), any(), eq(marker.encode()),
                resumed ? isNull() : same(block), resumed ? isNull() : eq(Material.AIR));
        doAnswer(call -> {
            assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
            return null;
        }).when(persistence).resumeFluids(block);
        verify(execution).runAtBlock(eq(ref.position()), any());
        when(blocks.find(block)).thenAnswer(call -> {
            scheduled.cancel(false);
            assertFalse(drain.isDone());
            return Optional.empty();
        });
        visit.accept(block);
        drain.get(1, TimeUnit.SECONDS);
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
        verify(persistence, times(resumed ? 0 : 1)).resumeFluids(block);
        verify(events).changed(ref, Change.REMOVED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failedReturnOrMismatchedRetirementKeepsTheOriginalMarker(boolean failedReturn) {
        when(persistence.checkpoint(eq(ref.position()), isNull(), any(), anyString(), same(block), eq(Material.AIR)))
                .thenReturn(failedReturn ? CompletableFuture.failedStage(new IllegalStateException("归票失败"))
                        : CompletableFuture.completedFuture(true));
        var marker = removeOnline();
        if (failedReturn) {
            verify(store, never()).serial(any(), any());
        } else {
            when(store.retiredBy(ref.instanceId(), ticket)).thenReturn(true);
            receipt.complete(new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED));
            verify(store).retiredBy(ref.instanceId(), marker.operation());
        }
        verify(execution, never()).runAtBlock(any(), any());
        verify(events, never()).changed(ref, Change.REMOVED);
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        var drain = writers.drain().toCompletableFuture();
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
    }

    @Test
    void ordinaryReplacementAfterRetirementKeepsTheBlockAndReleasesTheSite() throws Exception {
        var marker = removeOnline();
        when(store.retiredBy(ref.instanceId(), marker.operation())).thenReturn(true);
        receipt.complete(new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED));
        when(block.getType()).thenReturn(Material.WATER);
        visit.accept(block);
        scheduled.complete(null);
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
        verify(block, never()).setType(any());
        verify(block, never()).setType(any(), anyBoolean());
        verify(claims).claim(any(), eq(marker.operation()));
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @Test
    void ordinaryReplacementWithoutRetirementProofCannotCreateAReturn() {
        restore(true);
        var marker = new WorkshopAnchor(new WorkshopReturn(store.archive(), ref, row.revision(), ticket,
                ref.ownerId(), new StackSample(1, "AQ==", 64)));
        anchors.write(fixture.chunk, ref.position(), marker.encode());
        when(block.getType()).thenReturn(Material.STONE);
        sites.scan(fixture.chunk);
        verifyNoInteractions(persistence);
        verify(store, never()).serial(any(), any());
        verify(claims, never()).claim(any(), any());
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
    }

    @Test
    void lateRetirementCannotEraseTheNextMachineAfterRecovery() throws Exception {
        var marker = removeOnline();
        when(store.retiredBy(ref.instanceId(), marker.operation())).thenReturn(true);
        var committed = new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED);
        when(store.previous(WorkshopJournal.retirement(marker.receipt()))).thenReturn(committed);
        receipt.complete(committed);
        var earlier = visit;
        sites.scan(fixture.chunk);
        visit.accept(block);
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
        var replacement = new MachineRef(ref.position(), ref.type(), UUID.randomUUID(), ref.ownerId());
        var next = new WorkshopAnchor(replacement, UUID.randomUUID(), 0).encode();
        anchors.write(fixture.chunk, ref.position(), next);
        earlier.accept(block);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(next, anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verify(persistence).resumeFluids(block);
        verify(events).changed(ref, Change.REMOVED);
    }

    @Test
    void cancellationBeforeTheVisitCannotClearAnAnchorThroughALateCallback() throws Exception {
        restore(true);
        var marker = new WorkshopAnchor(ref, ticket, row.revision());
        anchors.write(fixture.chunk, ref.position(), marker.encode());
        var edit = mock(WorkshopEdit.class);
        when(transactions.edit(any(), eq(row), isNull())).thenReturn(edit);
        when(transactions.settle(any(), any())).thenReturn(receipt);
        sites.scan(fixture.chunk);
        when(store.retiredBy(ref.instanceId(), ticket)).thenReturn(true);
        receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        assertFalse(sites.reserve(block, actor, instance.type(), UUID.randomUUID()));
        var drain = writers.drain().toCompletableFuture();
        scheduled.cancel(false);
        drain.get(1, TimeUnit.SECONDS);
        visit.accept(block);
        sites.scan(fixture.chunk);
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
    }
}
