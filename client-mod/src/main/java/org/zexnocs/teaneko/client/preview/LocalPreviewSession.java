package org.zexnocs.teaneko.client.preview;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.Hello;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.Ready;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.Revoke;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.Rules;

import java.util.UUID;

/**
 * 单次预览开关对应的协商。仅对当前随机数下的规则应答，服务端撤下旧输出并回显后才能绘制。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class LocalPreviewSession {
    final Hello hello;
    private @Nullable UUID grant;
    private @Nullable LocalPlacement placement;
    private int waiting;

    LocalPreviewSession(boolean enabled) {
        hello = new Hello(UUID.randomUUID(), enabled);
    }

    /** 旧代次、已撤销的回显及其他连接的规则不能重新开启预览。 */
    @Nullable ILocalPreviewPacket receive(ILocalPreviewPacket packet) {
        if (!hello.enabled()) {
            return null;
        }
        switch (packet) {
            case Rules rules -> {
                if (!hello.nonce().equals(rules.nonce()) || rules.grant().equals(grant)) {
                    return null;
                }
                grant = rules.grant();
                placement = new LocalPlacement(rules);
                waiting = 100;
                return new Ready(grant);
            }
            case Ready ready -> {
                if (ready.grant().equals(grant)) {
                    waiting = 0;
                }
            }
            case Revoke revoke -> {
                if (revoke.grant().equals(grant)) {
                    placement = null;
                    waiting = 0;
                }
            }
            case Hello _ -> throw new IllegalArgumentException("预览通道收到方向错误的协商请求。");
        }
        return null;
    }

    /** 以客户端刻约束等待时间，不因着色器编译等同步暂停提前放弃。 */
    @Nullable Revoke tick() {
        return waiting > 0 && --waiting == 0 ? revoke() : null;
    }

    /** 已经发送过就绪时必须通知服务端恢复该连接的降级路径。 */
    @Nullable Revoke revoke() {
        waiting = 0;
        placement = null;
        return grant == null ? null : new Revoke(grant);
    }

    /** @return 仅双方已确认时返回当前本地规则 */
    @Nullable LocalPlacement active() {
        return waiting == 0 ? placement : null;
    }
}
