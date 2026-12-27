package org.zexnocs.teaneko.view;

import org.zexnocs.teaneko.view.ILargeMenuPacket.Attach;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Binding;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Browse;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Challenge;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Click;
import org.zexnocs.teaneko.view.ILargeMenuPacket.End;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Frame;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Hello;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Icon;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Offer;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Ready;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Release;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Search;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Seen;

import java.nio.BufferOverflowException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.zexnocs.teaneko.view.ILargeMenuPacket.*;

/**
 * 双端共用的有界菜单报文。版本、方向与长度先验，拒绝非法编码、未知动作或尾随字段。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public final class LargeMenuCodec {
    private static final Pattern KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private LargeMenuCodec() {
    }

    /**
     * @param packet 单条消息，图标超限时应先按帧分片
     * @return 不含外层载荷长度的完整字节
     * @throws IllegalArgumentException 字段无效或超过报文上限
     */
    public static byte[] encode(ILargeMenuPacket packet) {
        var out = ByteBuffer.allocate(packet instanceof Frame ? MAX_BYTES : MAX_REQUEST);
        out.put((byte) VERSION);
        try {
            switch (packet) {
                case Hello(var nonce) -> id(out.put((byte) 1), nonce);
                case Ready(var capability) -> id(out.put((byte) 2), capability);
                case Attach(var capability, var session, long revision, int window) ->
                        binding(out.put((byte) 3), new Binding(capability, session, revision, window));
                case Seen(var binding) -> binding(out.put((byte) 4), binding);
                case Browse(var binding, int offset) -> {
                    binding(out.put((byte) 5), binding);
                    out.putInt(offset(offset));
                }
                case Search(var binding, var query) -> {
                    binding(out.put((byte) 6), binding);
                    text(out, query(query), MAX_QUERY * 4);
                }
                case Click(var binding, int index, boolean right) -> {
                    binding(out.put((byte) 7), binding);
                    out.put((byte) index(index, right)).put(flag(right));
                }
                case Release(var binding) -> binding(out.put((byte) 8), binding);
                case Challenge(var nonce, var capability) -> {
                    id(out.put((byte) 9), nonce);
                    id(out, capability);
                }
                case Offer(var capability, var session, long revision, int slot) -> {
                    stamp(out.put((byte) 10), capability, session, revision);
                    out.put((byte) marker(slot));
                }
                case Frame frame -> frame(out.put((byte) 11), frame);
                case End(var capability, var session, long revision) ->
                        stamp(out.put((byte) 12), capability, session, revision);
            }
        } catch (BufferOverflowException failure) {
            throw new IllegalArgumentException("菜单消息过长。", failure);
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    /**
     * @param bytes 客户端提交的请求
     * @return 经校验的客户端消息
     * @throws IllegalArgumentException 方向、字段或长度不合法
     */
    public static ILargeMenuPacket decodeClient(byte[] bytes) {
        return decode(bytes, true);
    }

    /**
     * @param bytes 服务端发送的响应
     * @return 经校验的服务端消息
     * @throws IllegalArgumentException 方向、字段或长度不合法
     */
    public static ILargeMenuPacket decodeServer(byte[] bytes) {
        return decode(bytes, false);
    }

    private static ILargeMenuPacket decode(byte[] bytes, boolean request) {
        if (bytes.length < 2 || bytes.length > (request ? MAX_REQUEST : MAX_BYTES)
                || bytes[0] != VERSION || request != (bytes[1] <= 8)) {
            throw new IllegalArgumentException("菜单协议版本、长度或方向无效。");
        }
        var in = ByteBuffer.wrap(bytes).position(2);
        try {
            ILargeMenuPacket packet = switch (bytes[1]) {
                case 1 -> new Hello(id(in));
                case 2 -> new Ready(id(in));
                case 3 -> new Attach(id(in), id(in), revision(in.getLong()), window(in.getInt()));
                case 4 -> new Seen(binding(in));
                case 5 -> new Browse(binding(in), offset(in.getInt()));
                case 6 -> new Search(binding(in), query(text(in, MAX_QUERY * 4)));
                case 7 -> {
                    var binding = binding(in);
                    int index = in.get();
                    boolean right = flag(in);
                    yield new Click(binding, index(index, right), right);
                }
                case 8 -> new Release(binding(in));
                case 9 -> new Challenge(id(in), id(in));
                case 10 -> new Offer(id(in), id(in), revision(in.getLong()), marker(in.get()));
                case 11 -> frame(in);
                case 12 -> new End(id(in), id(in), revision(in.getLong()));
                default -> throw new IllegalArgumentException("未知菜单消息。");
            };
            if (in.hasRemaining()) {
                throw new IllegalArgumentException("菜单消息包含多余字节。");
            }
            return packet;
        } catch (BufferUnderflowException | CharacterCodingException failure) {
            throw new IllegalArgumentException("菜单消息截断或文本编码无效。", failure);
        }
    }

    private static void frame(ByteBuffer out, Frame frame) {
        checkFrame(frame);
        binding(out, frame.binding());
        text(out, frame.title(), MAX_TEXT_BYTES);
        out.put(flag(frame.searchable()));
        text(out, query(frame.query()), MAX_QUERY * 4);
        out.put(flag(frame.back())).putInt(frame.total()).putInt(frame.offset())
                .put((byte) frame.start()).put((byte) frame.icons().size());
        for (var icon : frame.icons()) {
            checkIcon(icon);
            text(out, icon.material(), MAX_KEY_BYTES);
            text(out, icon.model(), MAX_KEY_BYTES);
            out.put((byte) icon.count());
            text(out, icon.name(), MAX_TEXT_BYTES);
            out.put((byte) icon.lore().size());
            for (var line : icon.lore()) {
                text(out, line, MAX_TEXT_BYTES);
            }
            out.put(flag(icon.active()));
        }
    }

    private static Frame frame(ByteBuffer in) throws CharacterCodingException {
        var binding = binding(in);
        String title = text(in, MAX_TEXT_BYTES);
        boolean searchable = flag(in);
        String query = query(text(in, MAX_QUERY * 4));
        boolean back = flag(in);
        int total = in.getInt();
        int offset = offset(in.getInt());
        int start = in.get();
        int size = Byte.toUnsignedInt(in.get());
        if (size > CAPACITY) {
            throw new IllegalArgumentException("单帧图标数超出上限。");
        }
        List<Icon> icons = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            String material = text(in, MAX_KEY_BYTES);
            String model = text(in, MAX_KEY_BYTES);
            int count = Byte.toUnsignedInt(in.get());
            String name = text(in, MAX_TEXT_BYTES);
            int lines = Byte.toUnsignedInt(in.get());
            if (lines > MAX_LORE) {
                throw new IllegalArgumentException("图标说明过长。");
            }
            List<String> lore = new ArrayList<>(lines);
            for (int line = 0; line < lines; line++) {
                lore.add(text(in, MAX_TEXT_BYTES));
            }
            var icon = new Icon(material, model, count, name, lore, flag(in));
            checkIcon(icon);
            icons.add(icon);
        }
        var frame = new Frame(binding, title, searchable, query, back, total, offset, start, icons);
        checkFrame(frame);
        return frame;
    }

    private static void checkFrame(Frame frame) {
        int total = frame.total();
        int offset = offset(frame.offset());
        if (total < 0 || offset > ILargeMenuPacket.maxOffset(total) || frame.start() < 0
                || frame.icons().size() > Math.min(CAPACITY, total - offset) - frame.start()
                || frame.icons().isEmpty() != (total == 0) || !frame.searchable() && !frame.query().isEmpty()) {
            throw new IllegalArgumentException("菜单分片的窗口、条目或查询超出范围。");
        }
    }

    private static void checkIcon(Icon icon) {
        if (icon.count() < 1 || icon.count() > 99 || icon.lore().size() > MAX_LORE
                || !KEY.matcher(icon.material()).matches()
                || !icon.model().isEmpty() && !KEY.matcher(icon.model()).matches()) {
            throw new IllegalArgumentException("菜单图标标识、数量或说明无效。");
        }
    }

    private static void binding(ByteBuffer out, Binding binding) {
        stamp(out, binding.capability(), binding.session(), binding.revision());
        out.putInt(window(binding.window()));
    }

    private static Binding binding(ByteBuffer in) {
        return new Binding(id(in), id(in), revision(in.getLong()), window(in.getInt()));
    }

    private static void stamp(ByteBuffer out, UUID capability, UUID session, long revision) {
        id(out, capability);
        id(out, session);
        out.putLong(revision(revision));
    }

    private static void id(ByteBuffer out, UUID id) {
        out.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }

    private static UUID id(ByteBuffer in) {
        return new UUID(in.getLong(), in.getLong());
    }

    private static long revision(long revision) {
        if (revision <= 0) {
            throw new IllegalArgumentException("菜单修订必须为正数。");
        }
        return revision;
    }

    private static int window(int window) {
        if (window < 1 || window > Short.MAX_VALUE) {
            throw new IllegalArgumentException("菜单窗口号无效。");
        }
        return window;
    }

    private static int offset(int offset) {
        if (offset < 0 || offset % COLUMNS != 0) {
            throw new IllegalArgumentException("菜单起点必须为整行。");
        }
        return offset;
    }

    private static int marker(int marker) {
        if (marker < 0 || marker >= 54) {
            throw new IllegalArgumentException("导航书不在箱子内。");
        }
        return marker;
    }

    private static int index(int index, boolean right) {
        if (index < -1 || index >= CAPACITY || index == -1 && right) {
            throw new IllegalArgumentException("菜单位置或按键无效。");
        }
        return index;
    }

    private static byte flag(boolean flag) {
        return (byte) (flag ? 1 : 0);
    }

    private static boolean flag(ByteBuffer in) {
        return switch (in.get()) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IllegalArgumentException("菜单开关必须为零或一。");
        };
    }

    private static String query(String query) {
        if (query.codePointCount(0, query.length()) > MAX_QUERY || query.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("菜单查询过长或包含控制字符。");
        }
        return query;
    }

    private static void text(ByteBuffer out, String text, int limit) {
        if (text.length() > limit || !StandardCharsets.UTF_8.newEncoder().canEncode(text)) {
            throw new IllegalArgumentException("菜单文本过长或编码无效。");
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > limit) {
            throw new IllegalArgumentException("菜单文本超出字节上限。");
        }
        out.putShort((short) bytes.length).put(bytes);
    }

    private static String text(ByteBuffer in, int limit) throws CharacterCodingException {
        int length = Short.toUnsignedInt(in.getShort());
        if (length > limit || length > in.remaining()) {
            throw new IllegalArgumentException("菜单文本长度无效。");
        }
        String value = StandardCharsets.UTF_8.newDecoder().decode(in.slice(in.position(), length)).toString();
        in.position(in.position() + length);
        return value;
    }
}
