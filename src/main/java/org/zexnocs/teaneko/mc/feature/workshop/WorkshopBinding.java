package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageRecovery;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopJournal.REGISTRY;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopJournal.SCHEMA;

/**
 * 将首次获准的数据库目标、存档世代、原始清单与同库迁移标记绑定。
 * 两份文件一经发布永不改写，先有初始化票才允许写库，库与正式凭据相符后才允许业务写入。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.12.0
 */
@Component
final class WorkshopBinding {
    private final Path directory;
    private final Path initial;
    private final Path bound;
    private final String destination;
    private final boolean writeConfigured;

    WorkshopBinding(Environment environment) {
        directory = Path.of(environment.getRequiredProperty("teaneko.mc.data-directory")).toAbsolutePath().normalize();
        initial = directory.resolve("workshop-initial-v2.json");
        bound = directory.resolve("workshop-bound-v2.json");
        // 首次登记核对实际连接目标。成功绑定后改用库内随机身份，允许整套备份在隔离地址复验。
        String url = environment.getRequiredProperty("spring.datasource.url");
        writeConfigured = !url.startsWith("jdbc:h2:") || url.startsWith("jdbc:h2:file:")
                && java.util.Arrays.stream(url.split(";")).skip(1).anyMatch("WRITE_DELAY=0"::equalsIgnoreCase);
        var target = url.split("[?;]", 2)[0];
        destination = WorkshopEncoding.digest(JSON.writeValueAsString(new Object[]{
                environment.getActiveProfiles(), environment.getRequiredProperty("spring.datasource.driver-class-name"),
                target}));
    }

    /** 配置应从首个写连接起禁用延迟写。实际引擎值另在每次持久屏障核实。 */
    void requireWriteConfiguration() {
        if (!writeConfigured) {
            throw new IllegalStateException("工坊写入要求本地 H2 文件库显式配置 WRITE_DELAY=0。");
        }
    }

    /**
     * 缺少一端的正式凭据时只允许原票、原库、原清单且尚未开放的续办。
     * 数据库与存档均空且没有任何授权文件才是真正的新档。
     */
    State inspect(@Nullable UUID archive, Map<String, Map<String, String>> rows) {
        var start = read(initial);
        var complete = read(bound);
        var schema = rows.getOrDefault(REGISTRY, Map.of()).get(SCHEMA);
        if (start == null && (archive != null || schema != null || complete != null)) {
            throw new IllegalStateException("已有存档世代或数据库绑定却缺少工坊初始化凭据。");
        }
        Initial ticket = start == null ? null : JSON.readValue(start, Initial.class);
        if (ticket != null && !JSON.writeValueAsString(ticket).equals(start)) {
            throw new IllegalStateException("工坊初始化凭据原文已改变。");
        }
        if (schema != null) {
            var baseline = JSON.readValue(schema, WorkshopJournal.Baseline.class);
            if (ticket == null || !baseline.archive().equals(archive)
                    || !baseline.registration().equals(ticket.signature())
                    || !schema.equals(JSON.writeValueAsString(baseline))) {
                throw new IllegalStateException("工坊的唯一本库身份、存档世代或初始化票不符。");
            }
        }
        if (complete != null) {
            if (!complete.equals(schema)) {
                throw new IllegalStateException("已有工坊绑定凭据，数据库缺失或已换库。");
            }
            return new State(ticket, schema, true, false, "", "");
        }
        var original = original(rows);
        var values = new TreeMap<String, Map<String, String>>();
        original.forEach((target, fields) -> values.put(target, new TreeMap<>(fields)));
        String digest = WorkshopEncoding.digest(JSON.writeValueAsString(values));
        boolean legacy = !original.isEmpty();
        if (ticket != null && (!ticket.target().equals(destination) || !ticket.original().equals(digest)
                || ticket.legacy() != legacy)) {
            throw new IllegalStateException("工坊初始化尚未结束，数据库目标或原始清单已改变。");
        }
        return new State(ticket, schema, false, legacy, destination, digest);
    }

    /** 初始写入可能已提交。重试时只剔除本次原子新增的标记，绝不改动原始业务值。 */
    static Map<String, Map<String, String>> original(Map<String, Map<String, String>> rows) {
        if (!rows.getOrDefault(REGISTRY, Map.of()).containsKey(SCHEMA)) {
            return rows;
        }
        var copy = new HashMap<>(rows);
        var registry = new HashMap<>(copy.get(REGISTRY));
        registry.remove(SCHEMA);
        if (registry.isEmpty()) {
            copy.remove(REGISTRY);
        } else {
            copy.put(REGISTRY, Map.copyOf(registry));
        }
        return Map.copyOf(copy);
    }

    /** 只有已核准的离线入口可以首次发票，未完成的原票保持不变。 */
    Initial issue(State state, String approved) throws IOException {
        if (state.bound()) {
            throw new IllegalStateException("工坊已绑定，不能重新签发初始化票。");
        }
        if (state.ticket() != null) {
            return state.ticket();
        }
        Files.createDirectories(directory);
        if (!directory.toRealPath().equals(directory)) {
            throw new IOException("工坊绑定目录被重定向。");
        }
        var id = UUID.randomUUID();
        var ticket = new Initial(2, id, destination, state.original(), approved, state.legacy(),
                Initial.signature(id, destination, state.original(), approved, state.legacy()));
        FoliaStorageRecovery.publishOnce(initial, JSON.writeValueAsBytes(ticket));
        if (!JSON.writeValueAsString(ticket).equals(read(initial))) {
            throw new IOException("工坊初始化票发布后无法复核。");
        }
        return ticket;
    }

    /** 正式凭据直接使用主库已提交的标记原文，严禁以文件反向填充一个空库。 */
    void confirm(State state, @Nullable FoliaStorageService online) {
        if (state.bound()) {
            return;
        }
        String raw = Objects.requireNonNull(state.schema(), "未查到正式工坊数据库绑定。");
        byte[] content = raw.getBytes(StandardCharsets.UTF_8);
        try {
            if (online == null) {
                FoliaStorageRecovery.publishOnce(bound, content);
            } else {
                online.publishOnce(bound, content);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("工坊数据库绑定凭据发布失败。", failure);
        }
        if (!raw.equals(read(bound))) {
            throw new IllegalStateException("工坊数据库绑定凭据复读不一致。");
        }
    }

    private static @Nullable String read(Path path) {
        try {
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !path.toRealPath().equals(path)) {
                throw new IOException("工坊凭据不是原位置的普通文件。");
            }
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException("工坊初始绑定凭据不可读取。", failure);
        }
    }

    /**
     * 当前核对中的不可变绑定状态。未正式绑定时记录连接目标指纹与初始清单摘要。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record State(@Nullable Initial ticket, @Nullable String schema, boolean bound, boolean legacy,
                 String target, String original) {
        boolean fresh() {
            return !bound && !legacy && ticket == null;
        }

        boolean initializing() {
            return !bound && !legacy && ticket != null;
        }
    }

    /**
     * 唯一初始请求，含本库随机身份、核准输入、连接目标指纹和首次清单。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Initial(int version, UUID database, String target, String original, String approved,
                   boolean legacy, String signature) {
        Initial {
            Objects.requireNonNull(database);
            if (version != 2 || !target.matches("[0-9a-f]{64}") || !original.matches("[0-9a-f]{64}")
                    || !approved.matches("[0-9a-f]{64}")
                    || !signature(database, target, original, approved, legacy).equals(signature)) {
                throw new IllegalStateException("工坊首次登记凭据已损坏。");
            }
        }

        private static String signature(UUID database, String target, String original, String approved,
                                        boolean legacy) {
            return WorkshopEncoding.digest(JSON.writeValueAsString(new Object[]{
                    2, database, target, original, approved, legacy}));
        }
    }
}
