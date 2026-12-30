package org.zexnocs.teaneko.mc.feature.breeding;

/**
 * 单株每轮首段的邻源让渡。两项都是散项，整段让渡只能从同向亲株沿袭。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementDirection(String from, String to, boolean full) {
    ElementDirection {
        if (from.equals(to) || !ElementStock.BASE.contains(from) || !ElementStock.BASE.contains(to)) {
            throw new IllegalArgumentException("定向必须使用两种不同的基础元素。");
        }
    }
}
