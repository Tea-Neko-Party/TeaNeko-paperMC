package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.Feed;

import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecords.FIELD;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.EMPTY;

/**
 * 加工机主料口。转运只向空闲机器补料，接收时与手投共用验样、余位和逐份排期规则。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.11.0
 * @version MC-1.14.0
 */
@Service
public final class ProcessingInput {
    private final IWorkshop workshop;
    private final IFoliaItemRegistry items;

    /**
     * @param workshop 预览时读取已提交的主料库存
     * @param items 与手工投料共用的物品登记表
     */
    public ProcessingInput(IWorkshop workshop, IFoliaItemRegistry items) {
        this.workshop = workshop;
        this.items = items;
    }

    /**
     * 来料能用于该机时，即使当前不能接收也保留工艺和产物，供机主核对。
     *
     * @param recipe 已登记的加工配方键
     * @param result 对应的单件产物样品
     * @param resultAmount 本工艺每份的实际产量，没有可核工艺时为零
     * @param stored 主料格实存件数，包含在制
     * @param space 本次可接收的件数上限，受阻时为零
     * @param clearance 受出口阻挡时放下整份还需取走的成品件数，其他情况为零
     * @param problem 受阻原因键，允许接收时为空
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.11.0
     * @version MC-1.14.0
     */
    public record Quote(@Nullable NamespacedKey recipe, @Nullable StackSample result, int resultAmount,
                        int stored, int space, int clearance, @Nullable String problem) {
    }

    /**
     * 本次验料选定的实际主料样品只留在加工机内，避免调用方按预览重建库存。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.11.0
     * @version MC-1.14.0
     */
    private record Intake(@Nullable Feed feed, int space, int clearance, @Nullable String problem) {
    }

    /**
     * 在玩家实体域或受料区域查看当前主料格，不预占库存。
     *
     * @param target 受料机
     * @param incoming 来源的单件品样
     * @return 当前工艺、主料余位和同一次验料得到的出口缺口
     */
    public Quote inspect(MachineRef target, StackSample incoming) {
        if (ProcessingProduct.wet(workshop, target)) {
            return new Quote(null, null, 0, 0, 0, 0, "mismatch");
        }
        var stock = workshop.read(target, FIELD, ProcessingStock.class, EMPTY);
        var intake = assess(target, incoming, stock, System.currentTimeMillis());
        var feed = intake.feed();
        return new Quote(feed == null ? null : feed.recipe().id(), feed == null ? null : feed.result(),
                feed == null ? 0 : feed.recipe().amount, stock.inputCount(), intake.space(), intake.clearance(),
                intake.problem());
    }

    /**
     * 在交付区域重读同笔草稿，按已确认工艺补齐缺口并排定首份。来源必须在同一笔操作中扣除相同件数。
     *
     * @param edit 已绑定受料机修订和加载代次的工坊操作
     * @param target 受料机
     * @param incoming 来源实物的单件品样
     * @param recipe 机主选定的加工配方键
     * @param fillTo 主料格补到的件数，限一至八件
     * @param available 按来源实存、留量和试送限制确定的可取件数
     * @return 写入草稿的主料增量，拒绝或已备足时为零
     */
    public int receive(IWorkshopEdit edit, MachineRef target, StackSample incoming, NamespacedKey recipe,
                       int fillTo, int available) {
        if (fillTo < 1 || fillTo > ProcessingStock.LIMIT || available < 1
                || target.type().equals(ProcessingRecipe.Machines.EXTRACTOR)
                && edit.read(target, IndustryRecords.FIELD, IndustryStock.class,
                IndustryStock.initial(target.type())).line() != IndustryStock.Line.DRY) {
            return 0;
        }
        var stock = edit.read(target, FIELD, ProcessingStock.class, EMPTY);
        long now = System.currentTimeMillis();
        var intake = assess(target, incoming, stock, now);
        var feed = intake.feed();
        if (feed == null || !feed.recipe().id().equals(recipe)) {
            return 0;
        }
        int amount = Math.min(available, Math.min(fillTo - stock.inputCount(), intake.space()));
        if (amount <= 0) {
            return 0;
        }
        edit.write(target, FIELD, stock.accept(feed, amount, now));
        return amount;
    }

    /** 旧闲料须先取回。自动线在制时等待，出口堵塞或首份放不下时不扣来源。 */
    private Intake assess(MachineRef target, StackSample incoming, ProcessingStock stock, long now) {
        ItemStack input;
        ProcessingRecipe recipe;
        try {
            input = ProcessingProduct.restore(incoming);
            recipe = ProcessingRecipe.identify(target.type(), input, items);
        } catch (IllegalArgumentException invalid) {
            return new Intake(null, 0, 0, "mismatch");
        }
        if (recipe == null) {
            return new Intake(null, 0, 0, "mismatch");
        }
        var existing = stock.feed();
        boolean same = existing != null && existing.matches(recipe, input);
        var feed = same ? existing : Feed.of(recipe, incoming, stock.product());
        if (stock.legacyInput() && stock.available() > 0) {
            return new Intake(feed, 0, 0, "legacy_input");
        }
        if (existing != null && !same) {
            return new Intake(feed, 0, 0, "mismatch");
        }
        int clearance = stock.clearance(feed);
        if (clearance > 0) {
            return new Intake(feed, 0, clearance, "blocked");
        }
        if (stock.remaining() > 0) {
            return new Intake(feed, 0, 0, "busy");
        }
        if (!stock.editableAt(now)) {
            return new Intake(feed, 0, 0, "recheck");
        }
        int space = stock.inputSpace(feed);
        return new Intake(feed, space, 0, space == 0 ? "sink_full" : null);
    }
}
