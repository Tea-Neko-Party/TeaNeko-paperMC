package org.zexnocs.teaneko.view;

import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Registered;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Vanilla;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem;
import org.zexnocs.teaneko.view.RecipeCatalog.Input;
import org.zexnocs.teaneko.view.RecipeCatalog.Output;
import org.zexnocs.teaneko.view.RecipeCatalog.Rule;
import org.zexnocs.teaneko.view.RecipeCatalog.Station;

import java.nio.BufferOverflowException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 第一版目录正文。每个输入单独编码，不把重复用料合并为一个格子，也不在协议中执行材料谓词。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class RecipeCatalogData {
    private static final Pattern KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Station[] STATIONS = Station.values();
    private static final int MAX_ITEMS = 8_192;
    private static final int MAX_RULES = 8_192;
    private static final int MAX_SLOTS = 256;
    private static final int MAX_CHOICES = 512;
    private static final int MAX_REFERENCES = 131_072;
    private static final int KEY_BYTES = 256;
    private static final int NAME_BYTES = 512;

    private RecipeCatalogData() {
    }

    /** 在进入缓存前拒绝任一不合法、不能完整编码的发布，防止部分连接只收到半份。 */
    static byte[] encode(RecipeCatalog catalog) {
        validate(catalog);
        var out = ByteBuffer.allocate(IRecipePacket.PAGE_BYTES * IRecipePacket.MAX_PAGES);
        try {
            out.put((byte) IRecipePacket.VERSION).putShort((short) catalog.items().size());
            for (var item : catalog.items()) {
                out.put((byte) (item instanceof Registered ? 1 : 0));
                text(out, item.material(), KEY_BYTES);
                if (item instanceof Registered registered) {
                    text(out, registered.key(), KEY_BYTES);
                    out.putInt(registered.definitionVersion());
                    text(out, registered.name(), NAME_BYTES);
                    text(out, registered.model(), KEY_BYTES);
                    text(out, registered.fallback(), KEY_BYTES);
                }
            }
            out.putShort((short) catalog.rules().size());
            for (var rule : catalog.rules()) {
                text(out, rule.id(), KEY_BYTES);
                out.put((byte) rule.station().ordinal());
                text(out, rule.scope(), KEY_BYTES);
                out.put((byte) (rule.requiresWorkbench() ? 1 : 0));
                out.putInt(rule.ticks()).putFloat(rule.experience());
                out.put((byte) rule.shape().size());
                for (var row : rule.shape()) {
                    text(out, row, 12);
                }
                out.putShort((short) rule.inputs().size());
                for (var input : rule.inputs()) {
                    out.putInt(input.amount()).put((byte) (input.consumed() ? 1 : 0));
                    out.putShort((short) input.alternatives().size());
                    for (int alternative : input.alternatives()) {
                        out.putShort((short) alternative);
                    }
                }
                out.putShort((short) rule.outputs().size());
                for (var output : rule.outputs()) {
                    out.putShort((short) output.item()).putInt(output.amount());
                }
            }
            return Arrays.copyOf(out.array(), out.position());
        } catch (BufferOverflowException | CharacterCodingException invalid) {
            throw new IllegalArgumentException("配方目录过大或包含无效文字。", invalid);
        }
    }

    /** 网络输入在分配容器前限制规模。物品唯一性、配方顺序与引用关系与发送端共用同一份检查。 */
    static RecipeCatalog decode(ByteBuffer in) {
        try {
            if (in.get() != IRecipePacket.VERSION) {
                throw new IllegalArgumentException("不支持的配方目录版本。");
            }
            int count = size(in, MAX_ITEMS);
            var items = new ArrayList<IItem>(count);
            for (int i = 0; i < count; i++) {
                boolean registered = flag(in);
                String material = text(in, KEY_BYTES);
                items.add(registered ? new Registered(text(in, KEY_BYTES), in.getInt(), material,
                        text(in, NAME_BYTES), text(in, KEY_BYTES), text(in, KEY_BYTES)) : new Vanilla(material));
            }
            int total = size(in, MAX_RULES);
            var rules = new ArrayList<Rule>(total);
            int references = 0;
            for (int i = 0; i < total; i++) {
                String id = text(in, KEY_BYTES);
                int station = Byte.toUnsignedInt(in.get());
                if (station >= STATIONS.length) {
                    throw new IllegalArgumentException("未知配方站点。");
                }
                String scope = text(in, KEY_BYTES);
                boolean workbench = flag(in);
                int ticks = in.getInt();
                float experience = in.getFloat();
                int height = Byte.toUnsignedInt(in.get());
                if (height > 3) {
                    throw new IllegalArgumentException("配方图案超过三行。");
                }
                var shape = new ArrayList<String>(height);
                for (int row = 0; row < height; row++) {
                    shape.add(text(in, 12));
                }
                int slots = size(in, MAX_SLOTS);
                var inputs = new ArrayList<Input>(slots);
                for (int slot = 0; slot < slots; slot++) {
                    int amount = in.getInt();
                    boolean consumed = flag(in);
                    int length = size(in, Math.min(MAX_CHOICES, MAX_REFERENCES - references));
                    if (length == 0) {
                        throw new IllegalArgumentException("配方原料缺少候选或占位。");
                    }
                    references += length;
                    var alternatives = new ArrayList<Integer>(length);
                    for (int index = 0; index < length; index++) {
                        alternatives.add((int) in.getShort());
                    }
                    inputs.add(new Input(amount, consumed, alternatives));
                }
                int products = size(in, Math.min(MAX_SLOTS, MAX_REFERENCES - references));
                references += products;
                var outputs = new ArrayList<Output>(products);
                for (int product = 0; product < products; product++) {
                    outputs.add(new Output(in.getShort(), in.getInt()));
                }
                rules.add(new Rule(id, STATIONS[station], scope, shape, workbench, inputs, outputs, ticks, experience));
            }
            if (in.hasRemaining()) {
                throw new IllegalArgumentException("配方目录含多余字节。");
            }
            var catalog = new RecipeCatalog(items, rules);
            validate(catalog);
            return catalog;
        } catch (BufferUnderflowException | CharacterCodingException invalid) {
            throw new IllegalArgumentException("配方目录不完整或文字编码无效。", invalid);
        }
    }

    /** 不同物品可能共用原版载体。登记物品与原版物品分别按各自的键判重。 */
    private static void validate(RecipeCatalog catalog) {
        int count = catalog.items().size();
        if (count > MAX_ITEMS || catalog.rules().size() > MAX_RULES) {
            throw new IllegalArgumentException("配方或物品条目过多。");
        }
        Set<String> registered = new HashSet<>();
        Set<String> vanilla = new HashSet<>();
        for (var item : catalog.items()) {
            key(item.material());
            if (item instanceof Registered custom) {
                key(custom.key());
                if (!registered.add(custom.key()) || custom.definitionVersion() < 1 || custom.name().isBlank()
                        || custom.name().codePoints().anyMatch(Character::isISOControl)) {
                    throw new IllegalArgumentException("公开物品重复或版本、名称无效。");
                }
                if (!custom.model().isEmpty()) {
                    key(custom.model());
                }
                if (!custom.fallback().isEmpty()) {
                    key(custom.fallback());
                }
            } else if (!vanilla.add(item.material())) {
                throw new IllegalArgumentException("配方字典包含重复原版物品。");
            }
        }
        int references = 0;
        String previous = "";
        for (var rule : catalog.rules()) {
            key(rule.id());
            if (rule.id().compareTo(previous) <= 0) {
                throw new IllegalArgumentException("配方必须按唯一标识升序排列。");
            }
            previous = rule.id();
            if (!rule.scope().isEmpty()
                    && (rule.station() != Station.PROCESSING || !registered.contains(rule.scope()))) {
                throw new IllegalArgumentException("加工范围没有对应的公开物品。");
            }
            layout(rule);
            for (var input : rule.inputs()) {
                if (input.amount() < 1 || input.alternatives().isEmpty() || input.alternatives().size() > MAX_CHOICES
                        || rule.station() != Station.PROCESSING && (input.amount() != 1 || !input.consumed())) {
                    throw new IllegalArgumentException("配方原料数量、备选或消耗标志无效。");
                }
                references += input.alternatives().size();
                for (int index : input.alternatives()) {
                    reference(index, count);
                }
            }
            for (var output : rule.outputs()) {
                reference(output.item(), count);
                if (output.amount() < 1) {
                    throw new IllegalArgumentException("配方产物数量必须为正数。");
                }
            }
            references += rule.outputs().size();
            if (references > MAX_REFERENCES) {
                throw new IllegalArgumentException("配方物品引用数超限。");
            }
        }
    }

    /** 站点决定格数和图案语义，图案中的空格不会产生额外输入。 */
    private static void layout(Rule rule) {
        int slots = rule.inputs().size();
        int products = rule.outputs().size();
        boolean crafting = rule.station() == Station.SHAPED || rule.station() == Station.SHAPELESS;
        boolean cooking = switch (rule.station()) {
            case FURNACE, BLAST_FURNACE, SMOKER, CAMPFIRE -> true;
            default -> false;
        };
        if (cooking ? rule.ticks() < 1 || !Float.isFinite(rule.experience()) || rule.experience() < 0
                : rule.ticks() != 0 || rule.experience() != 0) {
            throw new IllegalArgumentException("配方烧制参数不符合工作站类型。");
        }
        if (rule.requiresWorkbench() && !crafting || rule.station() != Station.SHAPED && !rule.shape().isEmpty()
                || products < 1 || products > (rule.station() == Station.PROCESSING ? MAX_SLOTS : 1)) {
            throw new IllegalArgumentException("配方的工作台限制、图案或产物格数无效。");
        }
        boolean valid = switch (rule.station()) {
            case SHAPED, SHAPELESS -> slots > 0 && slots <= 9;
            case PROCESSING -> slots <= MAX_SLOTS;
            case SMITHING -> slots == 3;
            default -> slots == 1;
        };
        if (!valid) {
            throw new IllegalArgumentException("配方输入格数不符合工作站类型。");
        }
        if (rule.station() == Station.SHAPED) {
            var rows = rule.shape();
            if (rows.isEmpty() || rows.size() > 3 || rows.getFirst().isBlank() || rows.getLast().isBlank()) {
                throw new IllegalArgumentException("有序配方图案行数或边界无效。");
            }
            int width = rows.getFirst().length();
            if (width < 1 || width > 3 || rows.stream().anyMatch(row -> row.length() != width)
                    || rows.stream().allMatch(row -> row.charAt(0) == ' ')
                    || rows.stream().allMatch(row -> row.charAt(width - 1) == ' ')
                    || rows.stream().flatMapToInt(String::chars).filter(symbol -> symbol != ' ').count() != slots) {
                throw new IllegalArgumentException("有序配方图案与原料槽位不符。");
            }
        }
    }

    private static void reference(int index, int count) {
        if (index < RecipeCatalog.UNKNOWN || index >= count) {
            throw new IllegalArgumentException("配方引用了字典外的物品。");
        }
    }

    private static void key(String value) {
        if (value.length() > KEY_BYTES || !KEY.matcher(value).matches()) {
            throw new IllegalArgumentException("配方目录含非法命名空间键。");
        }
    }

    private static boolean flag(ByteBuffer in) {
        return switch (in.get()) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IllegalArgumentException("配方目录布尔值无效。");
        };
    }

    private static int size(ByteBuffer in, int limit) {
        int count = Short.toUnsignedInt(in.getShort());
        if (count > limit) {
            throw new IllegalArgumentException("配方目录字段长度超限。");
        }
        return count;
    }

    private static void text(ByteBuffer out, String value, int limit) throws CharacterCodingException {
        if (value.length() > limit) {
            throw new IllegalArgumentException("配方文字过长。");
        }
        var bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value));
        if (bytes.remaining() > limit) {
            throw new IllegalArgumentException("配方文字编码后过长。");
        }
        out.putShort((short) bytes.remaining()).put(bytes);
    }

    private static String text(ByteBuffer in, int limit) throws CharacterCodingException {
        int length = size(in, limit);
        if (length > in.remaining()) {
            throw new IllegalArgumentException("配方文字不完整。");
        }
        var text = StandardCharsets.UTF_8.newDecoder().decode(in.slice(in.position(), length)).toString();
        in.position(in.position() + length);
        return text;
    }
}
