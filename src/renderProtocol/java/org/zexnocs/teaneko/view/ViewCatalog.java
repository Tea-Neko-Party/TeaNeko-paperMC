package org.zexnocs.teaneko.view;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 世界外观目录。两端只共享普通数据，不包含物品短码、玩法实现或原版组合网格尺寸。
 * 同一份目录的下标用于本次连接的传输，资源重载后必须重新核对摘要。
 *
 * @param format 目录格式版本
 * @param models 本次构建实际允许的外观组合
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
public record ViewCatalog(int format, List<Model> models) {
    public static final int FORMAT = 2;
    public static final String RESOURCE = "teaneko:render/catalog.json";
    public static final String FILE = "assets/teaneko/render/catalog.json";
    public static final String ITEM = "teaneko:item";

    /** @throws IllegalArgumentException 不支持的版本、重复标识或超过单个目录的索引范围 */
    public ViewCatalog {
        if (format != FORMAT || models.size() > 65_535) {
            throw new IllegalArgumentException("不支持的外观目录版本或条目数。");
        }
        models = List.copyOf(models);
        var keys = new HashSet<Key>();
        for (var model : models) {
            if (!keys.add(model.key())) {
                throw new IllegalArgumentException("外观目录重复：" + model.key());
            }
        }
    }

    /** @return 资源管理器实际读取的目录摘要，不能替代服务端的资源包校验 */
    public static String digest(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 Java 缺少 SHA-256。", e);
        }
    }

    /**
     * 稳定外观键，静态模型没有阶段。边框值为四边掩码或单独的对角变体。
     *
     * @param form 带命名空间的形态键
     * @param stage 从零开始的阶段，静态模型为 −1
     * @param detail 是否为上层
     * @param rotation 绕 Y 轴左转的四分之一圈数
     * @param links 邻接变体，零为孤立外观
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    public record Key(String form, int stage, boolean detail, int rotation, int links) {
        private static final Pattern KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_.-]+(?:/[a-z0-9_.-]+)*");

        public Key {
            validate(form);
            if (stage < -1 || !detail && stage >= 0 || rotation < 0 || rotation > 3
                    || links < 0 || links > 16 || detail && links != 0) {
                throw new IllegalArgumentException("外观阶段、方向或边框无效：" + form);
            }
        }

        private static void validate(String key) {
            if (key.length() > 512 || !KEY.matcher(key).matches() || key.contains("..")) {
                throw new IllegalArgumentException("无效的外观目录标识：" + key);
            }
        }
    }

    /**
     * 普通模型保留既有选取语义。装饰中件及同一实例的两个附属件只参与绘制。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    public enum Role {
        NORMAL, DECORATION, EXTRA_A, EXTRA_B
    }

    /**
     * 一个可绘制的外观，资源由同一份资源包提供。
     *
     * @param key 稳定键
     * @param asset 对应的单格物品入口
     * @param lift 距方块底面的偏移
     * @param capability 客户端应具备的绘制能力
     * @param role 同格组合时的绘制位置与选取职责
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.4.0
     * @version MC-1.14.0
     */
    public record Model(Key key, String asset, float lift, String capability, Role role) {
        /** 普通底座和上层沿用原有声明。 */
        public Model(Key key, String asset, float lift, String capability) {
            this(key, asset, lift, capability, Role.NORMAL);
        }

        public Model {
            Key.validate(asset);
            Key.validate(capability);
            if (key == null || !Float.isFinite(lift)) {
                throw new IllegalArgumentException("缺少外观键或偏移无效：" + asset);
            }
            if (role == null || role != Role.NORMAL && !key.detail()) {
                throw new IllegalArgumentException("外观角色缺失或装饰件位于底层：" + asset);
            }
        }
    }
}
