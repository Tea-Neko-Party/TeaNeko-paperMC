package org.zexnocs.teaneko.mc.core.storage;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 在受管数据线程验证 EasyData 主库身份及同步能力，提交后从同一库的新事务逐键复读。
 * 此处仅负责持久核对，业务原号的占用与恢复仍由各自写者负责。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
public class FoliaDataCheckpoint {
    private final DataSource source;
    private final String database;

    /**
     * @param source 本轮 EasyData 使用的数据源
     * @throws IllegalStateException 主库不支持正式持久同步
     */
    public FoliaDataCheckpoint(DataSource source) {
        this.source = source;
        try (var connection = source.getConnection()) {
            database = verifyPrimary(connection, true);
        } catch (SQLException failure) {
            throw new IllegalStateException("业务主库无法持久同步，禁止开放写入。", failure);
        }
    }

    /**
     * 订阅异常时可先独立确认提交可见性。正式核对必须在提交已知后执行同步，再开全新的只读事务。
     * 旧档迁移可能包含大量键，分片限制参数规模，所有片共享同一视图。
     *
     * @param namespace 本次条件写对应的命名空间
     * @param keys 按目标分组的键，包含必须缺席的行
     * @param synchronize 是否执行提交后的持久同步，关闭时所得结果仅用于判断提交是否可见
     * @return 每个目标的实际原文，空缺的键不入表
     */
    public final Map<String, Map<String, String>> readBack(String namespace, Map<String, Set<String>> keys,
                                                           boolean synchronize) {
        try (var connection = source.getConnection()) {
            if (!database.equals(verifyPrimary(connection, synchronize))) {
                throw new IllegalStateException("业务持久核对期间主库目标已变化。");
            }
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try {
                var actual = new HashMap<String, Map<String, String>>();
                for (var entry : keys.entrySet()) {
                    actual.put(entry.getKey(), queryTarget(connection, namespace, entry.getKey(), entry.getValue()));
                }
                connection.commit();
                return actual;
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("业务主库同步或按键复读失败。", failure);
        }
    }

    /** 仅按唯一索引读指定行。MySQL 的排序规则可能忽略大小写，不能把近似命中解释为原键缺席。 */
    private static Map<String, String> queryTarget(Connection connection, String namespace, String target,
                                                    Set<String> keys) throws SQLException {
        var values = new HashMap<String, String>();
        var requested = List.copyOf(keys);
        for (int start = 0; start < requested.size(); start += 256) {
            var part = requested.subList(start, Math.min(start + 256, requested.size()));
            var sql = "SELECT namespace, target, o_key, o_value FROM general_data "
                    + "WHERE namespace=? AND target=? AND o_key IN (?" + ",?".repeat(part.size() - 1) + ")";
            try (var query = connection.prepareStatement(sql)) {
                query.setString(1, namespace);
                query.setString(2, target);
                int index = 3;
                for (var key : part) {
                    query.setString(index++, key);
                }
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        String key = rows.getString(3);
                        String value = rows.getString(4);
                        if (!namespace.equals(rows.getString(1)) || !target.equals(rows.getString(2))
                                || !keys.contains(key) || value == null || values.putIfAbsent(key, value) != null) {
                            throw new IllegalStateException("业务主库复读发现错键、空值或重复行。");
                        }
                    }
                }
            }
        }
        return values;
    }

    /**
     * H2 须停用后台延迟写。否则后台提交已摘走脏页时，CHECKPOINT SYNC 可能先于排队中的写入刷盘。
     * MySQL 只接受单一主库的持久 InnoDB 表，启用二进制日志时还需逐次刷盘。不修改全局参数。
     *
     * @param connection 新借出的空闲连接，不能夹带尚未提交的业务事务
     * @param synchronize 正式同步前必须已确认事务提交，异常时的预读不能充当同步证明
     * @return 文件库实际路径或主库实例与库名，仅供本运行代核对
     * @throws SQLException 数据库无法执行同步或读取必要能力
     */
    private static String verifyPrimary(Connection connection, boolean synchronize) throws SQLException {
        if (connection.isReadOnly()) {
            throw new IllegalStateException("业务主库只读，无法持久同步。");
        }
        if (!connection.getAutoCommit()) {
            // 连接池可配置为手动提交，切换模式前不能隐式提交遗留工作。
            connection.rollback();
            connection.setAutoCommit(true);
        }
        var metadata = connection.getMetaData();
        var url = metadata.getURL();
        try (var statement = connection.createStatement()) {
            if ("H2".equals(metadata.getDatabaseProductName()) && url.startsWith("jdbc:h2:file:")) {
                String path;
                try (var result = statement.executeQuery("""
                        SELECT DATABASE_PATH(), READONLY() FROM INFORMATION_SCHEMA.TABLES
                        WHERE TABLE_SCHEMA=CURRENT_SCHEMA AND UPPER(TABLE_NAME)='GENERAL_DATA'
                          AND STORAGE_TYPE='CACHED'
                        """)) {
                    if (!result.next() || result.getBoolean(2)) {
                        throw new IllegalStateException("业务需要可写的本地 H2 文件库及持久通用表。");
                    }
                    path = result.getString(1);
                    if (path == null || result.next()) {
                        throw new IllegalStateException("业务需要可写的本地 H2 文件库及持久通用表。");
                    }
                }
                // H2 2.4.240 同时列出持久设置和 MVStore 当前值，不能只看首行或假定只有一行。
                try (var result = statement.executeQuery("""
                        SELECT SETTING_VALUE FROM INFORMATION_SCHEMA.SETTINGS
                        WHERE UPPER(SETTING_NAME)='WRITE_DELAY'
                        """)) {
                    if (!result.next()) {
                        throw new IllegalStateException("业务无法核实 H2 的 WRITE_DELAY。");
                    }
                    do {
                        if (!"0".equals(result.getString(1))) {
                            throw new IllegalStateException("业务要求 H2 文件库的 WRITE_DELAY=0，禁止延迟写入。");
                        }
                    } while (result.next());
                }
                if (synchronize) {
                    statement.execute("CHECKPOINT SYNC");
                }
                return path;
            }
            if ("MySQL".equals(metadata.getDatabaseProductName()) && url.matches("jdbc:mysql://[^,/?]+/.*")) {
                try (var result = statement.executeQuery("""
                        SELECT @@GLOBAL.server_uuid, DATABASE() FROM information_schema.tables
                        WHERE table_schema=DATABASE() AND table_name='general_data' AND engine='InnoDB'
                          AND table_type='BASE TABLE' AND @@GLOBAL.read_only=0
                          AND @@GLOBAL.innodb_flush_log_at_trx_commit=1
                          AND (@@GLOBAL.log_bin=0 OR @@GLOBAL.sync_binlog=1)
                        """)) {
                    if (!result.next()) {
                        throw new IllegalStateException("业务主库需使用可写 InnoDB 持久表并开启逐次日志同步。");
                    }
                    return Objects.requireNonNull(result.getString(1)) + "/" + result.getString(2);
                }
            }
        }
        throw new IllegalStateException("业务持久同步仅支持本地 H2 文件库及单主 MySQL。");
    }
}
