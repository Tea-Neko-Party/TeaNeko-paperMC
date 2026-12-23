package org.zexnocs.teaneko.app.response.exception;

import java.io.Serial;

/**
 * 同一个关联标识已有尚未结束的请求。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public class ResponseEchoDuplicateException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 构造一个新的 ResponseEchoDuplicateException。
     *
     * @param message 异常信息
     */
    public ResponseEchoDuplicateException(String message) {
        super(message);
    }
}
