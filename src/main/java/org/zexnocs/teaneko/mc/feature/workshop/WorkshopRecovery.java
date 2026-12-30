package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.mc.core.handler.FoliaSpringSettings;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageRecovery;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopJournal.REGISTRY;

/**
 * 同版本独立停写工具。启动保护持有服务器单写者锁并保全现场后，先核对原始输入，再按号结案。
 * 不启动游戏、不触碰活玩家、不重新改槽，也不签发启动许可。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.12.0
 */
public final class WorkshopRecovery {
    private final Path root;
    private final WorkshopBinding binding;
    private final @Nullable Database database;

    private WorkshopRecovery(Path root, WorkshopBinding binding, @Nullable Database database) {
        this.root = root;
        this.binding = binding;
        this.database = database;
    }

    /**
     * 由持锁启动器在服务器进程之外调用。报告必须是全新文件，避免用上次的成功结果覆盖本次失败。
     *
     * @param args 模式、服务器根、报告路径，以及变更模式必需的只读输入摘要
     * @throws IOException 报告路径不可用或原始证据无法读取
     * @throws IllegalStateException 证据不一致、数据库失败或提交结果未明
     */
    public static void main(String[] args) throws IOException {
        if (args.length < 3 || !Set.of("inspect", "prepare", "migrate", "recover").contains(args[0])
                || ("inspect".equals(args[0]) ? args.length != 3
                : args.length != 4 || !args[3].matches("[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("用法：inspect|prepare|recover|migrate 服务器根 新报告路径 [原始输入摘要]");
        }
        var mode = args[0];
        var root = Path.of(args[1]).toRealPath();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("工坊核对需要有效的服务器根目录。");
        }
        try (var report = FileChannel.open(Path.of(args[2]), StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE)) {
            Object result;
            boolean success;
            try {
                result = execute(root, mode, args.length == 4 ? args[3] : null);
                success = true;
            } catch (Exception | LinkageError failure) {
                // 禁止输出连接串、密码、机器原文或第三方驱动的异常正文。
                result = Map.of("mode", mode, "clean", false, "failure", diagnostic(failure));
                success = false;
            }
            var content = ByteBuffer.wrap(JSON.writeValueAsBytes(result));
            while (content.hasRemaining()) {
                report.write(content);
            }
            report.force(true);
            if (!success) {
                throw new IllegalStateException("工坊核对未通过，请保全原始证据并检查本轮报告。");
            }
        }
    }

    /** 显式 dev 必须读取外部配置。首次核查一个尚不存在的 H2 文件不能以连接动作把它创建出来。 */
    private static Report execute(Path root, String mode, @Nullable String expected) throws Exception {
        var directory = root.resolve("plugins/TeaNekoMC");
        var profile = System.getProperty("spring.profiles.active", "prod");
        var environment = FoliaSpringSettings.load(directory, profile);
        var binding = new WorkshopBinding(environment);
        var url = environment.getRequiredProperty("spring.datasource.url");
        if (url.startsWith("jdbc:h2:file:")) {
            String name = url.substring("jdbc:h2:file:".length()).split(";", 2)[0];
            if (Files.notExists(Path.of(name + ".mv.db")) && Files.notExists(Path.of(name + ".h2.db"))) {
                return new WorkshopRecovery(root, binding, null).run(mode, expected);
            }
        }
        boolean readOnly = mode.equals("inspect") || mode.equals("prepare");
        if (!readOnly) {
            binding.requireWriteConfiguration();
        }
        try (var context = WorkshopOfflineDatabase.open(environment, readOnly)) {
            Database db = null;
            var source = context.getBean(DataSource.class);
            if (WorkshopOfflineDatabase.initialized(source)) {
                var journal = new WorkshopJournal(context.getBean(IEasyDataService.class),
                        context.getBean("virtualExecutor", Executor.class), source);
                if (!readOnly) {
                    journal.openWrites();
                }
                var codec = new WorkshopCodec(List.copyOf(context.getBeansOfType(IWorkshopRecords.class).values()));
                db = new Database(journal, codec);
            }
            return new WorkshopRecovery(root, binding, db).run(mode, expected);
        }
    }

    /** 只保留异常类型、位置及业务自身可公开的中文原因和操作号。 */
    private static List<String> diagnostic(Throwable failure) {
        var trace = new ArrayList<String>();
        for (var current = failure; current != null && trace.size() < 12; current = current.getCause()) {
            var stack = current.getStackTrace();
            String source = stack.length == 0 ? "" : stack[0].getClassName() + "." + stack[0].getMethodName();
            String reason = "";
            if (source.startsWith(WorkshopRecovery.class.getPackageName() + ".Workshop")
                    && current.getMessage() != null && current.getMessage().matches("[\\p{IsHan}，、。或与\\s]+"
                    + "(?:：[a-zA-Z0-9_\\-/., \\[\\]]{1,256})?")) {
                reason = " " + current.getMessage();
            }
            trace.add(current.getClass().getSimpleName() + " " + source + reason);
        }
        return trace;
    }

    /** 在同一停写窗口内为原始输入、二次确认和最终复读使用完全相同的计算规则。 */
    private Snapshot snapshot() throws IOException {
        var rows = database == null ? Map.<String, Map<String, String>>of() : database.journal().snapshot();
        var probe = FoliaStorageRecovery.probe(root);
        var state = binding.inspect(probe.archive(), rows);
        return new Snapshot(rows, probe, state, input(rows, probe, state));
    }

    /** 未完成物理重做时只读取原始证据目录，不能把可能半写的区域头送交业务解码。 */
    private Report run(String mode, @Nullable String expected) throws Exception {
        var current = snapshot();
        String input = current.input();
        if (expected != null && !expected.equals(input)) {
            throw new IllegalStateException("工坊原始输入已改变，必须重新核对。");
        }
        if (!current.state().bound()) {
            return initialize(mode, current);
        }
        var db = Objects.requireNonNull(database);
        var archive = Objects.requireNonNull(current.probe().archive());
        if (mode.equals("prepare")) {
            throw new IllegalStateException("工坊已经绑定，不允许重新签发初始化票。");
        }
        if (current.probe().redo() && mode.equals("inspect")) {
            var pending = current.rows().get(REGISTRY).keySet().stream().filter(key -> key.startsWith("pending/"))
                    .map(key -> UUID.fromString(key.substring("pending/".length()))).sorted().toList();
            return new Report(mode, archive, input, input, false, false, false, false, true, pending, List.of());
        }
        if (mode.equals("recover")) {
            requireUnchanged(input);
        } else if (current.probe().redo()) {
            throw new IllegalStateException("普通核账或迁移不能替代受保护单元的物理重做。");
        }
        var storage = FoliaStorageRecovery.open(root, mode.equals("recover"));
        var checked = WorkshopInspection.check(current.rows(), storage, db.codec());
        var decisions = checked.decisions().stream().map(Resolution::from).toList();
        if (mode.equals("inspect")) {
            return new Report(mode, archive, input, input, decisions.isEmpty(), false, false, false, false,
                    checked.ids(), decisions);
        }
        if (mode.equals("migrate")) {
            if (!Objects.requireNonNull(current.state().ticket()).legacy() || !decisions.isEmpty()
                    || !storage.units().isEmpty() || current.rows().values().stream().anyMatch(row -> row.containsKey("claim"))) {
                throw new IllegalStateException("已启用新协议，禁止用迁移替代恢复。");
            }
            // 迁移标记已经原子提交，且旧清单、实物世代均通过复核。重复执行只做读取。
            return new Report(mode, archive, input, input, true, false, false, false, false, List.of(), List.of());
        }
        if (!db.journal().snapshot().equals(current.rows())) {
            throw new IllegalStateException("完成物理核对期间工坊库发生变化。");
        }
        for (var decision : checked.decisions()) {
            await(db.journal().finish(decision.pending(), decision.evidence()));
        }
        return verified(mode, archive, input, decisions);
    }

    /** 首次启动只预登记。迁移在同一停写窗口保留旧记录、条件写入清单并发布正式绑定。 */
    private Report initialize(String mode, Snapshot current) throws Exception {
        var probe = current.probe();
        var state = current.state();
        var input = current.input();
        if (probe.redo() || mode.equals("recover")) {
            throw new IllegalStateException("未绑定世代的工坊库不能执行原版重做或业务恢复。");
        }
        if (probe.archive() != null && !FoliaStorageRecovery.open(root, false).units().isEmpty()) {
            throw new IllegalStateException("工坊库未绑定却已有受保护的原版单元。");
        }
        var original = WorkshopBinding.original(current.rows());
        if (state.schema() != null) {
            var baseline = WorkshopInspection.baseline(Objects.requireNonNull(probe.archive()),
                    Objects.requireNonNull(state.ticket()).signature(), original);
            if (!state.schema().equals(JSON.writeValueAsString(baseline))) {
                throw new IllegalStateException("初始化续办时工坊数据库登记与原始清单不一致。");
            }
        }
        if (state.legacy()) {
            WorkshopInspection.verifyLegacy(original, Objects.requireNonNull(database).codec());
        }
        if (mode.equals("inspect")) {
            return new Report(mode, probe.archive(), input, input, !state.legacy(), state.fresh(), state.initializing(),
                    state.legacy(), false, List.of(), List.of());
        }
        if (state.legacy() != mode.equals("migrate")) {
            throw new IllegalStateException("旧库需要签认迁移，空库只能预登记。");
        }
        requireUnchanged(input);
        var ticket = binding.issue(state, input);
        var archive = FoliaStorageRecovery.initialize(root);
        if (probe.archive() != null && !probe.archive().equals(archive)) {
            throw new IllegalStateException("续办时存档世代发生变化。");
        }
        if (mode.equals("prepare")) {
            var next = snapshot();
            if (!next.state().initializing() || !ticket.equals(next.state().ticket())
                    || !archive.equals(next.probe().archive()) || next.probe().redo()) {
                throw new IllegalStateException("工坊首次预登记无法复读。");
            }
            return new Report(mode, archive, input, next.input(), true, false, true, false, false, List.of(), List.of());
        }
        var db = Objects.requireNonNull(database);
        if (state.schema() == null) {
            await(db.journal().bind(WorkshopInspection.baseline(archive, ticket.signature(), original), original));
        }
        var rows = db.journal().snapshot();
        WorkshopInspection.check(rows, FoliaStorageRecovery.open(root, false), db.codec());
        binding.confirm(binding.inspect(archive, rows), null);
        return verified(mode, archive, input, List.of());
    }

    /** 变更前重新核对获准时的目录和数据库。任何输入漂移都必须重新签认。 */
    private void requireUnchanged(String approved) throws IOException {
        if (!approved.equals(snapshot().input())) {
            throw new IllegalStateException("核查期间原始输入发生变化。");
        }
    }

    /** 变更完成后重新打开原始文件、复读主库，不能拿结案回调当作二次核对。 */
    private Report verified(String mode, UUID archive, String input, List<Resolution> decisions) throws IOException {
        var end = snapshot();
        if (end.probe().redo() || !archive.equals(end.probe().archive()) || !end.state().bound()) {
            throw new IllegalStateException("结案后的物理重做或存档世代异常。");
        }
        var codec = Objects.requireNonNull(database).codec();
        var checked = WorkshopInspection.check(end.rows(), FoliaStorageRecovery.open(root, false), codec);
        if (!checked.decisions().isEmpty()) {
            throw new IllegalStateException("结案复核仍存在未决操作：" + checked.ids());
        }
        return new Report(mode, archive, input, end.input(), true, false, false, false, false, List.of(), decisions);
    }

    /** 仅独立程序入口在此等待。失败或超时须重新停写复读，不能再次执行外部改槽。 */
    private static void await(CompletionStage<?> stage) throws Exception {
        var result = stage.toCompletableFuture();
        result.get(120, TimeUnit.SECONDS);
    }

    /** 按目标和键稳定排序，以流式摘要覆盖原始业务行和未重做的物理目录。 */
    private static String input(Map<String, Map<String, String>> rows, FoliaStorageRecovery.Probe probe,
                                WorkshopBinding.State state) throws IOException {
        var ordered = new TreeMap<String, Map<String, String>>();
        rows.forEach((target, values) -> ordered.put(target, new TreeMap<>(values)));
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            try (var sink = new DigestOutputStream(OutputStream.nullOutputStream(), hash)) {
                JSON.writeValue(sink, new Object[]{2, probe.archive(), probe.redo(), probe.digest(), state, ordered});
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("运行环境缺少 SHA-256 摘要算法。", failure);
        }
    }

    /**
     * 只有数据库通用表存在时才开启工坊持久读取。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Database(WorkshopJournal journal, WorkshopCodec codec) {
    }

    /**
     * 一次停写核查的实际输入，包括未重做前的原始物理证据指纹。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Snapshot(Map<String, Map<String, String>> rows, FoliaStorageRecovery.Probe probe,
                            WorkshopBinding.State state, String input) {
    }

    /**
     * 交给持锁核准方的机读报告。input 始终表示执行前的证据，output 供新进程二次核验。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Report(String mode, @Nullable UUID archive, String input, String output, boolean clean,
                          boolean fresh, boolean initializing, boolean legacy, boolean redo,
                          List<UUID> pending, List<Resolution> decisions) {
    }

    /**
     * 单笔裁定只提供核账依据和摘要。机器库存及原版槽位原文留在原证据中。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Resolution(UUID operation, String unit, long sequence, long previous, String stage,
                              String evidence, long generation, Transfer.Status status, int amount, String intent) {
        static Resolution from(WorkshopUnitHistory.Decision decision) {
            var pending = decision.pending();
            var intent = pending.intent();
            var ticket = intent.ticket();
            var proof = decision.evidence();
            boolean applied = proof != null && proof.phase() == Delivery.Phase.AFTER;
            return new Resolution(ticket.opId(), WorkshopJournal.unitKey(ticket.target().unit()),
                    ticket.sequence(), ticket.previous(), intent.stage().name(),
                    proof == null ? "NO_MARK" : proof.phase().name(),
                    proof == null ? intent.floor() : proof.generation(),
                    applied ? Transfer.Status.COMMITTED : Transfer.Status.REJECTED,
                    applied ? ticket.plan().amount() : 0, WorkshopEncoding.digest(pending.raw()));
        }
    }
}
