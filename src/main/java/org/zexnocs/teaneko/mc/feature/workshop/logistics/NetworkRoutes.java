package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.HUB;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 一次预览或汇收用的同主、同世界关系视图。归属只记在成员上，名额和候选均从含离线机器的目录派生。
 * 视图不授予扣货权，执行前须在主人串行队列内重新核对。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class NetworkRoutes {
    static final NamespacedKey PLANTER = new NamespacedKey("teaneko", "planter");
    static final String KEY = "logistics";
    static final int LIMIT = 8;
    static final int GATHER = 12;
    static final int HEIGHT = 4;
    static final int NETWORK = 16;
    static final int RISE = 8;
    static final Comparator<FoliaBlockPosition> ORDER = Comparator.comparingInt(FoliaBlockPosition::x)
            .thenComparingInt(FoliaBlockPosition::z).thenComparingInt(FoliaBlockPosition::y);
    static final Comparator<MachineRef> BY_POSITION = Comparator.comparing(MachineRef::position, ORDER);
    private final Map<UUID, MachineRef> devices = new HashMap<>();
    private final Map<UUID, Binding> bindings = new HashMap<>();
    private final Map<UUID, Collector> collectors = new HashMap<>();
    private final Map<UUID, Membership> silos = new HashMap<>();
    private final Map<UUID, Hub> hubs = new HashMap<>();

    /**
     * 只从盆产品报价识别分仓规则。仓内是否可以合并还须独立比较完整组件。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    enum Product {
        EAR, WHEAT, DANDELION;

        private static final NamespacedKey EAR_KEY = new NamespacedKey("teaneko", "cat_tail_ear");

        /** 在玩家域用本次注册表构造可供选择的产品。 */
        ItemStack create(IFoliaItemRegistry items) {
            return switch (this) {
                case EAR -> items.create(EAR_KEY, 1);
                case WHEAT -> ItemStack.of(Material.WHEAT);
                case DANDELION -> ItemStack.of(Material.DANDELION);
            };
        }

        /** 在所属域核对身份，不能按载体把自定义物品当作原版产品。 */
        static Product identify(IFoliaItemRegistry items, StackSample sample) {
            var stack = sample.item(1);
            var key = items.keyOf(stack);
            if (key.filter(EAR_KEY::equals).isPresent()) {
                return EAR;
            }
            if (key.isEmpty() && stack.getType() == Material.WHEAT) {
                return WHEAT;
            }
            if (key.isEmpty() && stack.getType() == Material.DANDELION) {
                return DANDELION;
            }
            throw new IllegalStateException("栽培盆报价含有未开放的产品，已停止交付。");
        }
    }

    /**
     * 已明确手取的盆在下次加载时不重新抢占。新盆仅在第一次定归属时考虑自动加入。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Binding(@Nullable UUID collector, boolean manual, boolean firstLoad) {
        static final Binding NEW = new Binding(null, false, true);
        static final Binding AVAILABLE = new Binding(null, false, false);
        static final Binding MANUAL = new Binding(null, true, false);

        Binding(MachineRef selected) {
            this(selected.instanceId(), false, false);
        }
    }

    /**
     * 记录拆机确认时每个盆获准接替的收集器。原件已拆而回收排队或重启时，不改投后来才接入的机器。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Handover(Map<UUID, UUID> successors) {
        static final String KEY = "collector_handover";
        static final Handover NONE = new Handover(Map.of());

        Handover {
            successors = Map.copyOf(successors);
        }
    }

    /**
     * 出货目标只取一个。退网后既不恢复旧箭头，也不释放已管的盆。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Collector(@Nullable UUID hub, @Nullable UUID silo, ContainerSeal.@Nullable Ref container,
                     boolean detached) {
        static final Collector EMPTY = new Collector(null, null, null, false);
        static final Collector DETACHED = new Collector(null, null, null, true);

        Collector {
            if ((hub != null ? 1 : 0) + (silo != null ? 1 : 0) + (container != null ? 1 : 0)
                    + (detached ? 1 : 0) > 1) {
                throw new IllegalArgumentException("收集器的单机、联网和断开状态相互冲突。");
            }
        }

        /** 同网以中枢为准，单机只认同一台实物。 */
        @Nullable UUID destination() {
            return container == null ? (hub == null ? silo : hub) : container.instanceId();
        }
    }

    /**
     * 入网凭证每次重新接入时更换，旧指定即使遇到同一仓重新加入也保持失效。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Membership(@Nullable UUID hub, @Nullable UUID ticket) {
        static final Membership NONE = new Membership(null, null);

        Membership {
            if ((hub == null) != (ticket == null)) {
                throw new IllegalArgumentException("单品仓缺少入网凭证。");
            }
        }
    }

    /**
     * 中枢指定的是本次加入网络的实仓，离网时保留旧值以显示缺仓。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Selection(UUID silo, UUID ticket) {
        Selection {
            Objects.requireNonNull(silo, "指定仓不能为空。");
            Objects.requireNonNull(ticket, "指定仓缺少入网凭证。");
        }
    }

    /**
     * 网络只保存去向和开关。按产品优先选择，指定失效时不能悄悄转回默认仓。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Hub(boolean automatic, @Nullable Selection fallback, Map<Product, Selection> products) {
        static final Hub EMPTY = new Hub(false, null, Map.of());

        Hub {
            products = Map.copyOf(products);
        }

        @Nullable Selection route(@Nullable Product product) {
            return product == null ? fallback : products.getOrDefault(product, fallback);
        }

        Hub assign(@Nullable Product product, @Nullable Selection selection) {
            if (product == null) {
                return new Hub(automatic, selection, products);
            }
            var rules = new EnumMap<Product, Selection>(Product.class);
            rules.putAll(products);
            if (selection == null) {
                rules.remove(product);
            } else {
                rules.put(product, selection);
            }
            return new Hub(automatic, fallback, rules);
        }
    }

    /**
     * 最后成功出货的盆拆除后仍能按原位置继续，一圈只访问每盆一次。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Cursor(FoliaBlockPosition position, UUID instanceId) {
    }

    /**
     * 盆的实际送货线路。缺仓、离线及手动停收仍保留已知两端，禁止回落到另一方向。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Path(@Nullable MachineRef collector, @Nullable MachineRef hub, @Nullable MachineRef silo,
                ContainerSeal.@Nullable Ref external, @Nullable String reason) {
    }

    /** 入口仅确定世界和放置人。已移除机器不会因同址重放而被认作旧实例。 */
    NetworkRoutes(IWorkshop workshop, MachineRef entry) {
        for (var ref : workshop.machines(entry.ownerId())) {
            if (!entry.ownerId().equals(ref.ownerId()) || !entry.position().worldId().equals(ref.position().worldId())) {
                continue;
            }
            UUID id = ref.instanceId();
            if (ref.type().equals(PLANTER)) {
                bindings.put(id, workshop.read(ref, KEY, Binding.class, Binding.NEW));
            } else if (ref.type().equals(COLLECTOR)) {
                collectors.put(id, workshop.read(ref, KEY, Collector.class, Collector.EMPTY));
            } else if (ref.type().equals(SILO)) {
                silos.put(id, workshop.read(ref, KEY, Membership.class, Membership.NONE));
            } else if (ref.type().equals(HUB)) {
                hubs.put(id, workshop.read(ref, KEY, Hub.class, Hub.EMPTY));
            } else {
                continue;
            }
            devices.put(id, ref);
        }
    }

    @Nullable MachineRef find(@Nullable UUID id) {
        return devices.get(id);
    }

    Binding binding(MachineRef planter) {
        return Objects.requireNonNull(bindings.get(planter.instanceId()), "栽培盆已不在该工坊。");
    }

    Collector collector(MachineRef ref) {
        return Objects.requireNonNull(collectors.get(ref.instanceId()), "收集器已不在该工坊。");
    }

    Membership membership(MachineRef silo) {
        return Objects.requireNonNull(silos.get(silo.instanceId()), "单品仓已不在该工坊。");
    }

    Hub hub(MachineRef ref) {
        return Objects.requireNonNull(hubs.get(ref.instanceId()), "中枢已不在该工坊。");
    }

    /** 离线成员仍占名额。 */
    List<MachineRef> members(MachineRef hub, NamespacedKey type) {
        return devices.values().stream().filter(ref -> type.equals(ref.type()))
                .filter(ref -> hub.instanceId().equals(type.equals(SILO)
                        ? membership(ref).hub() : collector(ref).hub()))
                .sorted(BY_POSITION).toList();
    }

    List<MachineRef> sources(MachineRef collector) {
        return bindings.entrySet().stream().filter(e -> collector.instanceId().equals(e.getValue().collector()))
                .map(e -> devices.get(e.getKey())).sorted(BY_POSITION).toList();
    }

    List<MachineRef> nearby(MachineRef center, NamespacedKey type) {
        boolean local = type.equals(PLANTER) || center.type().equals(PLANTER);
        return devices.values().stream().filter(ref -> ref.type().equals(type))
                .filter(ref -> inRange(center, ref, local ? GATHER : NETWORK, local ? HEIGHT : RISE))
                .sorted(BY_POSITION).toList();
    }

    /** 只有至少一种实际产品的有效去向命中本次入网的仓，才将该网络纳入报价与退网预览。 */
    boolean uses(MachineRef hub, MachineRef silo) {
        var rules = hub(hub);
        for (var product : Product.values()) {
            if (silo.equals(selected(hub, rules.route(product)))) {
                return true;
            }
        }
        return false;
    }

    /** 直达该仓的单机不受仓入网、退网或网络自动开关影响。 */
    List<MachineRef> feeding(MachineRef silo) {
        var network = network(silo);
        UUID hub = network != null && uses(network, silo) ? network.instanceId() : null;
        return collectors.entrySet().stream().filter(e -> silo.instanceId().equals(e.getValue().silo())
                        || hub != null && hub.equals(e.getValue().hub()))
                .map(e -> devices.get(e.getKey())).toList();
    }

    List<MachineRef> targeting(ContainerSeal.Ref container) {
        return collectors.entrySet().stream().filter(e -> container.equals(e.getValue().container()))
                .map(e -> devices.get(e.getKey())).toList();
    }

    /** 只有紧贴且已明确指定本仓的单机，不包含联网收集器。 */
    List<MachineRef> adjacent(MachineRef silo) {
        return collectors.entrySet().stream().filter(e -> silo.instanceId().equals(e.getValue().silo()))
                .map(e -> devices.get(e.getKey())).toList();
    }

    /** 主动解绑和退网不继承已撤销的实物凭证。 */
    @Nullable MachineRef network(MachineRef member) {
        if (member.type().equals(HUB)) {
            return find(member.instanceId());
        }
        return find(member.type().equals(SILO) ? membership(member).hub() : collector(member).hub());
    }

    /** 面板显示、单品指定和实际交付共用相同的优先级和失效判定。 */
    Path path(IWorkshop workshop, MachineRef planter, @Nullable Product product, @Nullable UUID manualHub) {
        var machine = find(binding(planter).collector());
        if (machine == null) {
            return new Path(null, null, null, null, "unassigned");
        }
        var route = collector(machine);
        var hub = find(route.hub());
        var silo = hub == null ? find(route.silo()) : selected(hub, hub(hub).route(product));
        String reason = null;
        if (!inRange(machine, planter, GATHER, HEIGHT)) {
            reason = "out_of_range";
        } else if (workshop.pending(planter) || workshop.pending(machine)
                || hub != null && workshop.pending(hub) || silo != null && workshop.pending(silo)) {
            reason = "unsettled";
        } else if (!workshop.online(planter) || !workshop.online(machine)) {
            reason = "unloaded";
        } else if (route.hub() != null) {
            if (hub == null || !workshop.online(hub)) {
                reason = "offline";
            } else if (silo == null) {
                reason = hub(hub).route(product) == null ? "unassigned" : "no_silo";
            } else if (!inRange(hub, machine, NETWORK, RISE) || !inRange(hub, silo, NETWORK, RISE)) {
                reason = "out_of_range";
            } else if (!hub(hub).automatic() && !hub.instanceId().equals(manualHub)) {
                reason = "manual";
            }
        } else if (route.silo() != null && (silo == null || !touches(machine, silo.position()))) {
            reason = "no_silo";
        } else if (route.container() != null && !touches(machine, route.container().position())) {
            reason = "no_container";
        } else if (route.destination() == null) {
            reason = route.detached() ? "detached" : "unassigned";
        }
        if (reason == null && silo != null && !workshop.online(silo)) {
            reason = "unloaded";
        }
        return new Path(machine, hub, silo, route.container(), reason);
    }

    /** 同高且恰好共用一个面。 */
    static boolean touches(MachineRef collector, FoliaBlockPosition target) {
        var p = collector.position();
        return p.worldId().equals(target.worldId()) && p.y() == target.y()
                && Math.abs((long) p.x() - target.x()) + Math.abs((long) p.z() - target.z()) == 1;
    }

    /** 保留卸载目标的归属，已经拆掉的机器不能继续争夺新盆。 */
    boolean assignable(MachineRef machine, Function<ContainerSeal.Ref, @Nullable String> problem) {
        var route = collector(machine);
        if (route.hub() != null) {
            return hubs.containsKey(route.hub());
        }
        if (route.silo() != null) {
            return silos.containsKey(route.silo());
        }
        if (route.container() == null) {
            return false;
        }
        String reason = problem.apply(route.container());
        return reason == null || "unloaded".equals(reason);
    }

    /** 按入网代次解析，找不到指定仓时保留原规则。 */
    @Nullable MachineRef selected(MachineRef hub, @Nullable Selection choice) {
        if (choice == null) {
            return null;
        }
        Membership member = silos.get(choice.silo());
        return member != null && hub.instanceId().equals(member.hub()) && choice.ticket().equals(member.ticket())
                ? find(choice.silo()) : null;
    }

    /**
     * 新盆只接受唯一去向。实际拆机才传旧机和原去向，禁止因满仓、卸载或重叠触发改选。
     */
    @Nullable MachineRef successor(MachineRef planter, @Nullable MachineRef removed, @Nullable UUID destination,
                                   Function<ContainerSeal.Ref, @Nullable String> problem) {
        var options = nearby(planter, COLLECTOR).stream()
                .filter(ref -> !ref.equals(removed))
                .filter(candidate -> assignable(candidate, problem))
                .filter(ref -> removed == null || Objects.equals(destination, collector(ref).destination()))
                .toList();
        if (options.stream().map(ref -> collector(ref).destination()).distinct().count() != 1) {
            return null;
        }
        return options.stream().min(Comparator.comparingLong((MachineRef ref) -> {
            var a = planter.position();
            var b = ref.position();
            long dx = (long) a.x() - b.x();
            long dy = (long) a.y() - b.y();
            long dz = (long) a.z() - b.z();
            return dx * dx + dy * dy + dz * dz;
        }).thenComparing(BY_POSITION)).orElse(null);
    }

    /** 以方块坐标逐轴比较，边界和角点均包含在内。 */
    static boolean inRange(MachineRef a, MachineRef b, int horizontal, int vertical) {
        var first = a.position();
        var second = b.position();
        return a.ownerId().equals(b.ownerId()) && first.worldId().equals(second.worldId())
                && Math.abs((long) first.x() - second.x()) <= horizontal
                && Math.abs((long) first.z() - second.z()) <= horizontal
                && Math.abs((long) first.y() - second.y()) <= vertical;
    }

    /** 按坐标去重并从上次实交位置之后开始，末端回到首盆。 */
    static List<MachineRef> rotate(List<MachineRef> sources, @Nullable Cursor cursor) {
        var ordered = sources.stream().distinct().sorted(BY_POSITION).toList();
        if (cursor == null || ordered.size() < 2) {
            return ordered;
        }
        int first = 0;
        while (first < ordered.size() && ORDER.compare(ordered.get(first).position(), cursor.position()) <= 0) {
            first++;
        }
        var round = new ArrayList<>(ordered.subList(first, ordered.size()));
        round.addAll(ordered.subList(0, first));
        return List.copyOf(round);
    }
}
