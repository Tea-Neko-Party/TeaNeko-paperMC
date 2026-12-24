package org.zexnocs.teaneko.mc.feature.workshop;

import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;

import java.util.Map;

/**
 * 一台机器已经确认的完整状态。保留数据库原文，条件写入时不重新编码旧值。
 *
 * @param ref 放置身份
 * @param revision 业务修订
 * @param fields 按模块键分开的不可变状态
 * @param raw 本次修订对应的持久原文
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record MachineRecord(MachineRef ref, long revision, Map<String, Object> fields, String raw) {
    MachineRecord {
        fields = Map.copyOf(fields);
    }

    /** 未写过的字段才使用初始值，已写入的字段必须按声明类型读取。 */
    <T> T read(String key, Class<T> type, T initial) {
        var value = fields.get(key);
        return value == null ? initial : type.cast(value);
    }
}
