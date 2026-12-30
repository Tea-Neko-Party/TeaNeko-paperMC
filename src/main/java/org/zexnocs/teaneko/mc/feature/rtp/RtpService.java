package org.zexnocs.teaneko.mc.feature.rtp;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.plugin.java.JavaPlugin;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 在当前世界逐个检查随机落点。同一玩家只有一次查找可以进行，冷却从实际传送成功时开始。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(priority = 150, dependsOn = {FoliaExecutionService.class, FoliaPlayerDirectory.class})
public final class RtpService implements ITeaNekoInitializer {
    public static final String PERMISSION = "teaneko.rtp.use";
    private static final int MAX_ATTEMPTS = 8;
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final FoliaMessages messages;
    private final RegistrationSlot<State> runtime = new RegistrationSlot<>("随机传送", State::close);

    /**
     * @param execution 区域查询与玩家传送执行域
     * @param players 本次登录的连接目录
     * @param dataDirectory 插件数据目录，用于启动时加载文案覆盖
     */
    public RtpService(FoliaExecutionService execution, FoliaPlayerDirectory players,
                       @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        this.execution = execution;
        this.players = players;
        this.messages = FoliaMessages.load(Path.of(dataDirectory), "rtp");
    }

    /**
     * 方形边长独立于旧圆形半径，旧服未设置边长时同样使用 10000 格，不改写外置配置。
     *
     * @param plugin 当前插件
     * @throws IllegalArgumentException 范围或秒数不符合配置约定
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        runtime.register(() -> {
            var config = plugin.getConfig();
            if (config.contains("rtp") && !config.isConfigurationSection("rtp")) {
                throw new IllegalArgumentException("config.yml 中的 rtp 必须是配置节。");
            }
            if (!(config.get("rtp.side-length", 10_000) instanceof Integer sideLength) || sideLength < 1) {
                throw new IllegalArgumentException("config.yml 中的 rtp.side-length 必须为正整数，单位为格。");
            }
            if (!(config.get("rtp.cooldown-seconds", 60) instanceof Integer seconds) || seconds < 0) {
                throw new IllegalArgumentException("config.yml 中的 rtp.cooldown-seconds 必须为非负整数，单位为秒。");
            }
            return new State(sideLength, seconds);
        });
    }

    /**
     * 在指令入口位置周围查找落点，玩家跨世界或断线后不再提交传送。
     *
     * @param player 发起传送的玩家
     * @param origin 指令入口位置
     * @return 搜索、冷却或传送结果，供指令回复
     */
    public CompletionStage<String> randomTeleport(FoliaOnlinePlayerRef player, FoliaLocationSnapshot origin) {
        var state = runtime.current();
        if (state == null) {
            return CompletableFuture.completedFuture(messages.text("rtp.unavailable"));
        }
        var id = player.uuid();
        if (!state.searching.add(id)) {
            return CompletableFuture.completedFuture(messages.text("rtp.searching"));
        }
        var until = state.cooldowns.getIfPresent(id);
        long remaining = until == null ? 0 : until - System.nanoTime();
        if (remaining > 0) {
            state.searching.remove(id);
            long seconds = Math.ceilDiv(remaining, TimeUnit.SECONDS.toNanos(1));
            return CompletableFuture.completedFuture(messages.format("rtp.cooldown", Map.of("seconds", seconds)));
        }
        var work = new StageScope();
        try {
            var area = execution.supplyAtRegion(origin, location -> RtpArea.capture(location, state.sideLength));
            var search = ScopedStage.from(work.track(area))
                    .thenCompose(bounds -> search(state, work, player, bounds, MAX_ATTEMPTS));
            var result = state.tasks.track(work.bind(search));
            result.whenComplete((message, failure) -> state.searching.remove(id));
            return ScopedStage.from(result);
        } catch (RuntimeException failure) {
            work.close();
            state.searching.remove(id);
            throw failure;
        }
    }

    /** 只有前一个落点确实不可用时才继续，避免同时生成多个远处区块。 */
    private CompletionStage<String> search(State state, StageScope work, FoliaOnlinePlayerRef player,
                                           RtpArea area, int attempts) {
        if (work.isClosed() || runtime.current() != state || !players.isOnline(player)) {
            return CompletableFuture.completedFuture(messages.text("rtp.disconnected"));
        }
        var candidate = attempts > 0 ? area.sample() : Optional.<FoliaLocationSnapshot>empty();
        if (candidate.isEmpty()) {
            return CompletableFuture.completedFuture(messages.text("rtp.no_landing"));
        }
        var query = execution.supplyAtChunk(candidate.get(),
                location -> !work.isClosed() && runtime.current() == state && players.isOnline(player)
                        && RtpArea.fitsBorder(location),
                RtpService::findLanding);
        return ScopedStage.from(work.track(query)).thenCompose(result -> {
            if (result.isEmpty()) {
                return search(state, work, player, area, attempts - 1);
            }
            var target = result.get();
            var transfer = execution.teleportPlayer(player, target, entity -> !work.isClosed()
                    && runtime.current() == state && entity.hasPermission(PERMISSION)
                    && entity.getWorld().getName().equals(area.origin().worldName()));
            return ScopedStage.from(work.track(transfer)).thenApply(success -> {
                if (!success) {
                    return messages.text("rtp.failed");
                }
                if (runtime.current() == state && state.cooldownNanos > 0) {
                    state.cooldowns.put(player.uuid(), System.nanoTime() + state.cooldownNanos);
                }
                return messages.format("rtp.success", Map.of(
                        "x", (int) Math.floor(target.x()), "y", (int) target.y(), "z", (int) Math.floor(target.z())));
            });
        });
    }

    /** 普通世界和末地只检查地表。下界从逻辑高度以下寻找有两格净空的地面，避开基岩顶。 */
    private static Optional<FoliaLocationSnapshot> findLanding(Location location) {
        var world = location.getWorld();
        int x = location.getBlockX();
        int z = location.getBlockZ();
        int min = world.getMinHeight();
        boolean nether = world.getEnvironment() == World.Environment.NETHER;
        int top = nether ? Math.min(world.getMaxHeight(), min + world.getLogicalHeight()) - 3
                : world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (top < min || top + 2 >= world.getMaxHeight()) {
            return Optional.empty();
        }
        int bottom = nether ? min : top;
        for (int y = top; y >= bottom; y--) {
            var ground = world.getBlockAt(x, y, z);
            if (!ground.isSolid() || ground.isLiquid() || !clear(world.getBlockAt(x, y + 1, z))
                    || !clear(world.getBlockAt(x, y + 2, z)) || !isLand(ground)) {
                continue;
            }
            return Optional.of(new FoliaLocationSnapshot(world.getName(), x + 0.5, y + 1, z + 0.5,
                    location.getYaw(), location.getPitch()));
        }
        return Optional.empty();
    }

    /**
     * 高度图仍可能指向露出的树干、菌盖或冰层。含水方块也可能有完整上表面，须检查实际方块状态。
     *
     * @param ground 当前区域内已通过固体和液体初筛的地面
     * @return 地面干燥、有完整顶面且没有明显接触伤害时为真
     */
    private static boolean isLand(Block ground) {
        var type = ground.getType();
        switch (type) {
            case ICE, PACKED_ICE, BLUE_ICE, FROSTED_ICE, POWDER_SNOW, MAGMA_BLOCK, CACTUS, CAMPFIRE, SOUL_CAMPFIRE,
                 FARMLAND, MANGROVE_ROOTS, RED_MUSHROOM_BLOCK, BROWN_MUSHROOM_BLOCK,
                 NETHER_WART_BLOCK, WARPED_WART_BLOCK, SHROOMLIGHT -> {
                return false;
            }
            default -> {
                var name = type.name();
                if (name.endsWith("_LEAVES") || name.endsWith("_LOG") || name.endsWith("_WOOD")
                        || name.endsWith("_STEM") || name.endsWith("_HYPHAE")) {
                    return false;
                }
            }
        }
        var data = ground.getBlockData();
        return !(data instanceof Waterlogged wet && wet.isWaterlogged())
                && data.isFaceSturdy(BlockFace.UP, BlockSupport.FULL);
    }

    /** 仅允许空气和可穿过的普通草丛，避免把火、液体、传送门或细雪当作净空。 */
    private static boolean clear(Block block) {
        return block.isEmpty() || block.getType() == Material.SHORT_GRASS || block.getType() == Material.TALL_GRASS;
    }

    /** 停止本轮搜索并释放玩家冷却。 */
    @Override
    public void close() {
        runtime.close();
    }

    /**
     * 本轮插件独享的任务和计时。过期缓存按写入时间失效，查询不会延长冷却。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.0.0
     * @version MC-1.12.0
     */
    private static final class State implements AutoCloseable {
        private final int sideLength;
        private final long cooldownNanos;
        private final Cache<UUID, Long> cooldowns;
        private final Set<UUID> searching = ConcurrentHashMap.newKeySet();
        private final StageScope tasks = new StageScope();

        private State(int sideLength, int seconds) {
            this.sideLength = sideLength;
            cooldownNanos = TimeUnit.SECONDS.toNanos(seconds);
            cooldowns = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofSeconds(seconds)).build();
        }

        /** 取消本轮尚未完成的查询，服务端已接收的传送由服务端处理。 */
        @Override
        public void close() {
            tasks.close();
            searching.clear();
            cooldowns.invalidateAll();
        }
    }
}
