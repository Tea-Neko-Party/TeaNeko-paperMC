package org.zexnocs.teaneko.mc.core.render;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;

import java.util.Set;

/**
 * 单个区块、单层的动态布局，仅所属 Region 读写。每个基础网格用 16 位记录实际占用，
 * 另用 16 位索引整层的基础网格。只在边界变化时检查相邻候选，不读取世界或业务对象。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
final class FoliaGridLayout {
    private static final int PERIMETER = 0xf99f;
    private static final int RIGHT_COLUMN = 0x8888;
    private static final int SQUARE = 0x33;
    private static final int SQUARE_ORIGINS = 0x0777;
    private final int[] cells = new int[16];
    private final FoliaDisplayKey[] bases = new FoliaDisplayKey[16];
    private final FoliaDisplayKey[] owners = new FoliaDisplayKey[16];
    private int active;
    private int dirty;

    /** 网格原点已对齐，负坐标保留低四位即可得到区块内坐标。 */
    private static int index(FoliaDisplayKey key) {
        var pos = key.origin();
        return (pos.z() & 12) | ((pos.x() & 12) >> 2);
    }

    /**
     * 只记录实际空实切换。内圈的变化不影响共边，首格放入与末格移除仍需处理。
     *
     * @param base 该层内对齐的 4×4 基础网格
     * @param slot 基础层行序下标，不包含上层偏移
     * @param present 变更后是否占用该格
     */
    void set(FoliaDisplayKey base, int slot, boolean present) {
        int tile = index(base);
        int bit = 1 << slot;
        int previous = cells[tile];
        cells[tile] = present ? previous | bit : previous & ~bit;
        if (previous == 0) {
            bases[tile] = base;
            active |= 1 << tile;
        }
        if (cells[tile] == 0) {
            active &= ~(1 << tile);
        }
        if (previous == 0 || cells[tile] == 0 || (bit & PERIMETER) != 0) {
            dirty |= 1 << tile;
        }
    }

    boolean empty() {
        return active == 0;
    }

    /** 尚未提交的新增网格没有已发布的取光点，沿用自身的逻辑键。 */
    FoliaDisplayKey owner(FoliaDisplayKey base) {
        var owner = owners[index(base)];
        return owner == null ? base : owner;
    }

    /**
     * 先解散失去实际共边的旧组，再尝试占用空闲邻组。按 Z、X 从小到大，同原点先横后纵。
     * 变更集包含被动拆出的邻组，仍有效的组不因另一个候选出现而改向。
     *
     * @param mode 当前启用的动态合并策略
     * @param retire 累加失去成员或被大组取代的旧逻辑键
     * @param draw 累加重排后需要提交的逻辑键，由调用方统一处理取光点
     */
    void arrange(FoliaGridMerge mode, Set<FoliaDisplayKey> retire, Set<FoliaDisplayKey> draw) {
        if (dirty == 0) {
            return;
        }
        int affected = dirty;
        for (int rest = dirty; rest != 0; rest &= rest - 1) {
            int tile = Integer.numberOfTrailingZeros(rest);
            var owner = owners[tile];
            if (owner != null && !connected(index(owner), owner.size())) {
                int members = members(owner);
                retire.add(owner);
                affected |= members;
                for (int old = members; old != 0; old &= old - 1) {
                    owners[Integer.numberOfTrailingZeros(old)] = null;
                }
            }
            if (cells[tile] == 0) {
                bases[tile] = null;
            }
        }
        dirty = 0;
        if (mode == FoliaGridMerge.SQUARE) {
            squares(affected, retire);
        }
        int candidates = affected | ((affected >>> 1) & ~RIGHT_COLUMN) | (affected >>> 4);
        for (int rest = candidates & active; rest != 0; rest &= rest - 1) {
            int tile = Integer.numberOfTrailingZeros(rest);
            if (!free(owners[tile])) {
                continue;
            }
            if ((tile & 3) != 3 && (affected & (3 << tile)) != 0 && free(owners[tile + 1])
                    && connected(tile, FoliaGridSize.WIDE)) {
                join(tile, FoliaGridSize.WIDE, retire);
            } else if (tile < 12 && (affected & (17 << tile)) != 0 && free(owners[tile + 4])
                    && connected(tile, FoliaGridSize.DEEP)) {
                join(tile, FoliaGridSize.DEEP, retire);
            }
        }
        for (int rest = affected & active; rest != 0; rest &= rest - 1) {
            int tile = Integer.numberOfTrailingZeros(rest);
            if (owners[tile] == null) {
                owners[tile] = bases[tile];
            }
            draw.add(owners[tile]);
        }
    }

    private static boolean free(@Nullable FoliaDisplayKey owner) {
        return owner == null || owner.size() == FoliaGridSize.FOUR;
    }

    /**
     * 只考虑含变化网格的四格窗口。按节省的展示数降序，同收益按坐标排序。
     * 可以整体收纳已有矩形，不能拆散跨出候选窗口的有效分组。
     */
    private void squares(int affected, Set<FoliaDisplayKey> retire) {
        int origins = (affected | (affected >>> 1) | (affected >>> 4) | (affected >>> 5)) & SQUARE_ORIGINS;
        int[] candidates = new int[4];
        for (int rest = origins; rest != 0; rest &= rest - 1) {
            int tile = Integer.numberOfTrailingZeros(rest);
            int window = SQUARE << tile;
            if ((active & window) != window || !connected(tile, FoliaGridSize.EIGHT)) {
                continue;
            }
            int savings = 3;
            for (int remaining = window; remaining != 0; remaining &= remaining - 1) {
                int member = Integer.numberOfTrailingZeros(remaining);
                var owner = owners[member];
                if (owner == null || owner.size() == FoliaGridSize.FOUR) {
                    continue;
                }
                if (owner.size() == FoliaGridSize.EIGHT || (members(owner) & ~window) != 0) {
                    savings = 0;
                    break;
                }
                if (index(owner) == member) {
                    savings--;
                }
            }
            candidates[savings] |= 1 << tile;
        }
        int reserved = 0;
        for (int savings = 3; savings > 0; savings--) {
            for (int rest = candidates[savings]; rest != 0; rest &= rest - 1) {
                int tile = Integer.numberOfTrailingZeros(rest);
                int window = SQUARE << tile;
                if ((reserved & window) == 0) {
                    join(tile, FoliaGridSize.EIGHT, retire);
                    reserved |= window;
                }
            }
        }
    }

    /** 左格最东列与右格最西列逐行相交，纵向同理。角接触及空槽不构成连接。 */
    private boolean connected(int tile, FoliaGridSize size) {
        return switch (size) {
            case WIDE -> ((cells[tile] >>> 3) & cells[tile + 1] & 0x1111) != 0;
            case DEEP -> ((cells[tile] >>> 12) & cells[tile + 4]) != 0;
            case EIGHT -> {
                // 四个网格只可能形成环的四条边，至少三条共边才连通全部网格。
                int edges = (connected(tile, FoliaGridSize.WIDE) ? 1 : 0)
                        + (connected(tile + 4, FoliaGridSize.WIDE) ? 1 : 0)
                        + (connected(tile, FoliaGridSize.DEEP) ? 1 : 0)
                        + (connected(tile + 1, FoliaGridSize.DEEP) ? 1 : 0);
                yield edges >= 3;
            }
            case FOUR -> cells[tile] != 0;
            default -> throw new IllegalStateException("无效的动态展示尺寸：" + size);
        };
    }

    /** 位图每行四个基础网格。所有成员指向同一个逻辑展示，取光偏移由提交阶段决定。 */
    private static int members(FoliaDisplayKey key) {
        int mask = switch (key.size()) {
            case FOUR -> 1;
            case WIDE -> 3;
            case DEEP -> 17;
            case EIGHT -> SQUARE;
            default -> throw new IllegalStateException("无效的动态展示尺寸：" + key.size());
        };
        return mask << index(key);
    }

    private void join(int tile, FoliaGridSize size, Set<FoliaDisplayKey> retire) {
        var merged = new FoliaDisplayKey(bases[tile].origin(), size, false);
        for (int rest = members(merged); rest != 0; rest &= rest - 1) {
            int member = Integer.numberOfTrailingZeros(rest);
            if (owners[member] != null) {
                retire.add(owners[member]);
            }
            owners[member] = merged;
        }
    }
}
