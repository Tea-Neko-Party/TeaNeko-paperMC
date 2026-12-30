package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingProduct;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.HUB;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.TRANSPORTER;

/**
 * 一次预览或搬运用的同主、同世界关系视图。盆归属记在盆上，加工许可各记在收集器和转运器上，反查含离线机器。
 * 视图不授予扣货权，执行前须在主人串行队列内重新核对。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class NetworkRoutes {
    static final String KEY = "logistics";
    static final int GATHER = 12;
    static final int HEIGHT = 4;
    static final int NETWORK = 16;
    static final int RISE = 8;
    static final Comparator<FoliaBlockPosition> ORDER = Comparator.comparingInt(FoliaBlockPosition::x)
            .thenComparingInt(FoliaBlockPosition::z).thenComparingInt(FoliaBlockPosition::y);
    static final Comparator<MachineRef> BY_POSITION = Comparator.comparing(MachineRef::position, ORDER);
    private final Map<UUID, MachineRef> devices = new HashMap<>();
    private final Map<MachineRef, Binding> bindings = new HashMap<>();
    private final Map<UUID, Collector> collectors = new HashMap<>();
    private final Map<MachineRef, CollectionPermits> settings = new HashMap<>();
    private final Map<UUID, Set<MachineRef>> controllers = new HashMap<>();
    private final Map<MachineRef, List<Permit>> collections = new HashMap<>();
    private final Map<MachineRef, SupplySetting> transporters = new HashMap<>();
    private final Map<UUID, Set<MachineRef>> outgoing = new HashMap<>();
    private final Map<UUID, Set<MachineRef>> incoming = new HashMap<>();
    private final Map<MachineRef, List<SupplyPermit>> supplies = new HashMap<>();
    private final Map<MachineRef, Reserve> reserves = new HashMap<>();
    private final Set<UUID> repeatedPermits = new HashSet<>();
    private final Set<UUID> wet = new HashSet<>();
    private final Map<UUID, Membership> silos = new HashMap<>();
    private final Map<UUID, Hub> hubs = new HashMap<>();
    private final Map<UUID, Long> routingRevisions = new HashMap<>();

    /**
     * 本地收货只认已点名的三个实例和出口的完整品样。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Route(MachineRef source, MachineRef collector, MachineRef silo, StackSample sample) {
    }

    /**
     * 从收集器记录解析的许可。暂停保留原路和出口占用，恢复时更换许可号。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Permit(UUID id, Route route, boolean enabled) {
    }

    /**
     * 转运器背后取料、正面补料。直送留量随线路保存，仓来源只用实仓的共用留量。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record SupplyRoute(MachineRef source, MachineRef transporter, MachineRef target, StackSample sample,
                       NamespacedKey recipe, int fillTo, int reserve) {
    }

    /**
     * 由转运器记录和同主目录还原的补料许可。暂停仍占用原入口和直送出口。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record SupplyPermit(UUID id, SupplyRoute route, boolean enabled) {
    }

    /**
     * 每台转运器只保存一条许可。旧机壳缺字段和主动解除均无方向、无取送料权。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record SupplySetting(int version, @Nullable Line line) {
        static final String KEY = "supply_setting";
        static final SupplySetting EMPTY = new SupplySetting(2, null);

        SupplySetting {
            if (version != 1 && version != 2) {
                throw new IllegalArgumentException("转运器补料许可版本无法识别。");
            }
        }

        /**
         * 只保存两端原实例和授权参数。冷读不还原物品或加载工艺，在线另验实际摆放和配方。
         *
         * @author zExNocs
         * @date 2026/12/28
         * @since MC-1.11.0
         * @version MC-1.11.0
         */
        record Line(UUID source, UUID target, StackSample sample, String recipe, int fillTo, int reserve,
                    UUID id, boolean enabled) {
            Line {
                Objects.requireNonNull(source, "补料许可缺少来源。");
                Objects.requireNonNull(target, "补料许可缺少受料机。");
                Objects.requireNonNull(sample, "补料许可缺少品样。");
                Objects.requireNonNull(id, "补料许可缺少许可号。");
                var key = NamespacedKey.fromString(Objects.requireNonNull(recipe, "补料许可缺少工艺。"));
                if (key == null || !key.asString().equals(recipe) || source.equals(target)
                        || fillTo < 1 || fillTo > 8 || reserve < 0 || reserve > sample.maxStackSize()) {
                    throw new IllegalArgumentException("补料许可的工艺、方向、补到数或留量异常。");
                }
            }
        }

        /**
         * 保存两端实例号，控制器由持有字段的转运器确定。
         *
         * @param permit 已确认的许可
         * @return 可写入转运器的设置
         * @throws IllegalArgumentException 仓来源附带了直送留量或参数超出范围
         */
        static SupplySetting of(SupplyPermit permit) {
            var route = permit.route();
            if (SILO.equals(route.source().type()) && route.reserve() != 0) {
                throw new IllegalArgumentException("实仓补料只能使用仓内共用留量。");
            }
            return new SupplySetting(2, new Line(route.source().instanceId(), route.target().instanceId(),
                    route.sample(), route.recipe().asString(), route.fillTo(), route.reserve(),
                    permit.id(), permit.enabled()));
        }
    }

    /**
     * 实仓自动出货的共用留量。留量可高于当前实存，设置时按本仓已定品样的满仓容量核定上界。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Reserve(int version, int amount) {
        static final String KEY = "silo_reserve";
        static final Reserve EMPTY = new Reserve(1, 0);

        Reserve {
            if (version != 1 || amount < 0) {
                throw new IllegalArgumentException("单品仓留量版本或件数异常。");
            }
        }
    }

    /**
     * 预览和交付同时核对实物修订与加载代次，卸载重进后不能沿用旧报价。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Stamp(long revision, long epoch) {
    }

    /**
     * 收集器按出口实例保存的唯一许可表。旧档没有该字段时不授予加工收货权。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record CollectionPermits(int version, Map<UUID, Destination> entries) {
        static final String KEY = "collection_permits";
        static final CollectionPermits EMPTY = new CollectionPermits(1, Map.of());

        CollectionPermits {
            if (version != 1) {
                throw new IllegalArgumentException("加工收货许可版本无法识别。");
            }
            entries = Map.copyOf(entries);
            var ids = new HashSet<UUID>();
            for (var destination : entries.values()) {
                if (entries.containsKey(destination.silo()) || !ids.add(destination.id())) {
                    throw new IllegalArgumentException("加工收货许可的出口与目标重叠或许可号重复。");
                }
            }
        }

        /**
         * 存档只记目标实仓和许可内容，装卸后由实例目录恢复引用。
         *
         * @author zExNocs
         * @date 2026/12/28
         * @since MC-1.11.0
         * @version MC-1.11.0
         */
        record Destination(UUID silo, StackSample sample, UUID id, boolean enabled) {
            Destination {
                Objects.requireNonNull(silo, "加工收货缺少目标实仓。");
                Objects.requireNonNull(id, "加工收货缺少许可号。");
                if (sample.maxStackSize() < 2) {
                    throw new IllegalArgumentException("加工收货品样不能存入单品仓。");
                }
            }
        }

        CollectionPermits with(Permit permit) {
            var next = new HashMap<>(entries);
            var route = permit.route();
            next.put(route.source().instanceId(), new Destination(route.silo().instanceId(), route.sample(),
                    permit.id(), permit.enabled()));
            return new CollectionPermits(version, next);
        }

        /** 撤销单个出口或拆除目标实仓时，保留本机其余许可。 */
        CollectionPermits without(UUID endpoint) {
            var next = new HashMap<>(entries);
            next.remove(endpoint);
            next.values().removeIf(destination -> destination.silo().equals(endpoint));
            return new CollectionPermits(version, next);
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
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Hub(boolean automatic, @Nullable Selection fallback, Map<PlanterProduct, Selection> products) {
        static final Hub EMPTY = new Hub(false, null, Map.of());

        Hub {
            products = Map.copyOf(products);
        }

        @Nullable Selection route(@Nullable PlanterProduct product) {
            return product == null ? fallback : products.getOrDefault(product, fallback);
        }

        Hub assign(@Nullable PlanterProduct product, @Nullable Selection selection) {
            if (product == null) {
                return new Hub(automatic, selection, products);
            }
            var rules = new EnumMap<PlanterProduct, Selection>(PlanterProduct.class);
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
     * 盆的实际送货线路。保留决定去向的收集器和中枢修订，防止旧核验回执覆盖改向结果。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.11.0
     */
    record Path(@Nullable MachineRef collector, @Nullable MachineRef hub, @Nullable MachineRef silo,
                ContainerSeal.@Nullable Ref external, @Nullable String reason, long collectorRevision,
                long hubRevision) {
        /** 实交前按报价时的修订锁定本条线路，首件同品候选共用的收集器和中枢只核验一次。 */
        void include(Map<MachineRef, Long> required) {
            required.put(Objects.requireNonNull(collector), collectorRevision);
            if (hub != null) {
                required.put(hub, hubRevision);
            }
        }

        /** 只读取已提交修订，供迟到反馈在写入缓存前核对。 */
        boolean current(IWorkshop workshop) {
            return collector != null && workshop.revision(collector) == collectorRevision
                    && (hub == null || workshop.revision(hub) == hubRevision);
        }
    }

    /**
     * 同一次读取的来源、产品与实际去向。未报价的空盆仍可展示绑定关系。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Quote(MachineRef planter, Transfer.@Nullable Offer offer, @Nullable PlanterProduct product, Path path) {
    }

    /** 入口仅确定世界和放置人。已移除机器不会因同址重放而被认作旧实例。 */
    NetworkRoutes(IWorkshop workshop, MachineRef entry) {
        for (var ref : workshop.machines(entry.ownerId())) {
            if (!entry.ownerId().equals(ref.ownerId()) || !entry.position().worldId().equals(ref.position().worldId())) {
                continue;
            }
            UUID id = ref.instanceId();
            try {
                if (PlanterTier.isPlanter(ref.type())) {
                    bindings.put(ref, workshop.read(ref, KEY, Binding.class, Binding.NEW));
                } else if (ref.type().equals(COLLECTOR)) {
                    routingRevisions.put(id, workshop.revision(ref));
                    collectors.put(id, workshop.read(ref, KEY, Collector.class, Collector.EMPTY));
                    settings.put(ref, workshop.read(ref, CollectionPermits.KEY, CollectionPermits.class,
                            CollectionPermits.EMPTY));
                } else if (ref.type().equals(SILO)) {
                    var membership = workshop.read(ref, KEY, Membership.class, Membership.NONE);
                    reserves.put(ref, workshop.read(ref, Reserve.KEY, Reserve.class, Reserve.EMPTY));
                    silos.put(id, membership);
                } else if (ref.type().equals(TRANSPORTER)) {
                    var setting = workshop.read(ref, SupplySetting.KEY, SupplySetting.class, SupplySetting.EMPTY);
                    if (setting.line() != null) {
                        transporters.put(ref, setting);
                    }
                } else if (ref.type().equals(HUB)) {
                    routingRevisions.put(id, workshop.revision(ref));
                    hubs.put(id, workshop.read(ref, KEY, Hub.class, Hub.EMPTY));
                } else if (!processing(ref.type())) {
                    continue;
                } else if (ProcessingProduct.wet(workshop, ref)) {
                    // 保留原许可供减权和撤销，普通线路不得再接入湿剥的原料口或成品口。
                    wet.add(id);
                }
            } catch (IllegalStateException removed) {
                // 目录枚举与逐机取字段之间允许同主提交拆机。只跳过已退役的原实例，字段错误仍须上报。
                if (workshop.revision(ref) >= 0) {
                    throw removed;
                }
                collectors.remove(id);
                routingRevisions.remove(id);
                continue;
            }
            devices.put(id, ref);
        }
        // 先登记原始占用，再按完整目录解析。坏引用不能释放另一端，亦不能按坐标寻找替代机器。
        var ids = new HashSet<UUID>();
        settings.forEach((collector, saved) -> saved.entries().forEach((sourceId, destination) -> {
            controllers.computeIfAbsent(sourceId, ignored -> new HashSet<>()).add(collector);
            controllers.computeIfAbsent(destination.silo(), ignored -> new HashSet<>()).add(collector);
            if (!ids.add(destination.id())) {
                repeatedPermits.add(destination.id());
            }
            var source = find(sourceId);
            var silo = find(destination.silo());
            if (source == null || !processing(source.type()) || silo == null || !SILO.equals(silo.type())) {
                return;
            }
            var route = new Route(source, collector, silo, destination.sample());
            var permit = new Permit(destination.id(), route, destination.enabled());
            for (var endpoint : List.of(source, collector, silo)) {
                collections.computeIfAbsent(endpoint, ignored -> new ArrayList<>()).add(permit);
            }
        }));
        collections.replaceAll((endpoint, entries) -> entries.stream()
                .sorted(Comparator.comparing((Permit permit) -> permit.route().source(), BY_POSITION)
                        .thenComparing(permit -> permit.route().collector(), BY_POSITION)).toList());
        // 同一加工机可以一端受料、另一端出货，两个方向分别占用。仓出货只记关联，不独占。
        transporters.forEach((transporter, setting) -> {
            var line = Objects.requireNonNull(setting.line());
            outgoing.computeIfAbsent(line.source(), ignored -> new HashSet<>()).add(transporter);
            incoming.computeIfAbsent(line.target(), ignored -> new HashSet<>()).add(transporter);
            if (!ids.add(line.id())) {
                repeatedPermits.add(line.id());
            }
            var source = find(line.source());
            var target = find(line.target());
            if (source == null || !SILO.equals(source.type()) && !processing(source.type())
                    || target == null || !processing(target.type())) {
                return;
            }
            var recipe = Objects.requireNonNull(NamespacedKey.fromString(line.recipe()));
            var route = new SupplyRoute(source, transporter, target, line.sample(), recipe,
                    line.fillTo(), line.reserve());
            // v1 只允许备料。原路继续占口，机主明确同意反复加工并换号后才能生效。
            var permit = new SupplyPermit(line.id(), route, setting.version() == 2 && line.enabled());
            for (var endpoint : List.of(source, transporter, target)) {
                supplies.computeIfAbsent(endpoint, ignored -> new ArrayList<>()).add(permit);
            }
        });
        supplies.replaceAll((endpoint, entries) -> entries.stream()
                .sorted(Comparator.comparing(permit -> permit.route().transporter(), BY_POSITION)).toList());
    }

    @Nullable MachineRef find(@Nullable UUID id) {
        return devices.get(id);
    }

    Binding binding(MachineRef planter) {
        return Objects.requireNonNull(bindings.get(planter), "栽培盆已不在该工坊。");
    }

    Collector collector(MachineRef ref) {
        return Objects.requireNonNull(collectors.get(ref.instanceId()), "收集器已不在该工坊。");
    }

    static boolean processing(NamespacedKey type) {
        return ProcessingProduct.MACHINES.contains(type);
    }

    CollectionPermits permits(MachineRef collector) {
        return Objects.requireNonNull(settings.get(collector), "收集器已不在该工坊。");
    }

    /** 管理页保留暂停、卸载和方向失效的线路，执行时另核许可、实物和现场状态。 */
    List<Permit> collections(MachineRef endpoint) {
        return collections.getOrDefault(endpoint, List.of());
    }

    /** 即使另一端缺失，拆机也按许可表的原实例清理所有涉及的收集器。 */
    Set<MachineRef> controllers(MachineRef endpoint) {
        return Set.copyOf(controllers.getOrDefault(endpoint.instanceId(), Set.of()));
    }

    /** 加工机只查成品出口，仓只查收货关联，控制设备查各自的配置。离线及暂停都保留占用。 */
    boolean occupied(MachineRef endpoint) {
        if (!endpoint.equals(find(endpoint.instanceId()))) {
            return false;
        }
        if (COLLECTOR.equals(endpoint.type())) {
            return !permits(endpoint).entries().isEmpty();
        }
        if (TRANSPORTER.equals(endpoint.type())) {
            return transporters.containsKey(endpoint);
        }
        return controllers.containsKey(endpoint.instanceId())
                || processing(endpoint.type()) && outgoing.containsKey(endpoint.instanceId());
    }

    /** 收集器与转运器争用同一出口或复用许可号时，均不得继续交付。 */
    boolean unique(Permit permit) {
        var source = permit.route().source();
        return !repeatedPermits.contains(permit.id())
                && !outgoing.containsKey(source.instanceId())
                && controllers.getOrDefault(source.instanceId(), Set.of()).size() == 1
                && collections(source).equals(List.of(permit));
    }

    /** 核实同主目录、普通工艺、覆盖和原箭头，不从仓的入网关系推导其他去向。 */
    boolean connected(Route route) {
        var source = route.source();
        var collector = route.collector();
        var silo = route.silo();
        return processing(source.type()) && COLLECTOR.equals(collector.type()) && SILO.equals(silo.type())
                && !wet.contains(source.instanceId())
                && source.equals(find(source.instanceId())) && collector.equals(find(collector.instanceId()))
                && silo.equals(find(silo.instanceId())) && inRange(collector, source, GATHER, HEIGHT)
                && silo.instanceId().equals(collector(collector).silo()) && touches(collector, silo.position());
    }

    /** 反查保留离线、暂停和方向失效的线路，减权时不还原旧样品。 */
    List<SupplyPermit> supplies(MachineRef endpoint) {
        return supplies.getOrDefault(endpoint, List.of());
    }

    /** 仅用于提示原许可的授权范围。运行状态统一以路由还原的许可为准。 */
    boolean legacySupply(MachineRef transporter) {
        var saved = transporters.get(transporter);
        return saved != null && saved.version() == 1;
    }

    /** 拆机按原实例同时注销入线与出线，包括另一端缺失而无法还原完整线路的记录。 */
    Set<MachineRef> transporters(MachineRef endpoint) {
        var related = new HashSet<>(outgoing.getOrDefault(endpoint.instanceId(), Set.of()));
        related.addAll(incoming.getOrDefault(endpoint.instanceId(), Set.of()));
        return Set.copyOf(related);
    }

    int reserve(MachineRef silo) {
        return Objects.requireNonNull(reserves.get(silo), "单品仓已不在该工坊。").amount();
    }

    /** 出货许可与共用留量各自阻止空仓改品，普通同品存取和手动样板不受限制。 */
    boolean supplyBound(MachineRef silo) {
        return reserve(silo) != 0 || outgoing.containsKey(silo.instanceId());
    }

    /** 先选正面受料机，背面是否有已定品实仓或成品由后续报价判定。 */
    List<MachineRef> adjacentProcessors(MachineRef transporter) {
        if (!TRANSPORTER.equals(transporter.type()) || !transporter.equals(find(transporter.instanceId()))) {
            return List.of();
        }
        return devices.values().stream().filter(ref -> processing(ref.type()) && touches(transporter, ref.position()))
                .sorted(BY_POSITION).toList();
    }

    /** 只沿选定正面的反向找一格。另一台贴着转运器的机器不能代替背面来源。 */
    @Nullable MachineRef behind(MachineRef transporter, MachineRef target) {
        return devices.values().stream().filter(source -> aligned(source, transporter, target))
                .findFirst().orElse(null);
    }

    /** 重新按三台原实例判断水平共面和反向，坐标求和用长整型避免越界绕回。 */
    private boolean aligned(MachineRef source, MachineRef transporter, MachineRef target) {
        var origin = transporter.position();
        var front = target.position();
        var back = source.position();
        return TRANSPORTER.equals(transporter.type()) && processing(target.type())
                && (SILO.equals(source.type()) || processing(source.type()))
                && transporter.equals(find(transporter.instanceId())) && source.equals(find(source.instanceId()))
                && target.equals(find(target.instanceId())) && touches(transporter, front)
                && back.y() == origin.y() && (long) back.x() + front.x() == 2L * origin.x()
                && (long) back.z() + front.z() == 2L * origin.z();
    }

    /** 摆法与授权参数都须有效。在线、实际工艺、品样和缺口仍由本笔补料重验。 */
    boolean connected(SupplyRoute route) {
        return aligned(route.source(), route.transporter(), route.target())
                && !wet.contains(route.source().instanceId()) && !wet.contains(route.target().instanceId())
                && route.fillTo() >= 1 && route.fillTo() <= 8 && route.reserve() >= 0
                && route.reserve() <= (SILO.equals(route.source().type()) ? 0 : route.sample().maxStackSize());
    }

    /** 首次试送和启用不能抢占另一条线路，也不能挤掉同一出口的收集器。 */
    boolean free(SupplyRoute route) {
        return connected(route) && !transporters.containsKey(route.transporter())
                && !incoming.containsKey(route.target().instanceId())
                && (SILO.equals(route.source().type()) || !occupied(route.source()));
    }

    /** 实送和恢复只认当前许可。未解析成完整线路的坏引用仍参与冲突检查。 */
    boolean unique(SupplyPermit permit) {
        var route = permit.route();
        var source = route.source();
        return !repeatedPermits.contains(permit.id()) && connected(route)
                && supplies(route.transporter()).equals(List.of(permit))
                && incoming.getOrDefault(route.target().instanceId(), Set.of()).size() == 1
                && (SILO.equals(source.type()) || !controllers.containsKey(source.instanceId())
                && outgoing.getOrDefault(source.instanceId(), Set.of()).size() == 1);
    }

    Membership membership(MachineRef silo) {
        return Objects.requireNonNull(silos.get(silo.instanceId()), "单品仓已不在该工坊。");
    }

    Hub hub(MachineRef ref) {
        return Objects.requireNonNull(hubs.get(ref.instanceId()), "中枢已不在该工坊。");
    }

    /**
     * 每个中枢分别计算两类设备的名额，单品仓可排满一行。
     *
     * @param type 入网设备类型
     * @return 该类型的成员上限，包含离线成员
     * @throws IllegalArgumentException 设备不能作为中枢成员时
     */
    static int memberLimit(NamespacedKey type) {
        if (SILO.equals(type)) {
            return 9;
        }
        if (COLLECTOR.equals(type)) {
            return 8;
        }
        throw new IllegalArgumentException("该设备不能接入中枢：" + type);
    }

    /** 离线成员仍占名额。 */
    List<MachineRef> members(MachineRef hub, NamespacedKey type) {
        if (!SILO.equals(type) && !COLLECTOR.equals(type)) {
            return List.of();
        }
        return devices.values().stream().filter(ref -> type.equals(ref.type()))
                .filter(ref -> hub.instanceId().equals(type.equals(SILO)
                        ? membership(ref).hub() : collector(ref).hub()))
                .sorted(BY_POSITION).toList();
    }

    List<MachineRef> sources(MachineRef collector) {
        return bindings.entrySet().stream().filter(e -> collector.instanceId().equals(e.getValue().collector()))
                .map(Map.Entry::getKey).sorted(BY_POSITION).toList();
    }

    /** 收集器选盆同时列出各档，按实际实例与坐标排序，仍只查本地收集范围。 */
    List<MachineRef> nearbyPlanters(MachineRef collector) {
        return bindings.keySet().stream().filter(ref -> inRange(collector, ref, GATHER, HEIGHT))
                .sorted(BY_POSITION).toList();
    }

    List<MachineRef> nearby(MachineRef center, NamespacedKey type) {
        boolean local = PlanterTier.isPlanter(type) || PlanterTier.isPlanter(center.type())
                || processing(type) || processing(center.type());
        return devices.values().stream().filter(ref -> ref.type().equals(type))
                .filter(ref -> inRange(center, ref, local ? GATHER : NETWORK, local ? HEIGHT : RISE))
                .sorted(BY_POSITION).toList();
    }

    /** 只有至少一种实际产品的有效去向命中本次入网的仓，才将该网络纳入报价与退网预览。 */
    boolean uses(MachineRef hub, MachineRef silo) {
        var rules = hub(hub);
        for (var product : PlanterProduct.values()) {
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

    /** 只有中枢、收集器和实仓可入网。加工口即使贴着联网实仓，也没有手动汇收权限。 */
    @Nullable MachineRef network(MachineRef member) {
        if (!member.equals(find(member.instanceId()))) {
            return null;
        }
        if (member.type().equals(HUB)) {
            return member;
        }
        UUID id;
        if (member.type().equals(SILO)) {
            id = membership(member).hub();
        } else if (member.type().equals(COLLECTOR)) {
            id = collector(member).hub();
        } else {
            return null;
        }
        return hubs.containsKey(id) ? find(id) : null;
    }

    /**
     * 在实体域或目标区域识别原样品。只有空报价允许无产品，坏样品不得走默认仓或直送箱桶。
     *
     * @param workshop 当前工坊的在线和待核状态
     * @param items 栽培盆产品身份登记
     * @param planter 本次交付的来源实例
     * @param offer 展示时来自目录，实交时来自本笔事务
     * @param manualHub 仅对本次手动汇收放行的中枢
     * @return 与这份报价对应的唯一线路，包含失效原因
     * @throws IllegalArgumentException 来源不一致或产品无法识别
     */
    Quote quote(IWorkshop workshop, IFoliaItemRegistry items, MachineRef planter, Transfer.@Nullable Offer offer,
                @Nullable UUID manualHub) {
        if (!bindings.containsKey(planter) || !planter.equals(find(planter.instanceId()))
                || offer != null && !planter.equals(offer.ref())) {
            throw new IllegalArgumentException("栽培盆报价与当前物流来源不一致。");
        }
        var product = offer == null ? null : PlanterProduct.identify(items, offer.sample());
        return new Quote(planter, offer, product, path(workshop, planter, product, manualHub));
    }

    /** 面板显示、单品指定和实际交付共用相同的优先级和失效判定。 */
    Path path(IWorkshop workshop, MachineRef planter, @Nullable PlanterProduct product, @Nullable UUID manualHub) {
        var machine = find(binding(planter).collector());
        if (machine == null || !COLLECTOR.equals(machine.type())) {
            return new Path(null, null, null, null, "unassigned", -1, -1);
        }
        var route = collector(machine);
        var hub = network(machine);
        // 分仓网允许只配置单品。空盆尚无路由依据，不能把默认仓或缺仓当作最终去向。
        boolean awaitingProduct = hub != null && product == null && !hub(hub).products().isEmpty();
        var silo = hub == null ? find(route.silo()) : awaitingProduct ? null : selected(hub, hub(hub).route(product));
        if (silo != null && !SILO.equals(silo.type())) {
            silo = null;
        }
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
            } else if (!awaitingProduct && silo == null) {
                reason = hub(hub).route(product) == null ? "unassigned" : "no_silo";
            } else if (!inRange(hub, machine, NETWORK, RISE) || silo != null && !inRange(hub, silo, NETWORK, RISE)) {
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
        return new Path(machine, hub, silo, route.container(), reason, routingRevisions.get(machine.instanceId()),
                hub == null ? -1 : routingRevisions.get(hub.instanceId()));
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
