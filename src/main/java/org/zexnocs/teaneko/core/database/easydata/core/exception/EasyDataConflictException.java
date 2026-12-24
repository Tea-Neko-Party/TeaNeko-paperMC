package org.zexnocs.teaneko.core.database.easydata.core.exception;

import java.io.Serial;

/**
 * 条件写入与持久行不符，调用方需重新读取后再作决定。独立类型避免被 JPA 误译为 API 使用错误。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class EasyDataConflictException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    /** 原文可能含业务数据，不将实际值和期望值写进异常。 */
    public EasyDataConflictException() {
        super("条件写入的原始数据已变化，取消本次事务。");
    }
}
