package org.zexnocs.teaneko.view;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.zexnocs.teaneko.view.IRecipePacket.*;

/**
 * 公开配方的双向帧与整批校验。内容摘要只用于版本比对和分片完整性，访问资格由服务端逐连接决定。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
public final class RecipeCatalogCodec {
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");

    private RecipeCatalogCodec() {
    }

    /**
     * 只缓存一次编码的公开内容，分片头在实际发送时绑定到当前连接。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    public static final class Prepared {
        private final String revision;
        private final byte[] content;

        private Prepared(String revision, byte[] content) {
            this.revision = revision;
            this.content = content;
        }

        /** @return 完整目录的 SHA-256 小写十六进制 */
        public String revision() {
            return revision;
        }

        /** @return 发送本目录所需的完整片数 */
        public int pageCount() {
            return Math.ceilDiv(content.length, PAGE_BYTES);
        }

        /**
         * @param nonce 本次订阅号
         * @param epoch 同一响应共用的正代次
         * @param index 从零开始的分片下标
         * @return 不共享原目录存储的独立分片
         */
        public Page page(UUID nonce, long epoch, int index) {
            if (index < 0 || index >= pageCount()) {
                throw new IllegalArgumentException("配方分片下标越界。");
            }
            int start = index * PAGE_BYTES;
            return new Page(nonce, epoch, revision, index, pageCount(),
                    Arrays.copyOfRange(content, start, Math.min(start + PAGE_BYTES, content.length)));
        }
    }

    /**
     * @param catalog 已从游戏对象提取的公开说明
     * @return 可供所有获准连接复用的只读快照
     * @throws IllegalArgumentException 目录字段不合法或容量超限
     */
    public static Prepared prepare(RecipeCatalog catalog) {
        byte[] bytes = RecipeCatalogData.encode(catalog);
        return new Prepared(digest(bytes), bytes);
    }

    /**
     * @param pages 同一响应的所有分片，允许乱序
     * @return 经逐片校验、摘要核对与结构校验的目录
     * @throws IllegalArgumentException 分片重复、缺失、混批或目录损坏
     */
    public static RecipeCatalog assemble(Collection<Page> pages) {
        if (pages.isEmpty() || pages.size() > MAX_PAGES) {
            throw new IllegalArgumentException("配方目录分片数量无效。");
        }
        var first = pages.iterator().next();
        var chunks = new byte[pages.size()][];
        int length = 0;
        for (var page : pages) {
            if (page.epoch() <= 0 || page.epoch() != first.epoch() || !page.nonce().equals(first.nonce())
                    || !page.revision().equals(first.revision()) || page.total() != chunks.length) {
                throw new IllegalArgumentException("配方目录分片不属于同一批次。");
            }
            var bytes = page.payload();
            checkPage(page.index(), page.total(), bytes.length);
            if (chunks[page.index()] != null) {
                throw new IllegalArgumentException("配方目录包含重复分片。");
            }
            chunks[page.index()] = bytes;
            length += bytes.length;
        }
        var content = ByteBuffer.allocate(length);
        for (var chunk : chunks) {
            if (chunk == null) {
                throw new IllegalArgumentException("配方目录缺少分片。");
            }
            content.put(chunk);
        }
        if (!digest(content.array()).equals(first.revision())) {
            throw new IllegalArgumentException("配方目录摘要不符。");
        }
        return RecipeCatalogData.decode(content.flip());
    }

    /**
     * @param packet 当前方向的一条合法请求或响应
     * @return 不含外层通道长度的精确帧
     * @throws IllegalArgumentException 代次、摘要或分片范围错误
     */
    public static byte[] encode(IRecipePacket packet) {
        var out = ByteBuffer.allocate(packet instanceof Page ? MAX_BYTES : MAX_REQUEST);
        out.put((byte) VERSION);
        byte type = switch (packet) {
            case Hello ignored -> 1;
            case Page ignored -> 2;
            case Renew ignored -> 3;
            case Clear ignored -> 4;
        };
        out.put(type).putLong(packet.nonce().getMostSignificantBits())
                .putLong(packet.nonce().getLeastSignificantBits());
        switch (packet) {
            case Hello hello -> {
                if (!hello.knownRevision().isEmpty()) {
                    revision(out, hello.knownRevision());
                }
            }
            case Page page -> {
                var bytes = page.payload();
                checkPage(page.index(), page.total(), bytes.length);
                revision(out.putLong(epoch(page.epoch())), page.revision());
                out.put((byte) page.index()).put((byte) page.total()).put(bytes);
            }
            case Renew renew -> revision(out.putLong(epoch(renew.epoch())), renew.revision());
            case Clear clear -> out.putLong(epoch(clear.epoch()));
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    /**
     * @param message 客户端原始载荷
     * @return 唯一允许的订阅请求
     * @throws IllegalArgumentException 非法方向、版本或字段长度
     */
    public static Hello decodeClient(byte[] message) {
        return (Hello) decode(message, true);
    }

    /**
     * @param message 服务端原始载荷
     * @return 目录分片、续期或撤销通知
     * @throws IllegalArgumentException 版本、方向、长度、代次或分片非法
     */
    public static IRecipePacket decodeServer(byte[] message) {
        return decode(message, false);
    }

    /** 先拒绝异向包，避免把客户端字节解释为服务端发布的目录。 */
    private static IRecipePacket decode(byte[] message, boolean request) {
        if (message.length < 18 || message.length > (request ? MAX_REQUEST : MAX_BYTES)
                || message[0] != VERSION || (request ? message[1] != 1 : message[1] < 2 || message[1] > 4)) {
            throw new IllegalArgumentException("配方消息方向、版本或长度不正确。");
        }
        var in = ByteBuffer.wrap(message).position(2);
        var nonce = new UUID(in.getLong(), in.getLong());
        try {
            IRecipePacket result;
            if (request) {
                result = new Hello(nonce, in.hasRemaining() ? revision(in) : "");
            } else {
                long epoch = epoch(in.getLong());
                result = switch (message[1]) {
                    case 2 -> {
                        String revision = revision(in);
                        int index = Byte.toUnsignedInt(in.get());
                        int total = Byte.toUnsignedInt(in.get());
                        checkPage(index, total, in.remaining());
                        var payload = new byte[in.remaining()];
                        in.get(payload);
                        yield new Page(nonce, epoch, revision, index, total, payload);
                    }
                    case 3 -> new Renew(nonce, epoch, revision(in));
                    default -> new Clear(nonce, epoch);
                };
            }
            if (in.hasRemaining()) {
                throw new IllegalArgumentException("配方消息含多余字节。");
            }
            return result;
        } catch (BufferUnderflowException truncated) {
            throw new IllegalArgumentException("配方消息不完整。", truncated);
        }
    }

    private static long epoch(long epoch) {
        if (epoch < 1) {
            throw new IllegalArgumentException("目录响应代次必须为正数。");
        }
        return epoch;
    }

    private static void checkPage(int index, int total, int size) {
        if (total < 1 || total > MAX_PAGES || index < 0 || index >= total || size <= 0 || size > PAGE_BYTES
                || index + 1 < total && size != PAGE_BYTES) {
            throw new IllegalArgumentException("配方分片下标、总数或长度不正确。");
        }
    }

    private static void revision(ByteBuffer out, String revision) {
        if (!REVISION.matcher(revision).matches()) {
            throw new IllegalArgumentException("目录修订必须为小写十六进制 SHA-256。");
        }
        out.put(HexFormat.of().parseHex(revision));
    }

    private static String revision(ByteBuffer in) {
        var bytes = new byte[32];
        in.get(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static String digest(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("当前环境缺少 SHA-256。", unavailable);
        }
    }
}
