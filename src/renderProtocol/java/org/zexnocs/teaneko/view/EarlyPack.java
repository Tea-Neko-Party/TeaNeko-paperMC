package org.zexnocs.teaneko.view;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 配置期询问与本连接的资源状态。服务端只发送随机询问号，客户端独立提供核验后的完整资源指纹。
 *
 * @param nonce 本次配置的询问号
 * @param revision 询问为 -1，首次答复为 0，之后每次重载变更严格递增
 * @param fingerprint 客户端资源的 SHA-256 小写十六进制，询问或资源不可用时为空串
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record EarlyPack(UUID nonce, long revision, String fingerprint) {
    public static final String CHANNEL = "teaneko:pack";
    private static final int VERSION = 1;
    private static final int HEADER = 2 + 16 + Long.BYTES;
    public static final int MAX_BYTES = HEADER + 32;

    /** @throws IllegalArgumentException 询问携带了指纹，或资源状态格式错误 */
    public EarlyPack {
        Objects.requireNonNull(nonce);
        if (revision < -1 || !fingerprint.isEmpty() && (revision < 0 || !fingerprint.matches("[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("自带资源状态或资源指纹无效。");
        }
    }

    /** @return 不含通道名和长度前缀的消息体 */
    public byte[] encode() {
        return ByteBuffer.allocate(fingerprint.isEmpty() ? HEADER : MAX_BYTES)
                .put((byte) VERSION).put((byte) IViewPacket.VERSION)
                .putLong(nonce.getMostSignificantBits()).putLong(nonce.getLeastSignificantBits())
                .putLong(revision).put(HexFormat.of().parseHex(fingerprint)).array();
    }

    /**
     * @param data 配置或游玩阶段的完整消息体
     * @return 长度、握手版本、展示协议或字段不符时忽略整条消息
     */
    public static Optional<EarlyPack> decode(byte[] data) {
        if ((data.length != HEADER && data.length != MAX_BYTES)
                || data[0] != VERSION || data[1] != IViewPacket.VERSION) {
            return Optional.empty();
        }
        var buffer = ByteBuffer.wrap(data).position(2);
        var nonce = new UUID(buffer.getLong(), buffer.getLong());
        long revision = buffer.getLong();
        if (revision < -1 || revision == -1 && data.length != HEADER) {
            return Optional.empty();
        }
        return Optional.of(new EarlyPack(nonce, revision, HexFormat.of().formatHex(data, HEADER, data.length)));
    }
}
