package org.zexnocs.teaneko.view;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 本地预览的独立连接协商。双方只交换能力、规则和代次，不传递坐标或放置指令。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public sealed interface ILocalPreviewPacket {
    String CHANNEL = "teaneko:preview/v2";
    int MAX_BYTES = 32767;

    /**
     * 客户端在本连接发起的协商。主动关闭时更换随机数并请求服务端同时停发粒子。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Hello(UUID nonce, boolean enabled) implements ILocalPreviewPacket {
        public Hello {
            Objects.requireNonNull(nonce, "缺少预览协商标识。");
        }
    }

    /**
     * 准许的插件物品身份和持有时的原版材料。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Item(String key, int version, String material) {
        private static final Pattern KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

        public Item {
            if (version < 1 || key.length() > 256 || material.length() > 256
                    || !KEY.matcher(key).matches() || !KEY.matcher(material).matches()) {
                throw new IllegalArgumentException("预览物品标识、版本或材料无效。");
            }
        }

        void write(DataOutputStream out) throws IOException {
            out.writeUTF(key);
            out.writeInt(version);
            out.writeUTF(material);
        }

        static Item read(DataInputStream in) throws IOException {
            return new Item(in.readUTF(), in.readInt(), in.readUTF());
        }
    }

    /**
     * 一次授予的完整规则。替换规则时保留连接随机数并更换代次。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Rules(UUID nonce, UUID grant, Item tool, int limit, List<Item> allowed) implements ILocalPreviewPacket {
        public Rules {
            Objects.requireNonNull(nonce, "缺少预览协商标识。");
            Objects.requireNonNull(grant, "缺少预览规则代次。");
            Objects.requireNonNull(tool, "缺少预览工具。");
            allowed = List.copyOf(allowed);
            if (limit < 1 || limit > 64) {
                throw new IllegalArgumentException("预览上限必须为 1 至 64 件。");
            }
            var seen = new HashSet<String>();
            seen.add(tool.key);
            for (var item : allowed) {
                if (!seen.add(item.key)) {
                    throw new IllegalArgumentException("预览规则包含重复物品。");
                }
            }
        }
    }

    /**
     * 客户端已能按此代次在本地绘制，服务端回显后才正式接管。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Ready(UUID grant) implements ILocalPreviewPacket {
        public Ready {
            Objects.requireNonNull(grant, "缺少已就绪的预览规则代次。");
        }
    }

    /**
     * 双方均可撤销当前代次。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Revoke(UUID grant) implements ILocalPreviewPacket {
        public Revoke {
            Objects.requireNonNull(grant, "缺少要撤销的预览规则代次。");
        }
    }
}
