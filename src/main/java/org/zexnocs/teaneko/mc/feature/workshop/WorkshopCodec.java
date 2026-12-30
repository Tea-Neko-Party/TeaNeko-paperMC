package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;

/**
 * 在业务上线和停写核对时使用同一套机器格式与实存校验。解码不访问游戏中的活对象。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class WorkshopCodec {
    private final Map<NamespacedKey, Map<String, Binding>> catalog;

    /** 每种机器只有一个主声明，附加模块可以贡献独立字段。所有冲突在发布目录前检查。 */
    WorkshopCodec(List<IWorkshopRecords> formats) {
        var entries = new HashMap<NamespacedKey, Map<String, Binding>>();
        for (var owner : formats) {
            for (var type : owner.machines()) {
                var fields = new HashMap<String, Binding>();
                for (var format : formats) {
                    format.fields(type).forEach((key, field) -> {
                        if (key.isBlank() || fields.putIfAbsent(key, new Binding(format, field)) != null) {
                            throw new IllegalStateException("工坊记录键为空或重复：" + type + "/" + key);
                        }
                    });
                }
                if (entries.putIfAbsent(type, Map.copyOf(fields)) != null) {
                    throw new IllegalStateException("工坊机型重复声明：" + type);
                }
            }
        }
        catalog = Map.copyOf(entries);
    }

    /** 不允许已注册实物遗漏记录声明，也不能无声地以空机型替代缺少实现的旧档。 */
    void checkMachines(Set<NamespacedKey> machines) {
        if (!machines.equals(catalog.keySet())) {
            throw new IllegalStateException("工坊实物目录与持久记录声明不一致，实物 " + machines
                    + "，记录 " + catalog.keySet());
        }
    }

    private Map<String, Binding> fields(NamespacedKey type) {
        var declared = catalog.get(type);
        if (declared == null) {
            throw new IllegalStateException("未声明持久记录的工坊机型：" + type);
        }
        return declared;
    }

    /** 正式目录中不存在的字段不能按设置或空库存处理。 */
    private Binding binding(NamespacedKey type, String key) {
        var binding = fields(type).get(key);
        if (binding == null) {
            throw new IllegalStateException("未识别的工坊记录类型：" + type + "/" + key);
        }
        return binding;
    }

    /** 按实物类型和字段判定库存，设置和关系可以在离线拆网时单独清理。 */
    @Nullable Class<?> inventoryType(NamespacedKey type, String key) {
        var field = binding(type, key).field();
        return field.empty() == null ? null : field.type();
    }

    /** 编辑器只能新增或更新字段。拆机清理和未绑定在线代次的写入只允许改设置。 */
    boolean changesInventory(MachineRecord before, Map<String, Object> after) {
        return after.entrySet().stream().anyMatch(field ->
                !Objects.equals(before.fields().get(field.getKey()), field.getValue())
                        && inventoryType(before.ref().type(), field.getKey()) != null);
    }

    /** 只在已有可信放置凭证且尚无记录时构造新机。不同实例不共享随机种子或库存。 */
    MachineRecord initial(MachineRef ref) {
        return initial(ref, 1);
    }

    /** 升档盆启用时只沿用旧归属与实例，不能带入其他机器的库存或关系。 */
    private MachineRecord initial(MachineRef ref, long revision) {
        var initial = new HashMap<String, Object>();
        fields(ref.type()).forEach((key, binding) -> {
            var factory = binding.field().initial();
            if (factory != null) {
                initial.put(key, Objects.requireNonNull(factory.get(), "工坊字段工厂未提供初值：" + key));
            }
        });
        return encode(ref, revision, initial);
    }

    /** 两种历史空壳的唯一落地格式。新库存和其余机型不经此入口。 */
    boolean legacyShell(MachineRecord row) {
        return row.revision() == 1 && row.fields().isEmpty() && bodyVersion(row.ref().type()) == 2;
    }

    /** 同主队列以原文作为条件写前提，成功后旧修订不再具备启用资格。 */
    MachineRecord activateShell(MachineRecord row) {
        if (!legacyShell(row)) {
            throw new IllegalStateException("不能将已有工坊库存重新初始化为空盆。");
        }
        return initial(row.ref(), Math.incrementExact(row.revision()));
    }

    /** 仅供旧放置锚按原号续办。先补原机壳记录，限量与实物核验通过后才能建立生产库存。 */
    MachineRecord recoverShell(MachineRef ref) {
        if (bodyVersion(ref.type()) != 2 || !catalog.containsKey(ref.type())) {
            throw new IllegalStateException("此机型没有历史栽培盆空壳。");
        }
        var body = new Body(1, ref.position(), ref.type().asString(), ref.instanceId(), ref.ownerId(), 1, Map.of());
        return new MachineRecord(ref, 1, Map.of(), JSON.writeValueAsString(body));
    }

    private static int bodyVersion(NamespacedKey type) {
        var tier = PlanterTier.find(type);
        return tier != null && tier != PlanterTier.BASIC ? 2 : 1;
    }

    /** 拆除和断点续办都按当时的完整修订核实，不能只检查界面正在显示的一个槽。 */
    boolean removable(MachineRecord row) {
        return row.fields().entrySet().stream().allMatch(entry ->
                binding(row.ref().type(), entry.getKey()).field().removable(entry.getValue()));
    }

    /** 仅在有实际变化时创建新修订，不把读前提计入变化通知。 */
    MachineRecord encode(MachineRef ref, long revision, Map<String, Object> fields) {
        requireFields(ref, fields);
        var nodes = new TreeMap<String, JsonNode>();
        fields.forEach((name, value) -> {
            var type = binding(ref.type(), name).field().type();
            nodes.put(name, JSON.valueToTree(type.cast(value)));
        });
        var body = new Body(bodyVersion(ref.type()), ref.position(), ref.type().asString(), ref.instanceId(),
                ref.ownerId(), revision, nodes);
        return new MachineRecord(ref, revision, fields, JSON.writeValueAsString(body));
    }

    /** 保留读取时的精确原文作为后续条件写前提。 */
    MachineRecord decode(String id, String raw) {
        var body = JSON.readValue(raw, Body.class);
        if (body.revision() < 1 || !id.equals(body.instance().toString())
                || body.fields() == null) {
            throw new IllegalStateException("工坊目录版本或实例异常：" + id);
        }
        var type = Objects.requireNonNull(NamespacedKey.fromString(body.type()));
        var ref = new MachineRef(body.position(), type, body.instance(), body.owner());
        if (body.version() != bodyVersion(type)) {
            if (body.version() == 1 && body.revision() == 1 && body.fields().isEmpty()
                    && catalog.containsKey(type) && raw.equals(JSON.writeValueAsString(body))) {
                return new MachineRecord(ref, 1, Map.of(), raw);
            }
            throw new IllegalStateException("工坊记录版本与实物不符：" + id);
        }
        var fields = new HashMap<String, Object>();
        body.fields().forEach((name, node) -> {
            if (node == null || node.isNull()) {
                throw new IllegalStateException("工坊机器记录为空：" + id + "/" + name);
            }
            var expected = binding(type, name).field().type();
            fields.put(name, JSON.treeToValue(node, expected));
        });
        requireFields(ref, fields);
        return new MachineRecord(ref, body.revision(), fields, raw);
    }

    /** 首次登记和读档使用同一份字段声明，旧账缺项时绝不调用新机工厂。 */
    private void requireFields(MachineRef ref, Map<String, Object> fields) {
        fields(ref.type()).forEach((key, binding) -> {
            if (binding.field().initial() != null && fields.get(key) == null) {
                throw new IllegalStateException("工坊机器缺少必要记录：" + ref.instanceId() + "/" + key);
            }
            var value = fields.get(key);
            if (value != null) {
                binding.owner().validate(ref.type(), key, value);
            }
        });
    }

    /** 离线发现任何已经封存却无法解释的计划都必须停止恢复，不能改判业务拒绝。 */
    void verify(WorkshopJournal.Changes changes, Transfer.Plan plan) {
        if (!supports(changes, plan)) {
            throw new IllegalStateException("工坊交付来源、字段或实际库存与交付计划不符："
                    + changes.identity().request().opId());
        }
    }

    /** 一笔交付只允许一种来源，机器、拆机返还、整笔交付与原手扣件不能混用。 */
    boolean supports(WorkshopJournal.Changes changes, Transfer.Plan plan) {
        try {
            if (WorkshopJournal.EXCHANGE.equals(changes.identity().request().action())) {
                plan.validateExchange();
                return changes.matchesExchange(plan);
            }
            if (WorkshopJournal.DEBIT.equals(changes.identity().request().action())) {
                plan.validateDebit();
                return changes.matchesExchange(plan);
            }
            plan.validateExternal();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        var identity = changes.identity();
        if (identity.request().action().equals(WorkshopReturn.ACTION)) {
            if (identity.system() || changes.removed() != null || !changes.before().isEmpty()
                    || !changes.after().isEmpty() || identity.request().arguments().size() != 1) {
                return false;
            }
            var receipt = WorkshopReturn.decode(identity.request().arguments().getFirst());
            return catalog.containsKey(receipt.ref().type())
                    && receipt.matches(identity.request(), identity.entry(), identity.actor(), plan);
        }
        if (identity.system() || changes.removed() != null || changes.after().size() != 1
                || !changes.before().containsKey(identity.entry().toString())
                || !changes.before().keySet().containsAll(changes.after().keySet())) {
            return false;
        }
        if (plan.endpoint().startsWith("player:")
                ? !plan.endpoint().equals("player:" + identity.actor()) : identity.actor() != null) {
            return false;
        }
        for (var entry : changes.before().entrySet()) {
            var id = entry.getKey();
            var before = decode(id, entry.getValue());
            if (!identity.owner().equals(before.ref().ownerId())) {
                return false;
            }
            var updated = changes.after().get(id);
            if (updated == null) {
                continue;
            }
            var after = decode(id, updated);
            if (!before.ref().equals(after.ref()) || after.revision() != Math.incrementExact(before.revision())
                    || !after.fields().keySet().containsAll(before.fields().keySet())) {
                return false;
            }
            var modified = after.fields().keySet().stream()
                    .filter(key -> !Objects.equals(before.fields().get(key), after.fields().get(key))).toList();
            if (modified.size() != 1) {
                return false;
            }
            String key = modified.getFirst();
            var binding = binding(before.ref().type(), key);
            var request = identity.request();
            if (binding.field().empty() == null || !binding.owner().matchesSource(identity.entry(),
                    before.ref().instanceId(), before.revision(), request)
                    || !binding.owner().matchesTransfer(key, before.fields().get(key), after.fields().get(key),
                    plan, request)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 唯一声明者同时负责该字段的解码和交付规则。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Binding(IWorkshopRecords owner, IWorkshopRecords.Field<?> field) {
        private Binding {
            Objects.requireNonNull(field, "工坊字段声明不能为空。");
        }
    }

    /**
     * 沿用原有机器格式，字段版本与交付协议的版本相互独立。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Body(int version, FoliaBlockPosition position, String type, UUID instance, UUID owner,
                        long revision, Map<String, JsonNode> fields) {
    }
}
