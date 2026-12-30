package org.zexnocs.teaneko.mc.feature.home;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/**
 * 使用 GeneralEasyData 异步管理玩家家的位置、数量上限和补全快照。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since paperMC-1.0.0alpha
 * @version MC-1.14.0
 */
@Service
public class HomeService implements AutoCloseable {
    public static final String PERMISSION = "teaneko.home.use";
    public static final int DEFAULT_HOME_LIMIT = 10;
    static final String HOME_NAMESPACE = "teaneko-mc-home";
    private static final String HOME_KEY_PREFIX = "home:";
    private static final String HOME_LIMIT_KEY = "max-homes";

    private final FoliaExecutionService executionService;
    private final GeneralEasyData homes;
    private final FoliaChangeListeners<UUID> changes = new FoliaChangeListeners<>();
    private final KeyedStageQueue<UUID> playerQueues = new KeyedStageQueue<>();
    private final ConcurrentMap<UUID, List<String>> cachedHomeNames =
            new ConcurrentHashMap<>();
    private volatile long cacheGeneration;
    private boolean closed;

    /**
     * 创建绑定到当前 Spring 上下文和 Folia 调度器的 Home 服务。
     *
     * @param executionService Folia 执行域服务
     * @param dataService 当前上下文的持久化服务
     */
    public HomeService(FoliaExecutionService executionService, IEasyDataService dataService) {
        this.executionService = executionService;
        this.homes = new GeneralEasyData(dataService, HOME_NAMESPACE);
    }

    /**
     * 创建或更新一个家；更新已有家不占用新的数量名额。
     *
     * @param playerUuid 玩家 UUID
     * @param homeName Home 名称
     * @param worldName 世界名称
     * @param x 横坐标
     * @param y 纵坐标
     * @param z 竖坐标
     * @param yaw 水平朝向
     * @param pitch 垂直朝向
     * @return 保存结果阶段
     */
    public CompletionStage<SaveResult> saveHome(
            UUID playerUuid, String homeName, String worldName,
            double x, double y, double z, float yaw, float pitch) {
        Objects.requireNonNull(playerUuid, "玩家 UUID 不能为空。");
        Objects.requireNonNull(homeName, "家名称不能为空。");
        Objects.requireNonNull(worldName, "世界名称不能为空。");
        return enqueue(playerUuid, () -> {
            IEasyDataDto data = getPlayerData(playerUuid);
            String key = getHomeKey(homeName);
            int limit = getHomeLimit(data);
            boolean updating = data.has(key);
            if (!updating && countHomes(data) >= limit) {
                return CompletableFuture.completedFuture(
                        new SaveResult(SaveStatus.LIMIT_REACHED, limit)
                );
            }
            HomeSnapshot snapshot = new HomeSnapshot(
                    homeName, worldName, x, y, z, yaw, pitch
            );
            return data.getTaskConfig("保存玩家家位置")
                    .set(key, snapshot)
                    .pushWithFuture()
                    .finishStage()
                    .thenApply(ignored -> {
                        cacheHomeNames(playerUuid, data, cacheGeneration);
                        return new SaveResult(
                                updating ? SaveStatus.UPDATED : SaveStatus.CREATED, limit
                        );
                    });
        }).thenApply(result -> {
            if (result.status() != SaveStatus.LIMIT_REACHED) {
                changes.changed(playerUuid);
            }
            return result;
        });
    }

    /**
     * 查询玩家的指定 Home。
     *
     * @param playerUuid 玩家 UUID
     * @param homeName Home 名称
     * @return 可选 Home 快照阶段
     */
    public CompletionStage<Optional<HomeSnapshot>> findHome(UUID playerUuid, String homeName) {
        return enqueue(playerUuid, () -> {
            IEasyDataDto data = getPlayerData(playerUuid);
            HomeSnapshot snapshot = data.get(getHomeKey(homeName), HomeSnapshot.class);
            cacheHomeNames(playerUuid, data, cacheGeneration);
            return CompletableFuture.completedFuture(Optional.ofNullable(snapshot));
        });
    }

    /**
     * 查询玩家全部 Home 的名称有序快照。
     *
     * @param playerUuid 玩家 UUID
     * @return Home 快照列表阶段
     */
    public CompletionStage<List<HomeSnapshot>> findAllHomes(UUID playerUuid) {
        return enqueue(playerUuid, () -> {
            IEasyDataDto data = getPlayerData(playerUuid);
            List<HomeSnapshot> homes = data.keySet().stream()
                    .filter(key -> key.startsWith(HOME_KEY_PREFIX))
                    .map(key -> data.get(key, HomeSnapshot.class))
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing(HomeSnapshot::homeName))
                    .toList();
            cacheHomeNames(playerUuid, data, cacheGeneration);
            return CompletableFuture.completedFuture(homes);
        });
    }

    /**
     * 删除玩家的指定 Home。
     *
     * @param playerUuid 玩家 UUID
     * @param homeName Home 名称
     * @return 是否实际删除的完成阶段
     */
    public CompletionStage<Boolean> deleteHome(UUID playerUuid, String homeName) {
        return enqueue(playerUuid, () -> {
            IEasyDataDto data = getPlayerData(playerUuid);
            String key = getHomeKey(homeName);
            if (!data.has(key)) {
                return CompletableFuture.completedFuture(false);
            }
            return data.getTaskConfig("删除玩家家位置")
                    .remove(key)
                    .pushWithFuture()
                    .finishStage()
                    .thenApply(ignored -> {
                        cacheHomeNames(playerUuid, data, cacheGeneration);
                        return true;
                    });
        }).thenApply(removed -> {
            if (removed) {
                changes.changed(playerUuid);
            }
            return removed;
        });
    }

    /** 仅在实际提交成功后通知该玩家的目录，读取和预热不会触发重入。 */
    AutoCloseable watch(UUID playerUuid, Runnable refresh) {
        return changes.watch(playerUuid, refresh);
    }

    /**
     * 获取仅供 Tab 补全读取的 Home 名称不可变快照。
     *
     * @param playerUuid 玩家 UUID
     * @return 缓存中的 Home 名称
     */
    public List<String> findCachedHomeNames(UUID playerUuid) {
        return cachedHomeNames.getOrDefault(playerUuid, List.of());
    }

    /**
     * 在异步执行域预加载玩家 Home 名称缓存。
     *
     * @param playerUuid 玩家 UUID
     * @return 预加载完成阶段
     */
    public CompletionStage<Void> preloadHomeNames(UUID playerUuid) {
        long generation = cacheGeneration;
        return enqueue(playerUuid, () -> {
            cacheHomeNames(playerUuid, getPlayerData(playerUuid), generation);
            return CompletableFuture.completedFuture(null);
        });
    }

    /**
     * 清理全部 Home 补全缓存，并撤销已排队的旧预加载对本轮缓存的写入权限。
     */
    public synchronized void clearCachedHomeNames() {
        cacheGeneration++;
        cachedHomeNames.clear();
    }

    /**
     * 查询玩家当前 Home 数量上限。
     *
     * @param playerUuid 玩家 UUID
     * @return 数量上限阶段
     */
    public CompletionStage<Integer> getHomeLimit(UUID playerUuid) {
        return enqueue(playerUuid, () -> CompletableFuture.completedFuture(
                getHomeLimit(getPlayerData(playerUuid))
        ));
    }

    /**
     * 修改玩家 Home 数量上限，不删除已经存在的 Home。
     *
     * @param playerUuid 玩家 UUID
     * @param maxHomes 新数量上限
     * @return 修改完成阶段
     */
    public CompletionStage<Void> setHomeLimit(UUID playerUuid, int maxHomes) {
        if (maxHomes < 0) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("玩家家数量上限不能为负数。")
            );
        }
        return enqueue(playerUuid, () -> getPlayerData(playerUuid)
                .getTaskConfig("修改玩家家数量上限")
                .set(HOME_LIMIT_KEY, maxHomes)
                .pushWithFuture()
                .finishStage()
                .thenApply(ignored -> null));
    }

    private IEasyDataDto getPlayerData(UUID playerUuid) {
        return homes.get(playerUuid.toString());
    }

    private int getHomeLimit(IEasyDataDto data) {
        Integer limit = data.get(HOME_LIMIT_KEY, Integer.class, DEFAULT_HOME_LIMIT);
        return limit == null ? DEFAULT_HOME_LIMIT : Math.max(0, limit);
    }

    private long countHomes(IEasyDataDto data) {
        return data.keySet().stream().filter(key -> key.startsWith(HOME_KEY_PREFIX)).count();
    }

    private String getHomeKey(String homeName) {
        return HOME_KEY_PREFIX + homeName;
    }

    /** 预加载绑定提交时的轮次，普通读写完成后按当前轮次刷新。 */
    private void cacheHomeNames(UUID playerUuid, IEasyDataDto data, long generation) {
        List<String> names = data.keySet().stream()
                .filter(key -> key.startsWith(HOME_KEY_PREFIX))
                .map(key -> key.substring(HOME_KEY_PREFIX.length()))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
        synchronized (this) {
            if (!closed && cacheGeneration == generation) {
                cachedHomeNames.put(playerUuid, names);
            }
        }
    }

    /**
     * 将同一玩家的全部数据库操作串行组合，不同玩家仍可并发执行。
     */
    private <T> CompletionStage<T> enqueue(
            UUID playerUuid,
            Supplier<CompletionStage<T>> operation) {
        return playerQueues.submit(playerUuid,
                () -> executionService.supplyAsync(operation).thenCompose(stage -> stage));
    }

    /**
     * 停止后续数据库操作并释放本服务拥有的名称缓存。
     */
    @Override
    public void close() {
        playerQueues.close();
        changes.close();
        synchronized (this) {
            closed = true;
            clearCachedHomeNames();
        }
    }

    /**
     * Home 保存结果状态。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    public enum SaveStatus {
        CREATED,
        UPDATED,
        LIMIT_REACHED
    }

    /**
     * 保存玩家家的结果。
     *
     * @param status 保存状态
     * @param maxHomes 当前数量上限
     * @author zExNocs
     * @date 2026/12/03
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    public record SaveResult(SaveStatus status, int maxHomes) {
    }

    /**
     * 可序列化的玩家家位置快照。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    public record HomeSnapshot(String homeName, String worldName,
                               double x, double y, double z, float yaw, float pitch) {
    }
}
