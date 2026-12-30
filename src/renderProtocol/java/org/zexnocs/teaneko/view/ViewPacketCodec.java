package org.zexnocs.teaneko.view;

import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewPacket.Action;
import org.zexnocs.teaneko.view.IViewPacket.Begin;
import org.zexnocs.teaneko.view.IViewPacket.Forget;
import org.zexnocs.teaneko.view.IViewPacket.Hello;
import org.zexnocs.teaneko.view.IViewPacket.Layer;
import org.zexnocs.teaneko.view.IViewPacket.Repair;
import org.zexnocs.teaneko.view.IViewPacket.Signal;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 两端共用的有界二进制编解码器。消息类型只描述数据和自身约束，不依赖传输实现。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
public final class ViewPacketCodec {
    private ViewPacketCodec() {
    }

    /**
     * 每格的低三位依次表示沿用身份、附带动作、携带附属件。无第三位时同时清空两侧。
     *
     * @param packet 已校验的消息
     * @return 只含本条消息的字段
     */
    public static byte[] encode(IViewPacket packet) {
        int size = packet instanceof Layer layer ? 64 + 58 * layer.changes().size() : 64;
        var out = ByteBuffer.allocate(size);
        out.put((byte) IViewPacket.VERSION).putLong(packet.token());
        switch (packet) {
            case Hello hello -> out.put((byte) 0).put(HexFormat.of().parseHex(hello.digest()));
            case Begin begin -> {
                out.put((byte) 1).putLong(begin.request());
                writeId(out, begin.world());
            }
            case Signal signal -> out.put((byte) 2).put((byte) signal.action().ordinal());
            case Repair repair -> out.put((byte) 3).putInt(repair.x()).putInt(repair.z());
            case Forget forget -> out.put((byte) 4).putLong(forget.sequence()).putInt(forget.x()).putInt(forget.z());
            case Layer layer -> {
                out.put((byte) 5).putLong(layer.sequence()).putInt(layer.x()).putInt(layer.y()).putInt(layer.z());
                out.putLong(layer.previous()).putShort((short) layer.changes().size());
                layer.changes().forEach((index, cell) -> {
                    out.put(index.byteValue());
                    boolean extras = cell.extraA() >= 0 || cell.extraB() >= 0;
                    int flags = (cell instanceof IViewChange.Update ? 1 : 0) | (cell.ticks() == 0 ? 0 : 2)
                            | (extras ? 4 : 0);
                    out.put((byte) flags).putLong(cell.revision()).putShort((short) (cell.base() + 1));
                    out.putShort((short) (cell.detail() + 1));
                    if (extras) {
                        out.putShort((short) (cell.extraA() + 1)).putShort((short) (cell.extraB() + 1));
                    }
                    if (cell.ticks() != 0) {
                        out.putFloat(cell.radians()).putInt(cell.ticks());
                    }
                    if (cell instanceof ViewCell full) {
                        writeId(out, full.instance());
                        if (full.detail() >= 0) {
                            writeId(out, full.part());
                        }
                    }
                });
            }
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    private static void writeId(ByteBuffer out, UUID id) {
        out.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }

    private static UUID readId(ByteBuffer in) {
        return new UUID(in.getLong(), in.getLong());
    }

    /**
     * 在传输边界检查方向、长度、版本和完整性。
     *
     * @param bytes 本条消息
     * @param request 是否为客户端发往服务端
     * @return 已校验且不再持有接收缓冲的消息
     * @throws IllegalArgumentException 版本、方向或字段非法
     */
    public static IViewPacket decode(byte[] bytes, boolean request) {
        if (bytes.length < 10 || bytes.length > (request ? IViewPacket.MAX_REQUEST : IViewPacket.MAX_BYTES) || bytes[0] != IViewPacket.VERSION) {
            throw new IllegalArgumentException("不支持的外观协议版本或长度。");
        }
        var in = ByteBuffer.wrap(bytes).position(1);
        long token = in.getLong();
        int type = in.get();
        if (type != 2 && request != (type == 0 || type == 3)) {
            throw new IllegalArgumentException("外观消息方向无效。");
        }
        try {
            IViewPacket packet = switch (type) {
                case 0 -> {
                    var digest = new byte[32];
                    in.get(digest);
                    yield new Hello(token, HexFormat.of().formatHex(digest));
                }
                case 1 -> new Begin(token, in.getLong(), readId(in));
                case 2 -> {
                    int index = Byte.toUnsignedInt(in.get());
                    var actions = Action.values();
                    if (index >= actions.length || actions[index] != Action.STOP
                            && request != (actions[index] == Action.READY || actions[index] == Action.OUTLINE)) {
                        throw new IllegalArgumentException("外观控制消息无效。");
                    }
                    yield new Signal(token, actions[index]);
                }
                case 3 -> new Repair(token, in.getInt(), in.getInt());
                case 4 -> new Forget(token, in.getLong(), in.getInt(), in.getInt());
                case 5 -> readLayer(token, in);
                default -> throw new IllegalArgumentException("未知外观消息。");
            };
            if (in.hasRemaining()) {
                throw new IllegalArgumentException("外观消息有多余字段。");
            }
            return packet;
        } catch (BufferUnderflowException truncated) {
            throw new IllegalArgumentException("外观消息被截断。", truncated);
        }
    }

    /** 先检查数量上限，拒绝用后一个格子隐式覆盖同包中的前一个。 */
    private static Layer readLayer(long token, ByteBuffer in) {
        long sequence = in.getLong();
        int x = in.getInt();
        int y = in.getInt();
        int z = in.getInt();
        long previous = in.getLong();
        int count = Short.toUnsignedInt(in.getShort());
        if (count > 256) {
            throw new IllegalArgumentException("外观层超出区块边界。");
        }
        var cells = HashMap.<Integer, IViewChange>newHashMap(count);
        for (int i = 0; i < count; i++) {
            int index = Byte.toUnsignedInt(in.get());
            int flags = Byte.toUnsignedInt(in.get());
            if (flags > 7 || cells.containsKey(index)) {
                throw new IllegalArgumentException("区块外观标志无效或位置重复。");
            }
            long revision = in.getLong();
            int base = Short.toUnsignedInt(in.getShort()) - 1;
            int detail = Short.toUnsignedInt(in.getShort()) - 1;
            int extraA = (flags & 4) != 0 ? Short.toUnsignedInt(in.getShort()) - 1 : -1;
            int extraB = (flags & 4) != 0 ? Short.toUnsignedInt(in.getShort()) - 1 : -1;
            boolean moving = (flags & 2) != 0;
            float radians = moving ? in.getFloat() : 0;
            int ticks = moving ? in.getInt() : 0;
            if (moving && ticks == 0) {
                throw new IllegalArgumentException("摆动刻数必须为正数。");
            }
            if ((flags & 1) != 0) {
                cells.put(index, new IViewChange.Update(revision, base, detail, radians, ticks, extraA, extraB));
            } else {
                var instance = readId(in);
                var part = detail < 0 ? instance : readId(in);
                cells.put(index, new ViewCell(instance, revision, base, detail, part, radians, ticks, extraA, extraB));
            }
        }
        return new Layer(token, sequence, x, y, z, previous, cells);
    }
}
