package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Access;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 中枢一次查货所见的实仓。成员保留离线位置，可用行只含原入网凭证及同一修订的库存。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
record HubStock(List<Access> members, List<Row> available, int total) {
    HubStock {
        members = List.copyOf(members);
        available = List.copyOf(available);
    }

    /**
     * 单仓报价的前像，确认时仍须核对实物、凭证与修订。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Row(Access access, long revision, long epoch, SiloStock stock) {
    }

    /**
     * 同品实仓及其总库存和余位，保持首仓出现的顺序。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Group(StackSample sample, List<Row> rows, int amount, int room) {
        Group {
            rows = List.copyOf(rows);
        }
    }

    /**
     * 沿用已按实例去重、按位置排序的成员目录。跨修订读取的仓本帧不可选，不发新票。
     *
     * @param hub 现场中枢
     * @param routes 本帧网络目录
     * @param workshop 工坊实存
     * @param storage 单品仓授权入口
     * @return 无需还原物品即可读取总量的库存快照
     */
    static HubStock capture(MachineRef hub, NetworkRoutes routes, IWorkshop workshop, SiloAccess storage) {
        var members = routes.members(hub, SILO).stream()
                .map(silo -> new Access(hub, silo, routes.membership(silo))).toList();
        var available = new ArrayList<Row>();
        int total = 0;
        for (var access : members) {
            var silo = access.silo();
            long revision = workshop.revision(silo);
            long epoch = workshop.loadEpoch(silo);
            if (epoch < 0 || revision < 0 || !storage.allowed(access)) {
                continue;
            }
            var stock = workshop.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
            if (revision == workshop.revision(silo) && epoch == workshop.loadEpoch(silo)) {
                available.add(new Row(access, revision, epoch, stock));
                total += stock.amount();
            }
        }
        return new HubStock(members, available, total);
    }

    /**
     * 仅在玩家实体域按完整组件合组。每仓还原一次，取空留品仍计余位，未定品仓不摊入任何组。
     *
     * @return 不持有 Bukkit 物品的分组
     */
    List<Group> groups() {
        var samples = new LinkedHashMap<Row, ItemStack>();
        for (var row : available) {
            var sample = row.stock().sample();
            if (sample != null) {
                samples.put(row, sample.item(1));
            }
        }
        var result = new ArrayList<Group>();
        while (!samples.isEmpty()) {
            var first = samples.pollFirstEntry();
            var sample = first.getValue();
            var rows = new ArrayList<Row>();
            rows.add(first.getKey());
            var rest = samples.entrySet().iterator();
            while (rest.hasNext()) {
                var other = rest.next();
                var item = other.getValue();
                if (sample.getMaxStackSize() == item.getMaxStackSize() && sample.isSimilar(item)) {
                    rows.add(other.getKey());
                    rest.remove();
                }
            }
            int amount = rows.stream().mapToInt(row -> row.stock().amount()).sum();
            int capacity = rows.stream().mapToInt(row -> row.stock().limit()).sum();
            result.add(new Group(Objects.requireNonNull(first.getKey().stock().sample()), rows, amount,
                    capacity - amount));
        }
        return List.copyOf(result);
    }
}
