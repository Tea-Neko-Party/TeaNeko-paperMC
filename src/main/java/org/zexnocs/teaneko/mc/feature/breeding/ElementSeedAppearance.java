package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.view.ViewCatalog.Role;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * 噬元种的外观声明。按本次已结算的六项实存选件，田与整株各保留一个实例身份。
 * 主花、装饰和副花只参与绘制，不产生独立交互目标。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
public final class ElementSeedAppearance {
    private static final NamespacedKey SOIL = Objects.requireNonNull(NamespacedKey.fromString(NekoCrops.FIELD_MODEL));
    private static final List<String> ELEMENTS = List.of("wind", "water", "fire", "earth", "order", "change");

    private ElementSeedAppearance() {
    }

    /**
     * 部件的着色方式。整芯和单侧用同一个元素键，分芯按固定次序落在两侧，掩码从上向下取位。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    public enum Kind {
        FIXED, DIM, COLOR, SPLIT, HALF, BALANCED, SOFT, MASK
    }

    /**
     * 生产与构建共用的静态部件标识。早期生长共用同一套几何，只有盛放区分全部四阶。
     *
     * @param tier 实际使用的轮廓档
     * @param stage 生长阶段
     * @param role 在同一株内的绘制位置
     * @param kind 取件方式
     * @param tone 元素键、三位掩码的十进制值或空串
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    public record Part(int tier, int stage, Role role, Kind kind, String tone) {
        /** @return 同时用作静态物品入口、几何和展示目录的键 */
        public NamespacedKey key() {
            String side = switch (role) {
                case DECORATION -> "c";
                case EXTRA_A -> "l";
                case EXTRA_B -> "r";
                case NORMAL -> throw new IllegalArgumentException("植株部件不能作为独立方块。");
            };
            return new NamespacedKey("teaneko", "crops/element/" + tier + stage + "/" + side + "_"
                    + kind.name().toLowerCase(Locale.ROOT) + (tone.isEmpty() ? "" : "_" + tone));
        }
    }

    /**
     * @return 构建所需的静态部件。按位置分别列举可选件，不展开左右组合或储量比例
     */
    public static List<Part> parts() {
        var parts = new ArrayList<Part>();
        for (int stage = 0; stage < 8; stage++) {
            int shapes = stage < 4 ? 1 : stage < 7 ? 2 : 4;
            for (int tier = 0; tier < shapes; tier++) {
                if (stage < 5) {
                    parts.add(new Part(tier, stage, Role.DECORATION, Kind.FIXED, ""));
                    continue;
                }
                for (var kind : List.of(Kind.DIM, Kind.SPLIT, Kind.BALANCED)) {
                    parts.add(new Part(tier, stage, Role.DECORATION, kind, ""));
                }
                for (var element : ELEMENTS) {
                    parts.add(new Part(tier, stage, Role.DECORATION, Kind.COLOR, element));
                }
                for (var side : List.of(Role.EXTRA_A, Role.EXTRA_B)) {
                    for (var element : ELEMENTS) {
                        // 双强按元素键序分芯，最后一色永不居左，第一色永不居右。
                        if (!element.equals(side == Role.EXTRA_A ? ELEMENTS.getLast() : ELEMENTS.getFirst())) {
                            parts.add(new Part(tier, stage, side, Kind.HALF, element));
                        }
                        if (stage >= 6) {
                            parts.add(new Part(tier, stage, side, Kind.COLOR, element));
                        }
                    }
                    if (stage == 6) {
                        parts.add(new Part(tier, stage, side, Kind.SOFT, ""));
                    } else if (stage == 7) {
                        for (int mask = tier == 0 ? 1 : 0; mask < 8; mask++) {
                            parts.add(new Part(tier, stage, side, Kind.MASK, Integer.toString(mask)));
                        }
                    }
                }
            }
        }
        return List.copyOf(parts);
    }

    /**
     * 只读一次快照。实存相同或只在同一显色区间内变化时，返回等价的完整视图。
     *
     * @param fieldId 原田身份
     * @param plantId 本次植株身份
     * @param tier 种阶，从零至三
     * @param stage 阶段，从零至七
     * @param stored 风、水、火、土、序、变的已结算量，含留存，复合成分由调用方展开一次
     * @return 同一格的田面与整株，不含任何库存数值
     * @throws IllegalArgumentException 种阶、阶段越界，实存缺项或为负数
     */
    public static FoliaBlockView view(UUID fieldId, UUID plantId, int tier, int stage, List<BigDecimal> stored) {
        if (tier < 0 || tier > 3 || stage < 0 || stage > 7) {
            throw new IllegalArgumentException("噬元种种阶应为零至三，外观阶段应为零至七。");
        }
        var values = List.copyOf(stored);
        if (values.size() != ELEMENTS.size() || values.stream().anyMatch(value -> value.signum() < 0)) {
            throw new IllegalArgumentException("显色需要风、水、火、土、序、变六项非负实存。");
        }
        int shape = stage < 4 ? 0 : stage < 7 ? Math.min(tier, 1) : tier;
        var rotation = FoliaViewRotation.NONE;
        var center = new Part(shape, stage, Role.DECORATION, Kind.FIXED, "");
        NamespacedKey left = null;
        NamespacedKey right = null;
        if (stage >= 5) {
            var total = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (total.signum() == 0) {
                center = new Part(shape, stage, Role.DECORATION, Kind.DIM, "");
            } else {
                var peak = values.stream().max(BigDecimal::compareTo).orElseThrow();
                var margin = total.multiply(BigDecimal.valueOf(6));
                int leaders = 0;
                var colors = new ArrayList<Integer>(ELEMENTS.size());
                for (int i = 0; i < values.size(); i++) {
                    var value = values.get(i);
                    if (value.movePointRight(1).compareTo(total) >= 0) {
                        colors.add(i);
                        if (peak.subtract(value).movePointRight(2).compareTo(margin) <= 0) {
                            leaders |= 1 << i;
                        }
                    }
                }
                int count = Integer.bitCount(leaders);
                if (count == 1) {
                    // 稳定排序保留等量时的固定元素次序。
                    colors.sort(Comparator.comparing(values::get, Comparator.reverseOrder()));
                    var primary = ELEMENTS.get(colors.getFirst());
                    center = new Part(shape, stage, Role.DECORATION, Kind.COLOR, primary);
                    if (stage >= 6) {
                        var a = colors.size() > 2 ? ELEMENTS.get(colors.get(1)) : primary;
                        var b = ELEMENTS.get(colors.get(Math.min(2, colors.size() - 1)));
                        left = new Part(shape, stage, Role.EXTRA_A, Kind.COLOR, a).key();
                        right = new Part(shape, stage, Role.EXTRA_B, Kind.COLOR, b).key();
                    }
                } else if (count == 2) {
                    center = new Part(shape, stage, Role.DECORATION, Kind.SPLIT, "");
                    var a = ELEMENTS.get(Integer.numberOfTrailingZeros(leaders));
                    var b = ELEMENTS.get(Integer.SIZE - 1 - Integer.numberOfLeadingZeros(leaders));
                    left = new Part(shape, stage, Role.EXTRA_A, Kind.HALF, a).key();
                    right = new Part(shape, stage, Role.EXTRA_B, Kind.HALF, b).key();
                } else {
                    center = new Part(shape, stage, Role.DECORATION, Kind.BALANCED, "");
                    if (stage == 6) {
                        left = new Part(shape, stage, Role.EXTRA_A, Kind.SOFT, "").key();
                        right = new Part(shape, stage, Role.EXTRA_B, Kind.SOFT, "").key();
                    } else if (stage == 7) {
                        left = points(shape, Role.EXTRA_A, leaders, 1, 0, 4);
                        right = points(shape, Role.EXTRA_B, leaders, 2, 3, 5);
                    }
                }
            }
        }
        return new FoliaBlockView(fieldId, SOIL, rotation,
                new FoliaBlockView.Detail(plantId, center.key(), null, rotation, left, right));
    }

    /** 早代无点的一侧全透明，进化型仍需恢复未点亮的暗须。 */
    private static @Nullable NamespacedKey points(int tier, Role side, int leaders, int top, int middle, int bottom) {
        int mask = (leaders >> top & 1) | (leaders >> middle & 1) << 1 | (leaders >> bottom & 1) << 2;
        return tier == 0 && mask == 0 ? null : new Part(tier, 7, side, Kind.MASK, Integer.toString(mask)).key();
    }
}
