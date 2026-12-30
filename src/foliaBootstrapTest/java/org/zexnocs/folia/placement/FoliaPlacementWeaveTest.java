package org.zexnocs.folia.placement;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.zexnocs.folia.storage.FoliaTestWeaver;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 使用真实 #31 转换器确认原事件与实效之间的保护顺序，单格和多格放置均只分发一次。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
final class FoliaPlacementWeaveTest {
    /** #31 的桶和活塞存在忽略写失败的分支，必须在消耗、移动或掉落前整体拒绝。 */
    @Test
    void rejectsRefillsBeforeWorldCaptureBucketConsumptionAndPistonDrops() throws Throwable {
        var level = "net.minecraft.world.level.Level";
        var chunk = "net.minecraft.world.level.chunk.LevelChunk";
        var bucket = "net.minecraft.world.item.BucketItem";
        var powder = "net.minecraft.world.item.SolidBucketItem";
        var piston = "net.minecraft.world.level.block.piston.PistonBaseBlock";
        var woven = FoliaTestWeaver.transform(Map.of(level, "FoliaContainerLevelMixin",
                chunk, "FoliaContainerChunkMixin", bucket, "FoliaBucketRefillMixin",
                powder, "FoliaSolidBucketPlacementMixin", piston, "FoliaPistonRefillMixin"));
        var world = instructions(woven.get(level), "setBlock");
        assertTrue(world.indexOf("teaneko$replace") >= 0
                && world.indexOf("teaneko$replace") < world.indexOf("captureTreeGeneration"));
        var direct = instructions(woven.get(chunk), "setBlockState");
        assertTrue(direct.indexOf("teaneko$state") >= 0
                && direct.indexOf("teaneko$state") < direct.indexOf("setBlockState"));
        var fluid = instructions(woven.get(bucket), "emptyContents");
        assertTrue(fluid.contains("teaneko$dispense")
                && fluid.indexOf("callPlayerBucketEmptyEvent") < fluid.indexOf("teaneko$empty")
                && fluid.indexOf("teaneko$empty") < fluid.indexOf("environmentAttributes"));
        var snow = instructions(woven.get(powder), "emptyContents");
        assertTrue(snow.indexOf("teaneko$powder") >= 0
                && snow.indexOf("teaneko$powder") < snow.indexOf("setBlockAndUpdate"));
        var move = instructions(woven.get(piston), "moveBlocks");
        assertTrue(move.indexOf("callEvent") < move.indexOf("teaneko$destinations")
                && move.indexOf("teaneko$destinations") < move.indexOf("dropResources"));
    }

    /** 这些原生分支会忽略写入失败，需在首次扣物或移除源方块之前保留原物。 */
    @Test
    void protectsIgnitionDispenserPlacementAndEggAfterResolvingTheirActualTargets() throws Throwable {
        var fire = "net.minecraft.world.item.FireChargeItem";
        var flint = "net.minecraft.world.item.FlintAndSteelItem";
        var dispenser = "net.minecraft.core.dispenser.FlintAndSteelDispenseItemBehavior";
        var head = "net.minecraft.core.dispenser.DispenseItemBehavior$7";
        var pumpkin = "net.minecraft.core.dispenser.DispenseItemBehavior$8";
        var egg = "net.minecraft.world.level.block.DragonEggBlock";
        var woven = FoliaTestWeaver.transform(Map.of(fire, "FoliaFireRefillMixin", flint, "FoliaFireRefillMixin",
                dispenser, "FoliaFlintDispenserRefillMixin", head, "FoliaGolemRefillMixin",
                pumpkin, "FoliaGolemRefillMixin", egg, "FoliaDragonEggRefillMixin"));
        for (var item : List.of(fire, flint)) {
            var use = instructions(woven.get(item), "useOn");
            int check = use.indexOf("teaneko$fireDestination");
            assertTrue(use.lastIndexOf("canLight") < check && check < use.indexOf("callBlockIgniteEvent"));
        }
        var ignite = instructions(woven.get(dispenser), "execute");
        int check = ignite.indexOf("teaneko$igniteDestination");
        assertTrue(ignite.indexOf("canBePlacedAt") < check && check < ignite.indexOf("setBlockAndUpdate")
                && check < ignite.indexOf("hurtAndBreak"));
        for (var item : List.of(head, pumpkin)) {
            var place = instructions(woven.get(item), "execute");
            int target = place.indexOf("teaneko$golemDestination");
            assertTrue(place.indexOf("handleBlockDispenseEvent") < target && target < place.indexOf("setBlockAndUpdate")
                    && target < place.indexOf("shrink") && target < place.indexOf("dispenseEquipment"));
        }
        var move = instructions(woven.get(egg), "teleport");
        int target = move.indexOf("teaneko$eggDestination");
        assertTrue(move.lastIndexOf("getToBlock") < target && target < move.indexOf("levelEvent")
                && target < move.indexOf("removeBlock"));
    }

    @Test
    void hooksTheFinalInteractDecisionAndBothNativePlacementPaths() throws Throwable {
        var mode = "net.minecraft.server.level.ServerPlayerGameMode";
        var events = "org.bukkit.craftbukkit.event.CraftEventFactory";
        var item = "net.minecraft.world.item.BlockItem";
        var stack = "net.minecraft.world.item.ItemStack";
        var woven = FoliaTestWeaver.transform(Map.of(mode, "FoliaContainerBreakMixin",
                events, "FoliaPlacementEventMixin", item, "FoliaBlockItemMixin", stack, "FoliaPlacementStackMixin"));
        var path = instructions(woven.get(mode), "useItemOn");
        assertEquals(1, path.stream().filter("callPlayerInteractEvent"::equals).count());
        int callback = path.indexOf("teaneko$interaction");
        assertTrue(path.indexOf("callPlayerInteractEvent") < callback && callback < path.indexOf("firedInteract"));
        assertTrue(path.indexOf("useOn") > callback && path.indexOf("useOn") < path.indexOf("teaneko$useStack"));
        var debit = instructions(woven.get(stack), "useOn");
        assertTrue(debit.lastIndexOf("setCount") < debit.indexOf("teaneko$single")
                && debit.indexOf("teaneko$single") < debit.indexOf("callBlockPlaceEvent")
                && debit.indexOf("callBlockPlaceEvent") < debit.indexOf("canBuild")
                && debit.indexOf("revertPlace") < debit.indexOf("teaneko$commitCount")
                && debit.indexOf("teaneko$commitCount") < debit.indexOf("onPlace"));
        var dig = instructions(woven.get(mode), "handleBlockBreakAction");
        assertTrue(dig.indexOf("teaneko$damage") < dig.indexOf("teaneko$noMining")
                && dig.indexOf("teaneko$noMining") < dig.indexOf("destroyPos"));
        var destroy = instructions(woven.get(mode), "destroyBlock");
        assertTrue(destroy.indexOf("teaneko$dispatch") < destroy.indexOf("playerWillDestroy")
                && destroy.indexOf("playerWillDestroy") < destroy.indexOf("teaneko$remove")
                && destroy.indexOf("teaneko$remove") < destroy.indexOf("teaneko$removed")
                && destroy.indexOf("teaneko$removed") < destroy.indexOf("teaneko$mineBlock"));
        // 载体战利品和邻格连锁掉落是两次不同的读取，合并拦截会吞掉失去支撑的地毯。
        assertTrue(destroy.indexOf("teaneko$mineBlock") < destroy.indexOf("teaneko$carrierDrops")
                && destroy.indexOf("teaneko$carrierDrops") < destroy.indexOf("playerDestroy")
                && destroy.indexOf("playerDestroy") < destroy.indexOf("isDropItems")
                && destroy.indexOf("isDropItems") < destroy.indexOf("teaneko$secondaryDrops"));
        for (var entry : Map.of("callBlockPlaceEvent", "teaneko$single",
                "callBlockMultiPlaceEvent", "teaneko$multiple").entrySet()) {
            var dispatch = instructions(woven.get(events), entry.getKey());
            assertEquals(1, dispatch.stream().filter(entry.getValue()::equals).count());
            assertTrue(!dispatch.contains("callEvent"));
        }
        var use = instructions(woven.get(item), "useOn");
        var placement = instructions(woven.get(item), "place");
        int guard = placement.indexOf("teaneko$footprint");
        assertTrue(placement.indexOf("getPlacementState") >= 0 && placement.indexOf("getPlacementState") < guard
                && guard < placement.indexOf("placeBlock"));
        assertTrue(use.indexOf("place") >= 0 && use.indexOf("place") < use.indexOf("teaneko$placementOnly")
                && use.indexOf("teaneko$placementOnly") < use.indexOf("useOn"));
    }

    private static List<String> instructions(byte[] bytes, String name) {
        var type = new ClassNode();
        new ClassReader(bytes).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        var names = new ArrayList<String>();
        for (var method : type.methods) {
            if (!method.name.equals(name)) {
                continue;
            }
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call) {
                    int prefix = call.name.indexOf("teaneko$");
                    names.add(prefix < 0 ? call.name : call.name.substring(prefix));
                } else if (instruction instanceof FieldInsnNode field) {
                    names.add(field.name);
                }
            }
        }
        return names;
    }
}
