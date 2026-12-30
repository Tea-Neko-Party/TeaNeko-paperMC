package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Leaves;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 在育种田所属区域读取一段的原始环境。离线仅可重用原始供给，不得重复上一段的定向或移景。
 * 旧档无位置，整段既定总量放在首组，不推断来源。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementEnvironment(@Nullable FoliaBlockPosition soil, List<BigDecimal> biome, List<BigDecimal> dimension,
                          List<BigDecimal> neighbors) {
    private static final int WIND = 0;
    private static final int WATER = 1;
    private static final int FIRE = 2;
    private static final int EARTH = 3;
    private static final int ORDER = 4;
    private static final int CHANGE = 5;
    static final List<BigDecimal> NONE = Collections.nCopies(6, BigDecimal.ZERO);
    private static final BigDecimal FOUR = BigDecimal.valueOf(4);

    ElementEnvironment {
        biome = List.copyOf(biome);
        dimension = List.copyOf(dimension);
        neighbors = List.copyOf(neighbors);
        check(biome, soil == null ? 9 : 4);
        check(dimension, 3);
        check(neighbors, 8);
        if (soil == null && (!dimension.equals(NONE) || !neighbors.equals(NONE))) {
            throw new IllegalArgumentException("旧版环境不能补记维度或邻格来源。");
        }
    }

    /** 不同来源分别限制总量，不能用一种来源的空额掩盖另一种来源越界。 */
    private static void check(List<BigDecimal> source, int limit) {
        if (source.size() != 6 || source.stream().anyMatch(amount -> amount.signum() < 0)
                || source.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(BigDecimal.valueOf(limit)) > 0) {
            throw new IllegalArgumentException("噬元种的环境供给无效。");
        }
    }

    /**
     * 先把邻格按元素去重，再分摊邻格上限。段首的吸收选择留到结算时应用。
     *
     * @param soil 当前执行域持有且已加载的田
     * @param origin 本株耐受、互补和抗性依据
     * @return 分来源的六项供给，任一邻位不可读时返回空值
     */
    static @Nullable ElementEnvironment capture(Block soil, ElementOrigin origin) {
        var world = soil.getWorld();
        int neighbors = 0;
        for (int slot = 0; slot < 9; slot++) {
            if (slot == 4) {
                continue;
            }
            int x = soil.getX() + slot % 3 - 1;
            int z = soil.getZ() + slot / 3 - 1;
            if (!Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4) || !world.isChunkLoaded(x >> 4, z >> 4)) {
                return null;
            }
            var block = world.getBlockAt(x, soil.getY(), z);
            neighbors |= switch (block.getType()) {
                case WATER -> block.getBlockData() instanceof Levelled water && water.getLevel() == 0 ? 1 << WATER : 0;
                case MAGMA_BLOCK -> 1 << FIRE;
                case MOSS_BLOCK -> 1 << EARTH;
                case STONE_BRICKS -> 1 << ORDER;
                case AMETHYST_BLOCK -> 1 << CHANGE;
                default -> block.getBlockData() instanceof Leaves ? 1 << WIND : 0;
            };
        }

        var amounts = new BigDecimal[6];
        Arrays.fill(amounts, BigDecimal.ZERO);
        switch (soil.getBiome().key().asString()) {
            case "minecraft:plains" -> amounts[EARTH] = FOUR;
            case "minecraft:windswept_hills" -> amounts[WIND] = FOUR;
            case "minecraft:swamp" -> amounts[WATER] = tolerated(origin, false, 2);
            case "minecraft:mangrove_swamp" -> amounts[WATER] = tolerated(origin, false, 6);
            case "minecraft:desert" -> amounts[FIRE] = tolerated(origin, true, 2);
            case "minecraft:basalt_deltas" -> amounts[FIRE] = tolerated(origin, true, 6);
        }
        var dimension = switch (world.getEnvironment()) {
            case NORMAL -> ORDER;
            case NETHER -> FIRE;
            case THE_END -> CHANGE;
            default -> -1;
        };
        var rate = BigDecimal.valueOf(Math.min(origin.capacity(), 100), 2);
        var worldAmounts = new BigDecimal[6];
        var local = new BigDecimal[6];
        Arrays.fill(worldAmounts, BigDecimal.ZERO);
        Arrays.fill(local, BigDecimal.ZERO);
        if (dimension >= 0) {
            worldAmounts[dimension] = rate.multiply(BigDecimal.valueOf(3));
        }
        var share = rate.multiply(BigDecimal.valueOf(8))
                .divide(BigDecimal.valueOf(Math.max(2, Integer.bitCount(neighbors))), 6, RoundingMode.DOWN);
        for (int index = 0; index < amounts.length; index++) {
            amounts[index] = amounts[index].multiply(rate);
            if ((neighbors & (1 << index)) != 0) {
                local[index] = share;
            }
        }
        return new ElementEnvironment(FoliaBlockPosition.capture(soil), List.of(amounts),
                List.of(worldAmounts), List.of(local));
    }

    /** 压力最多扣除群系的四份，不扣同项的维度和邻格贡献。 */
    private static BigDecimal tolerated(ElementOrigin origin, boolean heat, int pressure) {
        var tolerance = heat ? origin.heat() : origin.wet();
        var pair = heat ? origin.heatPair() : origin.wetPair();
        var resistance = BigDecimal.valueOf(Math.min(100, origin.seed().resistance())).divide(BigDecimal.valueOf(50));
        return FOUR.subtract(BigDecimal.valueOf(pressure)).add(tolerance).add(pair.multiply(BigDecimal.TWO))
                .add(resistance).max(BigDecimal.ZERO).min(FOUR);
    }
}
