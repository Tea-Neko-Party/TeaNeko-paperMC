package org.zexnocs.teaneko.view;

import org.zexnocs.teaneko.view.ILocalPreviewPacket.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.UUID;

import static org.zexnocs.teaneko.view.ILocalPreviewPacket.MAX_BYTES;

/**
 * 本地预览控制帧的有界编解码器。连接与规则代次由接收端核对。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public final class LocalPreviewCodec {
    private LocalPreviewCodec() {
    }

    /**
     * @param packet 控制帧
     * @return 适用于插件消息通道的完整内容
     * @throws IllegalArgumentException 超过消息上限时抛出
     */
    public static byte[] encode(ILocalPreviewPacket packet) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            switch (packet) {
                case Hello hello -> {
                    out.writeByte(1);
                    writeId(out, hello.nonce());
                    out.writeBoolean(hello.enabled());
                }
                case Rules rules -> {
                    out.writeByte(2);
                    writeId(out, rules.nonce());
                    writeId(out, rules.grant());
                    rules.tool().write(out);
                    out.writeByte(rules.limit());
                    out.writeShort(rules.allowed().size());
                    for (var item : rules.allowed()) {
                        item.write(out);
                        if (bytes.size() > MAX_BYTES) {
                            throw new IllegalArgumentException("预览规则超出通道长度限制。");
                        }
                    }
                }
                case Ready ready -> {
                    out.writeByte(3);
                    writeId(out, ready.grant());
                }
                case Revoke revoke -> {
                    out.writeByte(4);
                    writeId(out, revoke.grant());
                }
            }
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new UncheckedIOException("无法写入预览控制帧。", failure);
        }
    }

    /**
     * @param data 单条控制消息
     * @return 经完整校验的控制帧
     * @throws IllegalArgumentException 帧类型、长度或内容无效时抛出
     */
    public static ILocalPreviewPacket decode(byte[] data) {
        if (data.length > MAX_BYTES) {
            throw new IllegalArgumentException("预览控制帧过长。");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(data))) {
            ILocalPreviewPacket packet = switch (in.readUnsignedByte()) {
                case 1 -> new Hello(readId(in), switch (in.readUnsignedByte()) {
                    case 0 -> false;
                    case 1 -> true;
                    default -> throw new IllegalArgumentException("预览开关值无效。");
                });
                case 2 -> {
                    var nonce = readId(in);
                    var grant = readId(in);
                    var tool = Item.read(in);
                    int limit = in.readUnsignedByte();
                    int count = in.readUnsignedShort();
                    var allowed = new ArrayList<Item>();
                    for (int i = 0; i < count; i++) {
                        allowed.add(Item.read(in));
                    }
                    yield new Rules(nonce, grant, tool, limit, allowed);
                }
                case 3 -> new Ready(readId(in));
                case 4 -> new Revoke(readId(in));
                default -> throw new IllegalArgumentException("未知的预览控制帧。");
            };
            if (in.available() != 0) {
                throw new IllegalArgumentException("预览控制帧存在多余内容。");
            }
            return packet;
        } catch (IOException failure) {
            throw new IllegalArgumentException("预览控制帧不完整或格式错误。", failure);
        }
    }

    private static void writeId(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readId(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }
}
