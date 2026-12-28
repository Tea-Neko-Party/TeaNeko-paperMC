package org.zexnocs.teaneko.view;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 独立的单向方块预览。每帧完整替换上一帧，空场景撤销当前虚影。
 * 坐标和状态均为值快照，方块使用跨版本的注册名及属性，不能用作放置请求。
 *
 * @param sequence 服务端递增序号，同一连接只接受更新的帧
 * @param scene 当前玩家可见的一批目标，空值表示撤销
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
public record BlockPreviewFrame(long sequence, Optional<Scene> scene) {
    public static final String CHANNEL = "teaneko:preview/v1";
    // 一次操作可同时改变两格，例如一扇门。这里限制物理位置数，不限制调用方的消耗规则。
    public static final int MAX_TARGETS = 128;
    // 旧客户端短暂移开准星后需要下一次完整帧。缩短服务端续期间隔，保持 v1 原有的失联期限。
    public static final int HEARTBEAT_TICKS = 4;
    public static final int LIFETIME_TICKS = 30;
    private static final int KEY_LENGTH = 256;
    private static final int STATE_LENGTH = 384;
    // 最长帧含三个资源键、锚点及每个位置互不相同的状态，低于插件消息的长度上限。
    public static final int MAX_BYTES = 32 + 3 * KEY_LENGTH + MAX_TARGETS * (15 + STATE_LENGTH);
    private static final String KEY_PATTERN = "[a-z0-9_.-]+:[a-z0-9_./-]+";

    public BlockPreviewFrame {
        if (sequence <= 0) {
            throw new IllegalArgumentException("方块预览序号必须为正数。");
        }
        Objects.requireNonNull(scene, "方块预览缺少场景或撤销标记。");
    }

    /**
     * 一个世界内的绝对方块位置。限制在原版方块坐标可表示的范围内。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    public record Position(int x, int y, int z) {
        public Position {
            if (x < -30_000_000 || x >= 30_000_000 || z < -30_000_000 || z >= 30_000_000 || y < -2048 || y > 2047) {
                throw new IllegalArgumentException("方块预览坐标超出原版范围。");
            }
        }

        private void write(DataOutputStream out) throws IOException {
            out.writeInt(x);
            out.writeInt(y);
            out.writeInt(z);
        }

        private static Position read(DataInputStream in) throws IOException {
            return new Position(in.readInt(), in.readInt(), in.readInt());
        }
    }

    /**
     * 拟放位置与该位置实际拟用的方块状态，不含方块实体数据。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    public record Cell(Position pos, String state) {
        private static final Pattern STATE = Pattern.compile(
                KEY_PATTERN + "(?:\\[[a-z0-9_]+=[a-z0-9_-]+(?:,[a-z0-9_]+=[a-z0-9_-]+)*])?");

        public Cell {
            Objects.requireNonNull(pos, "方块预览缺少目标坐标。");
            if (state.length() > STATE_LENGTH || !STATE.matcher(state).matches()) {
                throw new IllegalArgumentException("方块预览状态无效。");
            }
        }
    }

    /**
     * 同一瞄准目标和双手约束下的有序位置表。换手、换槽或数量变化后不能继续显示旧计划。
     *
     * @param world 当前维度的注册名
     * @param anchor 准星所指实物
     * @param face 原版六面名称
     * @param tool 主手插件物品标识
     * @param slot 主手快捷栏槽位
     * @param count 主手数量
     * @param item 副手原版物品标识
     * @param amount 副手数量
     * @param targets 有序目标格，坐标不能重复
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    public record Scene(String world, Position anchor, String face, String tool, int slot, int count,
                        String item, int amount, List<Cell> targets) {
        private static final List<String> FACES = List.of("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST");
        private static final Pattern KEY = Pattern.compile(KEY_PATTERN);

        public Scene {
            Objects.requireNonNull(anchor, "方块预览缺少锚点。");
            for (String id : List.of(world, tool, item)) {
                if (id.length() > KEY_LENGTH || !KEY.matcher(id).matches()) {
                    throw new IllegalArgumentException("方块预览资源标识无效。");
                }
            }
            if (!FACES.contains(face) || slot < 0 || slot > 8 || count < 1 || count > 255 || amount < 1 || amount > 255) {
                throw new IllegalArgumentException("方块预览命中面或手持条件无效。");
            }
            if (targets.isEmpty() || targets.size() > MAX_TARGETS) {
                throw new IllegalArgumentException("方块预览目标数量无效。");
            }
            targets = List.copyOf(targets);
            var positions = HashSet.<Position>newHashSet(targets.size());
            for (var target : targets) {
                if (!positions.add(target.pos())) {
                    throw new IllegalArgumentException("同一格不能重复提交预览。");
                }
            }
        }
    }

    /**
     * 按目标顺序建立本帧状态表。首次出现的状态随序号写入，重复格只发送状态序号。
     *
     * @return 不含通道名的插件消息体
     */
    public byte[] encode() {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeLong(sequence);
            var value = scene.orElse(null);
            if (value == null) {
                out.writeByte(0);
            } else {
                out.writeByte(value.targets.size());
                out.writeUTF(value.world);
                value.anchor.write(out);
                out.writeByte(Scene.FACES.indexOf(value.face));
                out.writeUTF(value.tool);
                out.writeByte(value.slot);
                out.writeByte(value.count);
                out.writeUTF(value.item);
                out.writeByte(value.amount);
                var states = new HashMap<String, Integer>();
                for (var cell : value.targets) {
                    cell.pos.write(out);
                    var index = states.putIfAbsent(cell.state, states.size());
                    if (index == null) {
                        out.writeByte(states.size() - 1);
                        out.writeUTF(cell.state);
                    } else {
                        out.writeByte(index);
                    }
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("无法写入方块预览。", failure);
        }
        return bytes.toByteArray();
    }

    /**
     * @param bytes 收到的整条消息
     * @return 已校验的独立快照
     * @throws IllegalArgumentException 消息截断、含无效字段、越界引用或多余字节
     */
    public static BlockPreviewFrame decode(byte[] bytes) {
        if (bytes.length < 9 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("方块预览消息长度无效。");
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            long sequence = in.readLong();
            int size = in.readUnsignedByte();
            if (size > MAX_TARGETS) {
                throw new IllegalArgumentException("方块预览目标数量超限。");
            }
            Optional<Scene> scene = Optional.empty();
            if (size != 0) {
                String world = in.readUTF();
                var anchor = Position.read(in);
                int face = in.readUnsignedByte();
                String tool = in.readUTF();
                int slot = in.readUnsignedByte();
                int count = in.readUnsignedByte();
                String item = in.readUTF();
                int amount = in.readUnsignedByte();
                var targets = new ArrayList<Cell>(size);
                var states = new ArrayList<String>();
                for (int i = 0; i < size; i++) {
                    var pos = Position.read(in);
                    int index = in.readUnsignedByte();
                    if (index == states.size()) {
                        states.add(in.readUTF());
                    }
                    targets.add(new Cell(pos, states.get(index)));
                }
                scene = Optional.of(new Scene(world, anchor, Scene.FACES.get(face), tool, slot, count, item, amount, targets));
            }
            if (in.read() != -1) {
                throw new IllegalArgumentException("方块预览消息未完整消费。");
            }
            return new BlockPreviewFrame(sequence, scene);
        } catch (IOException | IndexOutOfBoundsException failure) {
            throw new IllegalArgumentException("方块预览消息截断或引用越界。", failure);
        }
    }
}
