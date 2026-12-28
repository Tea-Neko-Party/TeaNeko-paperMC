package org.zexnocs.teaneko.mc.core.npc;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.bukkit.util.VoxelShape;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.zexnocs.teaneko.app.TeaNekoAppApplication;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDtoTaskConfig;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.execution.FoliaEntityRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcStatus;
import org.zexnocs.teaneko.mc.core.npc.bridge.IFoliaNpcGesture;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcModel;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.feature.npc.Chachamao;
import org.zexnocs.teaneko.mc.feature.npc.command.NpcCommand;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;

/**
 * 通过实际指令、生命周期和事件入口验证同号存档与本体代次。存储使用独立 H2，
 * 以可显式推进的区域、实体和菜单回调模拟分域交错，不占用游戏或桌面。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FoliaNpcServiceTest {
    private final UUID worldId = UUID.randomUUID();
    private final FoliaOnlinePlayerRef admin = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Tester", UUID.randomUUID());
    private final Queue<Runnable> regions = new ConcurrentLinkedQueue<>();
    private final Queue<Runnable> ticks = new ConcurrentLinkedQueue<>();
    private final List<Mannequin> spawned = new ArrayList<>();
    private final Map<FoliaEntityRef, Entity> registered = new HashMap<>();
    private final List<String> replies = new ArrayList<>();
    private ConfigurableApplicationContext context;
    private JdbcTemplate jdbc;
    private FoliaExecutionService execution;
    private FoliaPlayerDirectory players;
    private FoliaRenderService render;
    private FoliaMenuService menus;
    private FoliaNpcService npcs;
    private FoliaNpcEvents events;
    private JavaPlugin plugin;
    private Player player;
    private World world;
    private Chunk chunk;
    private Block floor;
    private Location feet;
    private RayTraceResult hit;
    private MockedStatic<Bukkit> owned;
    private MockedStatic<Mannequin> profiles;

    @BeforeAll
    void start(@TempDir Path directory) {
        FoliaMenuTypeFixture.initialize();
        context = new SpringApplicationBuilder(TeaNekoAppApplication.class)
                .web(WebApplicationType.NONE).registerShutdownHook(false)
                .initializers(application -> application.getBeanFactory()
                        .registerSingleton("testOutputFilter", new TestOutputFilter()))
                .run("--spring.profiles.active=prod", "--spring.main.banner-mode=off",
                        "--spring.main.lazy-initialization=true", "--spring.config.location=classpath:/application.properties",
                        "--spring.datasource.driver-class-name=org.h2.Driver",
                        "--spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID(),
                        "--spring.jpa.hibernate.ddl-auto=create-drop", "--teaneko.mc.data-directory=" + directory,
                        "--teaneko.paper.data-directory=" + directory, "--teaneko.plugin.version=MC-1.10.0");
        jdbc = context.getBean(JdbcTemplate.class);
    }

    @AfterAll
    void stop() {
        if (context != null) {
            context.close();
        }
    }

    @BeforeEach
    void prepare(@TempDir Path directory) {
        jdbc.update("delete from general_data where namespace='teaneko.npc'");
        regions.clear();
        ticks.clear();
        spawned.clear();
        registered.clear();
        replies.clear();
        plugin = mock();
        Server server = mock();
        PluginManager manager = mock();
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(server.getPluginManager()).thenReturn(manager);
        doAnswer(call -> {
            events = call.getArgument(0);
            return null;
        }).when(manager).registerEvents(any(), eq(plugin));
        player = mock(Player.class, withSettings().extraInterfaces(IFoliaNpcGesture.class));
        players = mock();
        menus = mock();
        render = mock();
        execution = mock();
        when(player.getUniqueId()).thenReturn(admin.uuid());
        when(player.getServer()).thenReturn(server);
        when(player.hasPermission(FoliaNpcService.ADMIN)).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(player.isValid()).thenReturn(true);
        when(players.referenceOf(player)).thenReturn(admin);
        when(players.isOnline(admin)).thenReturn(true);
        when(players.findOnline(admin.uuid().toString())).thenReturn(Optional.of(admin));
        when(players.visibleOnlinePlayerNames(player)).thenReturn(List.of(admin.name()));
        var inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        var range = mock(AttributeInstance.class);
        when(range.getValue()).thenReturn(4.0);
        when(player.getAttribute(any())).thenReturn(range);
        profiles = mockStatic(Mannequin.class);
        owned = mockStatic(Bukkit.class);
        world = mock();
        chunk = mock();
        when(chunk.getWorld()).thenReturn(world);
        when(world.getUID()).thenReturn(worldId);
        when(world.getMaxHeight()).thenReturn(320);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 8.5, 64, 6.5));
        when(player.getEyeLocation()).thenReturn(new Location(world, 8.5, 65.62, 6.5));
        when(server.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
        when(server.isOwnedByCurrentRegion(any(Entity.class))).thenReturn(true);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        owned.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
        owned.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 0, 0, 0)).thenReturn(true);
        WorldBorder border = mock();
        when(world.getWorldBorder()).thenReturn(border);
        when(border.isInside(any())).thenReturn(true);
        floor = mock();
        when(floor.getLocation()).thenAnswer(call -> new Location(world, 8, 63, 8));
        when(floor.getWorld()).thenReturn(world);
        when(floor.isSolid()).thenReturn(true);
        when(floor.getType()).thenReturn(Material.STONE);
        BlockData top = mock();
        when(floor.getBlockData()).thenReturn(top);
        when(top.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(true);
        var air = mock(Block.class);
        when(air.isEmpty()).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt()))
                .thenAnswer(call -> call.getArgument(1, Integer.class) == 63 ? floor : air);
        hit = new RayTraceResult(new Vector(8.5, 64, 8.5), floor, BlockFace.UP);
        when(world.rayTrace(any(Location.class), any(), eq(4.0), eq(FluidCollisionMode.NEVER), eq(false),
                eq(0.0), any())).thenAnswer(call -> hit);
        when(world.spawn(any(Location.class), eq(Mannequin.class),
                ArgumentMatchers.<Consumer<Mannequin>>any())).thenAnswer(call -> {
            feet = call.getArgument(0);
            var mannequin = mock(Mannequin.class);
            var id = UUID.randomUUID();
            when(mannequin.getUniqueId()).thenReturn(id);
            when(mannequin.getEntityId()).thenReturn(100 + spawned.size());
            when(mannequin.getWorld()).thenReturn(world);
            when(mannequin.getLocation()).thenAnswer(location -> feet.clone());
            when(mannequin.getWidth()).thenReturn(0.6);
            when(mannequin.getHeight()).thenReturn(1.8);
            when(mannequin.getTrackedBy()).thenReturn(Set.of(player));
            when(player.canSee(mannequin)).thenReturn(true);
            var pdc = mock(PersistentDataContainer.class);
            when(mannequin.getPersistentDataContainer()).thenReturn(pdc);
            var tags = new HashMap<org.bukkit.NamespacedKey, String>();
            doAnswer(write -> tags.put(write.getArgument(0), write.getArgument(2)))
                    .when(pdc).set(any(), eq(PersistentDataType.STRING), anyString());
            when(pdc.get(any(), eq(PersistentDataType.STRING))).thenAnswer(read -> tags.get(read.getArgument(0)));
            Consumer<Mannequin> configure = call.getArgument(2);
            configure.accept(mannequin);
            assertTrue(tags.get(new org.bukkit.NamespacedKey("teaneko", "npc_body")).endsWith("/" + id));
            verify(mannequin).setPersistent(false);
            when(mannequin.isValid()).thenReturn(true);
            doAnswer(remove -> {
                when(mannequin.isValid()).thenReturn(false);
                return null;
            }).when(mannequin).remove();
            spawned.add(mannequin);
            return mannequin;
        });
        schedulers();
        npcs = new FoliaNpcService(execution, players, menus, render, mock(), context.getBean(IEasyDataService.class),
                List.of(new Chachamao()), directory.toString());
        npcs.initialize(plugin);
        assertEquals(Set.of("teaneko:chachamao"), npcs.types());
    }

    private void schedulers() {
        when(execution.supplyAsync(any())).thenAnswer(call -> {
            Supplier<?> task = call.getArgument(0);
            return result(task);
        });
        when(execution.supplyForPlayer(eq(admin), any())).thenAnswer(call -> {
            Function<Player, ?> operation = call.getArgument(1);
            return result(() -> operation.apply(player));
        });
        when(execution.runForPlayerLater(any(), anyLong(), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(execution.forEachLoadedChunk(any())).thenAnswer(call -> {
            Consumer<Chunk> loaded = call.getArgument(0);
            loaded.accept(chunk);
            return CompletableFuture.completedFuture(null);
        });
        when(execution.runAtBlock(any(), any())).thenAnswer(call -> {
            Consumer<Block> spawn = call.getArgument(1);
            var ready = new CompletableFuture<Void>();
            regions.add(() -> {
                spawn.accept(floor);
                ready.complete(null);
            });
            return ready;
        });
        when(execution.registerEntity(any())).thenAnswer(call -> {
            Entity body = call.getArgument(0);
            var ref = new FoliaEntityRef(body.getUniqueId(), UUID.randomUUID());
            registered.put(ref, body);
            return ref;
        });
        when(execution.supplyForEntity(any(), anyLong(), any())).thenAnswer(call -> {
            var next = new CompletableFuture<>();
            FoliaEntityRef ref = call.getArgument(0);
            Function<Entity, ?> operation = call.getArgument(2);
            ticks.add(() -> {
                if (!next.isDone()) {
                    try {
                        next.complete(operation.apply(registered.get(ref)));
                    } catch (RuntimeException exception) {
                        next.completeExceptionally(exception);
                    }
                }
            });
            return next;
        });
        when(execution.checkOwnedEntity(any(), any())).thenAnswer(call -> {
            Predicate<Entity> check = call.getArgument(1);
            return check.test(registered.get(call.getArgument(0)));
        });
        when(execution.retireEntity(any(), any())).thenAnswer(call -> {
            Consumer<Entity> retire = call.getArgument(1);
            retire.accept(registered.remove(call.getArgument(0)));
            return CompletableFuture.completedFuture(null);
        });
    }

    private static CompletionStage<?> result(Supplier<?> call) {
        try {
            return CompletableFuture.completedFuture(call.get());
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @AfterEach
    void close() {
        try (var regionsMock = owned; var profileMock = profiles) {
            if (npcs != null) {
                npcs.close();
                npcs = null;
            }
        }
    }

    private Mannequin create() throws Exception {
        var sender = new FoliaCommandActor(admin.uuid(), admin.name(), FoliaCommandActor.ActorType.PLAYER,
                admin, message -> {
                    replies.add(message);
                    return CompletableFuture.completedFuture(null);
                });
        var data = FoliaCommandFixture.data(NpcCommand.class, sender);
        var command = new NpcCommand(npcs, execution);
        await(command.create(data, "Cha", "teaneko:chachamao", List.of()));
        assertTrue(replies.getLast().contains("/tnnpc info cha"), replies::toString);
        assertEquals(FoliaNpcStatus.State.STARTING, npcs.info("cha").state());
        regions.remove().run();
        ticks.remove().run();
        assertEquals(FoliaNpcStatus.State.STAY, npcs.info("cha").state());
        verify(render).showNpc(any(), eq(1L), anyLong(), any(FoliaNpcModel.class),
                anyDouble(), anyDouble(), anyDouble(), anyFloat(), eq(false), eq(false));
        return spawned.getLast();
    }

    private static void await(CompletionStage<?> stage) throws Exception {
        stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private FoliaNpcRecord persisted() {
        String json = jdbc.queryForObject("select o_value from general_data where namespace='teaneko.npc' "
                + "and target='instances' and o_key='cha'", String.class);
        return JsonMapper.builder().build().readValue(json, FoliaNpcRecord.class);
    }

    @Test
    void normalStopKeepsAcceptedPreparationAndRejectsNewWritesUntilTheNativeDecision(@TempDir Path dataDirectory)
            throws Exception {
        npcs.close();
        var storage = mock(FoliaStorageService.class);
        when(storage.available()).thenReturn(true);
        var log = mock(Logger.class);
        when(plugin.getLogger()).thenReturn(log);
        npcs = new FoliaNpcService(execution, players, menus, render, storage, context.getBean(IEasyDataService.class),
                List.of(new Chachamao()), dataDirectory.toString());
        npcs.initialize(plugin);
        ArgumentCaptor<Supplier<? extends CompletionStage<Void>>> drain = ArgumentCaptor.captor();
        ArgumentCaptor<Runnable> approve = ArgumentCaptor.captor();
        verify(storage).registerDrain(eq(FoliaNpcService.class), drain.capture(), approve.capture());
        var waitingForPlayer = new CompletableFuture<Void>();
        doAnswer(call -> {
            Function<Player, ?> operation = call.getArgument(1);
            return waitingForPlayer.thenApply(ignored -> operation.apply(player));
        }).when(execution).supplyForPlayer(eq(admin), any());
        var accepted = npcs.create(admin, "cha", "teaneko:chachamao");
        var duplicate = npcs.create(admin, "cha", "teaneko:chachamao");
        var draining = drain.getValue().get().toCompletableFuture();
        assertFalse(draining.isDone());
        var late = assertThrows(ExecutionException.class,
                () -> await(npcs.create(admin, "late", "teaneko:chachamao")));
        assertEquals("npc.not_ready", assertInstanceOf(FoliaNpcFailure.class, late.getCause()).key());
        waitingForPlayer.complete(null);
        await(accepted);
        var rejected = assertThrows(ExecutionException.class, () -> await(duplicate));
        assertEquals("npc.duplicate", assertInstanceOf(FoliaNpcFailure.class, rejected.getCause()).key());
        await(draining);
        assertEquals(List.of("cha"), npcs.names());
        assertEquals(npcs.info("cha").record(), persisted());
        assertEquals(1, jdbc.queryForObject("select count(*) from general_data where namespace='teaneko.npc'",
                Integer.class));
        verify(log, never()).info("NPC 已受理的存档操作全部结束。");
        approve.getValue().run();
        npcs.close();
        verify(log).info("NPC 已受理的存档操作全部结束。");
    }

    @Test
    void revalidatesTheAdminAndRejectsOldConfirmationsAcrossRevisionsAndRecreation() throws Exception {
        create();
        var initial = persisted();
        var old = npcs.confirmRemoval(admin, "cha");
        when(player.hasPermission(FoliaNpcService.ADMIN)).thenReturn(false);
        var denied = assertThrows(ExecutionException.class,
                () -> await(npcs.look(admin, "cha", FoliaNpcRecord.Look.PLAYER)));
        assertInstanceOf(SecurityException.class, denied.getCause());
        assertEquals(initial, persisted());
        when(player.hasPermission(FoliaNpcService.ADMIN)).thenReturn(true);
        await(npcs.look(admin, "cha", FoliaNpcRecord.Look.PLAYER));
        ticks.remove().run();
        assertEquals(1, spawned.size());
        assertEquals(initial.id(), persisted().id());
        assertEquals(2, persisted().revision());
        assertEquals(FoliaNpcRecord.Look.PLAYER, persisted().look());
        var stale = assertThrows(ExecutionException.class, () -> await(npcs.remove(admin, "cha", old)));
        assertInstanceOf(FoliaNpcFailure.class, stale.getCause());
        var code = npcs.confirmRemoval(admin, "cha");
        var rejoined = new FoliaOnlinePlayerRef(admin.uuid(), admin.name(), UUID.randomUUID());
        assertThrows(FoliaNpcFailure.class, () -> npcs.remove(rejoined, "cha", code));
        await(npcs.remove(admin, "cha", code));
        assertTrue(npcs.names().isEmpty());
        assertEquals(0, jdbc.queryForObject("select count(*) from general_data where namespace='teaneko.npc'",
                Integer.class));
        await(npcs.create(admin, "cha", initial.type()));
        assertTrue(regions.isEmpty(), "原真身退役确认前不能再生成。");
        ticks.remove().run();
        regions.remove().run();
        ticks.remove().run();
        assertNotEquals(initial.id(), persisted().id());
        assertThrows(FoliaNpcFailure.class, () -> npcs.remove(admin, "cha", code));
        assertEquals(2, spawned.size());
    }

    @Test
    void committedStayAfterDepartureOnlyRestoresInTheNewChunk(@TempDir Path directory) throws Exception {
        interruptedStay(directory, WriteResult.COMMITTED);
    }

    @Test
    void rejectedStayAfterDepartureRestoresTheOriginalAnchorOnce(@TempDir Path directory) throws Exception {
        interruptedStay(directory, WriteResult.REJECTED);
    }

    @Test
    void unreadableStayResultAfterDepartureQuarantinesBothAnchors(@TempDir Path directory) throws Exception {
        interruptedStay(directory, WriteResult.UNKNOWN);
    }

    /**
     * 停在提交前的三种真实业务分支。成功仍写独立 H2，拒绝与回执异常只在数据库边界注入。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private enum WriteResult {
        COMMITTED, REJECTED, UNKNOWN
    }

    /** A 一直加载，停在 B 的真身在通过最后一次授权后先离场。失败、成功和未知不能共用恢复策略。 */
    private void interruptedStay(Path directory, WriteResult outcome) throws Exception {
        npcs.close();
        var real = context.getBean(IEasyDataService.class);
        var data = mock(IEasyDataService.class, delegatesTo(real));
        var storage = mock(FoliaStorageService.class);
        when(storage.available()).thenReturn(true);
        npcs = new FoliaNpcService(execution, players, menus, render, storage, data,
                List.of(new Chachamao()), directory.toString());
        npcs.initialize(plugin);
        var body = create();
        when(player.getLocation()).thenReturn(new Location(world, 24.5, 64, 7.5));
        await(npcs.follow(admin, "cha", admin));
        var before = persisted();
        var destination = mock(Chunk.class);
        when(destination.getWorld()).thenReturn(world);
        when(destination.getX()).thenReturn(1);
        when(world.isChunkLoaded(1, 0)).thenReturn(true);
        owned.when(() -> Bukkit.isOwnedByCurrentRegion(world, 1, 0)).thenReturn(true);
        owned.when(() -> Bukkit.isOwnedByCurrentRegion(world, 1, 0, 1, 0)).thenReturn(true);
        feet.setX(24.5);
        when(body.getBoundingBox()).thenAnswer(call -> new BoundingBox(24.2, 64, 8.2, 24.8, 65.8, 8.8));
        ticks.remove().run();
        var entered = new CompletableFuture<Void>();
        var proceed = new CompletableFuture<Void>();
        doAnswer(call -> {
            entered.complete(null);
            proceed.get(10, TimeUnit.SECONDS);
            if (outcome == WriteResult.REJECTED) {
                throw new IllegalStateException("拒绝提交，尚未派发数据库操作。");
            }
            if (outcome == WriteResult.UNKNOWN) {
                var dto = mock(IEasyDataDto.class);
                var task = mock(IEasyDataDtoTaskConfig.class);
                when(dto.getTaskConfig(anyString())).thenReturn(task);
                when(task.replaceIfEqual(eq("cha"), anyString(), anyString())).thenReturn(task);
                var lost = CompletableFuture.<ITaskResult<Void>>failedFuture(new IllegalStateException("提交结果丢失"));
                when(task.pushWithFuture()).thenReturn(new TaskFuture<>(mock(ILogger.class), "停留写入", lost));
                return dto;
            }
            return real.createUncached(call.getArgument(0), call.getArgument(1));
        }).when(data).createUncached(any(), eq("instances"));
        if (outcome == WriteResult.UNKNOWN) {
            doThrow(new IllegalStateException("无法回读")).when(data).snapshot(any(), eq(Set.of("instances")));
        }
        var saving = npcs.stay(admin, "cha");
        try {
            ticks.remove().run();
            ticks.remove().run();
            await(entered);
            var removed = mock(EntityRemoveFromWorldEvent.class);
            when(removed.getEntity()).thenReturn(body);
            when(body.isValid()).thenReturn(false);
            events.removed(removed);
            events.removed(removed);
            when(world.isChunkLoaded(1, 0)).thenReturn(false);
            events.unloaded(new ChunkUnloadEvent(destination));
            events.loaded(new ChunkLoadEvent(chunk, false));
            assertTrue(regions.isEmpty(), "停留未决期间，旧锚点不能发出第二张生成票。");
            assertEquals(before, persisted());
        } finally {
            proceed.complete(null);
        }
        if (outcome == WriteResult.COMMITTED) {
            await(saving);
            assertEquals(before.id(), persisted().id());
            assertEquals(before.revision() + 1, persisted().revision());
            assertEquals(24.5, persisted().anchor().x());
            assertEquals(FoliaNpcRecord.Mode.STAY, persisted().mode());
        } else {
            assertThrows(ExecutionException.class, () -> await(saving));
            assertEquals(before, persisted());
        }
        var approve = ArgumentCaptor.<Supplier<? extends CompletionStage<Void>>>captor();
        verify(storage).registerDrain(eq(FoliaNpcService.class), approve.capture(), any());
        var draining = approve.getValue().get();
        if (outcome == WriteResult.UNKNOWN) {
            assertThrows(ExecutionException.class, () -> await(draining));
        } else {
            await(draining);
        }
        events.loaded(new ChunkLoadEvent(chunk, false));
        assertEquals(outcome == WriteResult.REJECTED ? 1 : 0, regions.size());
        when(world.isChunkLoaded(1, 0)).thenReturn(true);
        events.loaded(new ChunkLoadEvent(destination, false));
        events.loaded(new ChunkLoadEvent(destination, false));
        if (outcome == WriteResult.UNKNOWN) {
            assertTrue(regions.isEmpty());
            return;
        }
        assertEquals(1, regions.size());
        regions.remove().run();
        assertEquals(2, spawned.size());
        assertEquals(persisted().anchor().x(), feet.getX());
        assertTrue(regions.isEmpty());
    }

    @Test
    void restoresOneBodyAndIgnoresOldChunkAndConnectionWorkAfterStop() throws Exception {
        var first = create();
        var before = persisted();
        await(npcs.follow(admin, "cha", admin));
        feet.setX(9.75);
        ticks.remove().run();
        events.unloaded(new ChunkUnloadEvent(chunk));
        events.loaded(new ChunkLoadEvent(chunk, false));
        assertTrue(regions.isEmpty());
        var stopping = npcs.stay(admin, "cha");
        ticks.remove().run();
        ticks.remove().run();
        await(stopping);
        assertEquals(9.75, persisted().anchor().x());
        assertEquals(FoliaNpcRecord.Mode.STAY, persisted().mode());
        npcs.close();
        verify(first).remove();
        npcs.initialize(plugin);
        events.unloaded(new ChunkUnloadEvent(chunk));
        events.loaded(new ChunkLoadEvent(chunk, false));
        regions.remove().run();
        assertEquals(1, spawned.size(), "卸载后的旧生成票不能发布活体。");
        regions.remove().run();
        for (int i = 0; i < 4 && !ticks.isEmpty(); i++) {
            ticks.remove().run();
        }
        assertTrue(ticks.isEmpty(), "静止角色不能留下活跃的跟随链。");
        assertEquals(before.id(), npcs.info("cha").record().id());
        assertEquals(9.75, npcs.info("cha").current().x());
        assertEquals(2, spawned.size());
        var departed = mock(EntityRemoveFromWorldEvent.class);
        when(departed.getEntity()).thenReturn(first);
        events.removed(departed);
        assertTrue(regions.isEmpty());
        when(departed.getEntity()).thenReturn(spawned.getLast());
        events.removed(departed);
        events.removed(departed);
        assertEquals(1, regions.size());
        var late = regions.remove();
        npcs.close();
        late.run();
        assertEquals(2, spawned.size());
    }

    @Test
    void onlyARealMainHandHitGreetsAndProtectsTheOriginalHeldItem() throws Exception {
        var body = create();
        when(player.hasPermission(FoliaNpcService.ADMIN)).thenReturn(false);
        var held = mock(ItemStack.class);
        when(held.clone()).thenReturn(held);
        when(player.getInventory().getItem(EquipmentSlot.HAND)).thenReturn(held);
        when(player.getInventory().getItem(EquipmentSlot.OFF_HAND)).thenReturn(held);
        var nearby = mock(Mannequin.class);
        when(nearby.getUniqueId()).thenReturn(UUID.randomUUID());
        var other = new PlayerInteractEntityEvent(player, nearby, EquipmentSlot.HAND);
        events.interact(other);
        assertFalse(other.isCancelled());
        var hitEvent = new PlayerInteractAtEntityEvent(player, body, new Vector(), EquipmentSlot.HAND);
        events.interact(hitEvent);
        assertTrue(hitEvent.isCancelled());
        hit = new RayTraceResult(new Vector(), nearby);
        events.interact(new PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND));
        hit = new RayTraceResult(new Vector(), body);
        var off = new PlayerInteractEntityEvent(player, body, EquipmentSlot.OFF_HAND);
        events.interact(off);
        assertTrue(off.isCancelled());
        verifyNoInteractions(menus);
        verify((IFoliaNpcGesture) player, never()).teaneko$beginNpcGesture();
        var session = mock(FoliaMenuSession.class);
        when(session.closed()).thenReturn(new CompletableFuture<>());
        when(menus.openSession(eq(admin), eq(""), any())).thenAnswer(call -> {
            Function<Player, FoliaMenu> factory = call.getArgument(2);
            var page = factory.apply(player);
            assertEquals(Component.text("茶茶猫"), page.title());
            assertEquals(1, page.rows());
            assertEquals(Set.of(4), page.buttons().keySet());
            return CompletableFuture.completedFuture(session);
        });
        var stacks = new FoliaItemStackFixture();
        try (var items = mockStatic(ItemStack.class)) {
            items.when(() -> ItemStack.of(Material.BOOK)).thenAnswer(call -> stacks.stack(Material.BOOK, 1, new HashMap<>()));
            events.interact(new PlayerInteractAtEntityEvent(player, body, new Vector(), EquipmentSlot.HAND));
            events.interact(new PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND));
        }
        verify(body).swingMainHand();
        verify((IFoliaNpcGesture) player).teaneko$beginNpcGesture();
        verify(menus).openSession(eq(admin), eq(""), any());
        var use = mock(PlayerInteractEvent.class);
        when(use.getPlayer()).thenReturn(player);
        when(use.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(use.getHand()).thenReturn(EquipmentSlot.HAND);
        when(use.getItem()).thenReturn(held);
        events.heldItem(use);
        events.heldItem(use);
        verify(use).setUseItemInHand(Event.Result.DENY);
        when(use.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
        when(use.getAction()).thenReturn(Action.RIGHT_CLICK_AIR);
        hit = null;
        events.heldItem(use);
        verify(use).setUseItemInHand(Event.Result.DENY);
        hit = new RayTraceResult(new Vector(), body);
        events.heldItem(use);
        verify(use, times(2)).setUseItemInHand(Event.Result.DENY);
        npcs.close();
        verify(session).close();
    }

    @Test
    void warnsWhenEvenTheOffHandIsOccupiedWithoutTheNativeGesture() throws Exception {
        var body = create();
        var plain = mock(Player.class, delegatesTo(player));
        when(players.referenceOf(plain)).thenReturn(admin);
        when(body.getTrackedBy()).thenReturn(Set.of(plain));
        hit = new RayTraceResult(new Vector(), body);
        var held = mock(ItemStack.class);
        when(held.clone()).thenReturn(held);
        when(player.getInventory().getItem(EquipmentSlot.OFF_HAND)).thenReturn(held);
        events.interact(new PlayerInteractEntityEvent(plain, body, EquipmentSlot.HAND));
        verify(plain).sendActionBar(Component.text(npcs.messages().text("npc.empty_hands")));
        verifyNoInteractions(menus);
    }

    @Test
    void pistonsOnlyStopForAClaimedBodyInTheActualSweep() throws Exception {
        var body = create();
        var ordinary = mock(Mannequin.class);
        when(ordinary.getUniqueId()).thenReturn(UUID.randomUUID());
        owned.when(() -> Bukkit.isOwnedByCurrentRegion(any(Entity.class))).thenReturn(true);
        var box = new BoundingBox(8.2, 64, 8.2, 8.8, 65.8, 8.8);
        when(body.getBoundingBox()).thenReturn(box);
        var candidates = new ArrayList<Entity>();
        candidates.add(ordinary);
        when(world.getNearbyEntities(any(BoundingBox.class), any())).thenAnswer(call -> {
            BoundingBox query = call.getArgument(0);
            Predicate<Entity> filter = call.getArgument(1);
            return query.overlaps(box) ? candidates.stream().filter(filter).toList() : List.of();
        });
        Block base = mock();
        when(base.getWorld()).thenReturn(world);
        when(base.getX()).thenReturn(7);
        when(base.getY()).thenReturn(64);
        when(base.getZ()).thenReturn(8);
        var head = new BlockPistonExtendEvent(base, List.of(), BlockFace.EAST);
        events.extend(head);
        assertFalse(head.isCancelled());
        candidates.add(body);
        events.extend(head);
        assertTrue(head.isCancelled());

        when(base.getX()).thenReturn(6);
        var stone = mock(Block.class);
        when(stone.getX()).thenReturn(7);
        when(stone.getY()).thenReturn(64);
        when(stone.getZ()).thenReturn(8);
        VoxelShape shape = mock();
        when(stone.getCollisionShape()).thenReturn(shape);
        when(shape.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0, 0, 0, 1, 1, 1)));
        var push = new BlockPistonExtendEvent(base, List.of(stone), BlockFace.EAST);
        events.extend(push);
        assertTrue(push.isCancelled());
        var pull = new BlockPistonRetractEvent(base, List.of(stone), BlockFace.WEST);
        events.retract(pull);
        assertFalse(pull.isCancelled());

        when(shape.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0, 0, 0, 1, 1, 0.125),
                new BoundingBox(0, 0, 0.875, 1, 1, 1)));
        var gap = new BlockPistonExtendEvent(base, List.of(stone), BlockFace.EAST);
        events.extend(gap);
        assertFalse(gap.isCancelled());
        when(world.isChunkLoaded(0, 0)).thenReturn(false);
        doThrow(new AssertionError("不得读取未加载区块的碰撞形状。")).when(stone).getCollisionShape();
        events.extend(gap);
        assertFalse(gap.isCancelled());
    }

    @Test
    void rejectedReloadKeepsThePreviouslyPublishedCatalog(@TempDir Path other) throws Exception {
        var before = FoliaNpcCatalog.load(other, List.of(new Chachamao()), plugin.getLogger(), true);
        var role = before.roles().get("teaneko:chachamao");
        assertEquals(Set.of("idle", "greet", "walk"), role.model().clips().keySet());
        assertThrows(IllegalArgumentException.class, () -> FoliaNpcCatalog.load(other,
                List.of(new Chachamao(), new Chachamao()), plugin.getLogger(), true));
        var file = other.resolve("i18n/zh_cn/npc.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"npc.chachamao.name\":\"新名字\"}");
        var replacement = new FoliaNpcService(execution, players, menus, render, mock(),
                context.getBean(IEasyDataService.class), List.of(new Chachamao()), other.toString());
        try {
            replacement.initialize(plugin);
            assertEquals("新名字", replacement.messages().text("npc.chachamao.name"));
            Files.writeString(file, "{\"npc.chachamao.name\":\"{unexpected}\"}");
            assertThrows(ExecutionException.class, () -> await(replacement.reload()));
            assertEquals("新名字", replacement.messages().text("npc.chachamao.name"));
        } finally {
            replacement.close();
        }
    }

    /**
     * 只装配生产组件，隔离其他测试的故意冲突样本。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private static final class TestOutputFilter extends TypeExcludeFilter {
        private static final String OUTPUT =
                FoliaNpcServiceTest.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm();

        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            return reader.getResource().getURL().toExternalForm().startsWith(OUTPUT);
        }
    }
}
