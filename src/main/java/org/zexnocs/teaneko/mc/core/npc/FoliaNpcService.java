package org.zexnocs.teaneko.mc.core.npc;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord.Look;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord.Mode;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcStatus;
import org.zexnocs.teaneko.mc.core.npc.api.IFoliaNpcRole;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 公开角色的实例管理入口。初始化期间先订阅区域变化，完成持久目录和到场核对后才接受管理。
 * 所有写入按短名排队，排到队首才在实际管理员连接上验权，提交完成后再改变世界。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
@TeaNekoInitializer(priority = 400, dependsOn = {FoliaExecutionService.class, FoliaMenuService.class,
        FoliaStorageService.class})
public final class FoliaNpcService implements ITeaNekoInitializer {
    public static final String ADMIN = "teaneko.npc.admin";
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final FoliaMenuService menus;
    private final FoliaRenderService render;
    private final FoliaStorageService storage;
    private final IEasyDataService data;
    private final List<IFoliaNpcRole> handlers;
    private final Path directory;
    private final FoliaMessages startup;
    private volatile @Nullable Run current;

    /**
     * @param execution 执行域入口
     * @param players 登录快照
     * @param menus 受保护的窗口
     * @param render 逐连接展示
     * @param storage 正常停服时在数据库关闭前排空已受理的写入
     * @param data 本次 Spring 上下文的持久服务
     * @param handlers 业务声明与处理器
     * @param directory 语言覆盖所在的插件目录
     */
    public FoliaNpcService(FoliaExecutionService execution, FoliaPlayerDirectory players, FoliaMenuService menus,
                           FoliaRenderService render, FoliaStorageService storage, IEasyDataService data,
                           List<IFoliaNpcRole> handlers,
                           @Value("${teaneko.mc.data-directory}") String directory) {
        this.execution = execution;
        this.players = players;
        this.menus = menus;
        this.render = render;
        this.storage = storage;
        this.data = data;
        this.handlers = List.copyOf(handlers);
        this.directory = Path.of(directory);
        this.startup = FoliaMessages.bundled("npc");
    }

    /** 先封装本轮资源再登记监听。恢复失败保留故障信息，不能当作全新的空库。 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (current != null) {
            throw new IllegalStateException("NPC 服务已启动。");
        }
        var logger = plugin.getLogger();
        var population = new FoliaNpcPopulation(execution, players, render, logger);
        var confirmations = new ConcurrentHashMap<UUID, Confirmation>();
        var events = new FoliaNpcEvents(population, execution, players, menus, logger, confirmations::remove);
        var run = new Run(population, new FoliaNpcStore(data, logger), events, logger, confirmations);
        current = run;
        try {
            if (storage.available()) {
                storage.registerDrain(FoliaNpcService.class, run.store()::drain, () ->
                        logger.info("NPC 已受理的存档操作全部结束。"));
            } else {
                logger.warning("未连接原生存储引导，NPC 可用原生人形，停服时无法提前等待在途存档。");
            }
            plugin.getServer().getPluginManager().registerEvents(events, plugin);
            execution.supplyAsync(() -> {
                var catalog = FoliaNpcCatalog.load(directory, handlers, logger, false);
                if (current != run) {
                    throw new CancellationException("NPC 启动轮次已结束。");
                }
                return population.restore(run.store().restore(), catalog);
            }).thenCompose(scan -> scan).whenComplete((ignored, failure) -> {
                if (current != run) {
                    return;
                }
                if (failure != null) {
                    logger.log(Level.SEVERE, "NPC 目录恢复失败，已暂停管理和生成。", TaskFuture.unwrapException(failure));
                } else {
                    logger.info("NPC 目录就绪，已登记 " + population.names().size() + " 个实例。");
                }
            });
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    /**
     * 显式重载声明、语言和姿势。所有已保存实例必须仍能被解释，失败保留上一份完整目录。
     *
     * @return 目录切换完成的阶段
     */
    public CompletionStage<Void> reload() {
        var run = running();
        return execution.supplyAsync(() -> FoliaNpcCatalog.load(directory, handlers, run.logger(), true))
                .thenAccept(run.population()::replaceCatalog);
    }

    /** @return 管理提示快照，启动失败时也可反馈未就绪 */
    public FoliaMessages messages() {
        var run = current;
        return run == null ? startup : run.population().messages(startup);
    }

    /** @return 内存中允许创建的角色类型，未就绪时不提供补全 */
    public Set<String> types() {
        var run = current;
        return run == null ? Set.of() : run.population().types();
    }

    /** @return 规范短名的不可变有序快照 */
    public List<String> names() {
        var run = current;
        return run == null ? List.of() : run.population().names();
    }

    /** @return 按短名排序的已确认记录与在场状态 */
    public List<FoliaNpcStatus> list() {
        return running().population().list();
    }

    /**
     * @param name 管理短名
     * @return 已保存意图与当前活体位置
     */
    public FoliaNpcStatus info(String name) {
        return running().population().status(name);
    }

    /**
     * @param operator 发起管理操作的原连接
     * @param name 规范短名
     * @param type 角色类型键
     * @return 档案提交完成的阶段，现场恢复独立进行
     */
    public CompletionStage<Void> create(FoliaOnlinePlayerRef operator, String name, String type) {
        if (!FoliaNpcRecord.validName(name)) {
            throw new FoliaNpcFailure("npc.invalid_name");
        }
        var run = running();
        return edit(run, operator, name, null, player -> {
            var role = run.population().requireReady().roles().get(type);
            if (role == null) {
                throw new FoliaNpcFailure("npc.unknown_type", Map.of("type", type));
            }
            var definition = role.definition();
            var record = new FoliaNpcRecord(1, name, UUID.randomUUID(), 1, type, definition.version(), true, null,
                    FoliaNpcTarget.create(player), definition.model() == null ? Look.PLAYER : Look.MODEL, Mode.STAY);
            return CompletableFuture.completedStage(record);
        });
    }

    /**
     * @param operator 管理员原连接
     * @param name 管理短名
     * @param look 每个观察者在资源允许时采用的外观
     * @return 新偏好提交完成的阶段
     */
    public CompletionStage<Void> look(FoliaOnlinePlayerRef operator, String name, Look look) {
        var run = running();
        var record = run.population().record(name);
        return edit(run, operator, name, record, player -> {
            if (look == Look.MODEL && run.population().requireReady().require(record).definition().model() == null) {
                throw new FoliaNpcFailure("npc.unsupported");
            }
            return CompletableFuture.completedStage(next(record, record.owner(), record.anchor(), look, record.mode()));
        });
    }

    /**
     * @param operator 管理员原连接
     * @param name 管理短名
     * @param owner 本次可见的在线目标，档案只保存其 UUID
     * @return 归属和意图提交完成的阶段
     */
    public CompletionStage<Void> follow(FoliaOnlinePlayerRef operator, String name, FoliaOnlinePlayerRef owner) {
        var run = running();
        var record = run.population().record(name);
        return edit(run, operator, name, record, player -> {
            if (!run.population().requireReady().require(record).definition().follows()) {
                throw new FoliaNpcFailure("npc.unsupported");
            }
            if (!players.isOnline(owner) || !players.visibleOnlinePlayerNames(player).contains(owner.name())) {
                throw new FoliaNpcFailure("npc.offline", Map.of("player", owner.name()));
            }
            return CompletableFuture.completedStage(next(record, owner.uuid(), record.anchor(), record.look(), Mode.FOLLOW));
        });
    }

    /**
     * @param operator 管理员原连接
     * @param name 管理短名
     * @return 安全停步点提交完成的阶段。明确拒绝才恢复原移动意图
     */
    public CompletionStage<Void> stay(FoliaOnlinePlayerRef operator, String name) {
        var run = running();
        var record = run.population().record(name);
        var actor = run.population().actor(record);
        return edit(run, operator, name, record, player -> actor.freeze(record).thenCompose(anchor -> {
            run.population().reserveStay(record, actor, anchor);
            return execution.supplyForPlayer(operator, currentPlayer -> {
                authorize(currentPlayer);
                if (current != run || run.population().actor(record) != actor) {
                    throw new FoliaNpcFailure("npc.stale");
                }
                return next(record, record.owner(), anchor, record.look(), Mode.STAY);
            });
        }));
    }

    /**
     * @param operator 已在实体域验权的管理员连接
     * @param name 管理短名
     * @return 只属于本连接上一次确认请求和原修订的确认码
     */
    public String confirmRemoval(FoliaOnlinePlayerRef operator, String name) {
        var run = running();
        var row = run.population().record(name);
        var code = UUID.randomUUID().toString().substring(0, 8);
        run.confirmations().put(operator.uuid(), new Confirmation(operator, row, code));
        return code;
    }

    /**
     * @param operator 管理员原连接
     * @param name 管理短名
     * @param code 原提示对应的单次确认码
     * @return 原实例删除完成的阶段
     */
    public CompletionStage<Void> remove(FoliaOnlinePlayerRef operator, String name, String code) {
        var run = running();
        var confirmation = run.confirmations().get(operator.uuid());
        if (confirmation == null || !confirmation.operator().equals(operator) || !confirmation.code().equals(code)
                || !confirmation.record().name().equals(name)
                || !run.confirmations().remove(operator.uuid(), confirmation)) {
            throw new FoliaNpcFailure("npc.stale");
        }
        return edit(run, operator, name, confirmation.record(), player -> CompletableFuture.completedStage(null));
    }

    private static FoliaNpcRecord next(FoliaNpcRecord original, @Nullable UUID owner, FoliaNpcRecord.Anchor anchor,
                                       Look look, Mode mode) {
        return new FoliaNpcRecord(original.format(), original.name(), original.id(),
                Math.incrementExact(original.revision()), original.type(), original.definitionVersion(),
                original.enabled(), owner, anchor, look, mode);
    }

    /** 等待队首期间发生的撤权、退出或重建，均不能借前一次快照继续写。 */
    private CompletionStage<Void> edit(Run run, FoliaOnlinePlayerRef operator, String name,
                                       @Nullable FoliaNpcRecord expected,
                                       Function<Player, CompletionStage<@Nullable FoliaNpcRecord>> prepare) {
        return run.store().edit(name, expected, () -> execution.supplyForPlayer(operator, player -> {
            authorize(player);
            if (run != current || expected != null && !run.population().matches(expected)) {
                throw new FoliaNpcFailure("npc.stale");
            }
            if (expected == null && run.population().contains(name)) {
                throw new FoliaNpcFailure("npc.duplicate", Map.of("name", name));
            }
            return prepare.apply(player);
        }).thenCompose(stage -> stage), next -> run.population().publish(name, next),
                () -> run.population().rejectStay(name, expected));
    }

    private static void authorize(Player player) {
        if (!player.hasPermission(ADMIN)) {
            throw new SecurityException("当前玩家没有 NPC 管理权限。");
        }
    }

    private Run running() {
        var run = current;
        if (run == null) {
            throw new FoliaNpcFailure("npc.not_ready");
        }
        run.population().requireReady();
        return run;
    }

    /** 正常停服已经完成本轮排空。独立停用也先封住写入，再撤监听、窗口和移动，不阻塞 Global。 */
    @Override
    public synchronized void close() {
        var run = current;
        if (run == null) {
            return;
        }
        current = null;
        run.store().close();
        run.events().close();
        run.confirmations().clear();
        run.population().close();
    }

    /**
     * 由一次初始化独占，迟到回调只能触达已封闭的旧集合。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Run(FoliaNpcPopulation population, FoliaNpcStore store, FoliaNpcEvents events, Logger logger,
                       Map<UUID, Confirmation> confirmations) {
    }

    /**
     * 管理删除只承认最后一张票，不以可重用短名代替实例身份。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Confirmation(FoliaOnlinePlayerRef operator, FoliaNpcRecord record, String code) {
    }
}
