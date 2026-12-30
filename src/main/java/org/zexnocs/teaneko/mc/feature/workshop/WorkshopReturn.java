package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * 新版实物拆除的不可变依据。区块、退役原号、领取请求和待领行共用同一规范原文。
 * 只有生存模式包含单件样品。创造没有可兑现的权利，两种记录都不能降格为旧版无来源标记。
 *
 * @param archive 存档世代
 * @param ref 原机器及其位置
 * @param revision 拆机锁定的原修订
 * @param removal 退役原号
 * @param actor 实际拆机者
 * @param sample 生存返还的单件样品，创造为 null
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
record WorkshopReturn(UUID archive, MachineRef ref, long revision, UUID removal, UUID actor,
                      @Nullable StackSample sample) {
    static final String ACTION = "workshop.return";
    static final String PREFIX = "remove2|";

    WorkshopReturn {
        Objects.requireNonNull(archive);
        Objects.requireNonNull(removal);
        if (!ref.ownerId().equals(actor) || revision < 1) {
            throw new IllegalArgumentException("拆机人与放置人不符或机器修订无效。");
        }
    }

    /** 只写 ASCII，受原版区块字符串的无符号短整型长度约束。 */
    String encode() {
        var position = ref.position();
        String text = PREFIX + archive + "|" + position.worldId() + "|" + position.x() + "|" + position.y()
                + "|" + position.z() + "|" + ref.type() + "|" + ref.instanceId() + "|" + ref.ownerId()
                + "|" + removal + "|" + revision + "|" + actor + "|"
                + (sample == null ? "creative" : "survival|" + sample.maxStackSize() + "|" + sample.encoded());
        String encoded = text + "|" + WorkshopEncoding.digest(text);
        if (encoded.length() > 65535) {
            throw new IllegalArgumentException("拆机凭据超过区块字符串上限。");
        }
        return encoded;
    }

    /** 离线只解析规范字符串与样品编码。物品组件由玩家执行域在准入及实交前另行核对。 */
    static WorkshopReturn decode(String raw) {
        var parts = raw.split("[|]", -1);
        boolean creative = parts.length == 14 && parts[12].equals("creative");
        if ((!creative && !(parts.length == 16 && parts[12].equals("survival"))) || !parts[0].equals("remove2")) {
            throw new IllegalArgumentException("拆机凭据的模式或字段数无效。");
        }
        var type = NamespacedKey.fromString(parts[6]);
        if (type == null) {
            throw new IllegalArgumentException("拆机凭据缺少有效机型。");
        }
        var position = new FoliaBlockPosition(UUID.fromString(parts[2]), Integer.parseInt(parts[3]),
                Integer.parseInt(parts[4]), Integer.parseInt(parts[5]));
        var ref = new MachineRef(position, type, UUID.fromString(parts[7]), UUID.fromString(parts[8]));
        var sample = creative ? null : new StackSample(1,
                Base64.getEncoder().encodeToString(Base64.getDecoder().decode(parts[14])), Integer.parseInt(parts[13]));
        var receipt = new WorkshopReturn(UUID.fromString(parts[1]), ref, Long.parseLong(parts[10]),
                UUID.fromString(parts[9]), UUID.fromString(parts[11]), sample);
        if (!receipt.encode().equals(raw)) {
            throw new IllegalArgumentException("拆机凭据的身份、样品或摘要不一致。");
        }
        return receipt;
    }

    /** 领取号独立于退役号，确定未交付后下一次本人尝试才允许换号。 */
    WorkshopRequest request(UUID operation) {
        if (sample == null || removal.equals(operation)) {
            throw new IllegalArgumentException("该拆机凭据没有返还权或领取号与退役号相同。");
        }
        return WorkshopRequest.of(operation, ACTION, encode());
    }

    /** 只接受本人的储物格净增加原样一件。槽域、前后组件和数量上限由交付计划本身校验。 */
    boolean matches(WorkshopRequest request, UUID entry, @Nullable UUID player, Transfer.Plan plan) {
        return sample != null && actor.equals(player) && ref.instanceId().equals(entry)
                && request.equals(request(request.opId())) && plan.endpoint().equals("player:" + actor)
                && plan.amount() == 1 && plan.slots().size() == 1 && sample.equals(plan.slots().getFirst().after())
                && plan.slots().getFirst().afterCount() == plan.slots().getFirst().beforeCount() + 1;
    }

    /** 权利只允许从原文变为某一领取号独占，再回到原文或删除。 */
    String held(UUID operation) {
        return "held|" + operation + "|" + encode();
    }
}
