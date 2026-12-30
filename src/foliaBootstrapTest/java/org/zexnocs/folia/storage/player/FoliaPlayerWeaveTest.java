package org.zexnocs.folia.storage.player;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.zexnocs.folia.storage.FoliaTestWeaver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通过独立引导的真实转换器检查第 31 构建的方法调用顺序。只读取转换后的类，不启动游戏或改动测试注册表。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class FoliaPlayerWeaveTest {
    private static final String PACKETS = "net.minecraft.server.network.ServerGamePacketListenerImpl";
    private static final String PLAYER = "net.minecraft.server.level.ServerPlayer";
    private static final String LIVING = "net.minecraft.world.entity.LivingEntity";
    private static final String ARROW = "net.minecraft.world.entity.projectile.arrow.AbstractArrow";
    private static final String GIVE = "net.minecraft.server.commands.GiveCommand";
    private static final String INVENTORY = "net.minecraft.world.entity.player.Inventory";
    private static final String EQUIPMENT = "net.minecraft.world.entity.EntityEquipment";
    private static final String CRAFT = "org.bukkit.craftbukkit.inventory.CraftInventoryPlayer";
    private static final String REGION = "io.papermc.paper.threadedregions.RegionizedWorldData";
    private static final String CONNECTION = "net.minecraft.network.Connection";
    private static final Map<String, ClassNode> WOVEN = new HashMap<>();

    /** 将 Mixin 的静态状态、服务发现和类型解析都留在本次短期加载器内。 */
    @BeforeAll
    static void transform() throws Throwable {
        var targets = Map.of(PACKETS, "FoliaPlayerPacketMixin", PLAYER, "FoliaPlayerEntityMixin",
                LIVING, "FoliaPlayerLivingMixin", ARROW, "FoliaPlayerArrowMixin", GIVE, "FoliaPlayerGiveMixin",
                INVENTORY, "FoliaPlayerInventoryMixin", REGION, "FoliaPlayerRegionMixin",
                CONNECTION, "FoliaConnectionMixin", EQUIPMENT, "FoliaPlayerEquipmentMixin",
                CRAFT, "FoliaPlayerCraftInventoryMixin");
        FoliaTestWeaver.transform(targets).forEach((name, bytes) -> {
            var node = new ClassNode();
            new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            WOVEN.put(name, node);
        });
    }

    @Test
    void guardsTheSeparateOffhandTickAndBothDirectEquipmentWriters() {
        assertTrue(calls(EQUIPMENT, "tick").contains("teaneko$tickOffhand"));
        ordered(calls(EQUIPMENT, "teaneko$tickOffhand"), "holdsOffhand", "inventoryTick");
        assertTrue(calls(CRAFT, "setItemInOffHand").contains("teaneko$equipment"));
        var slots = calls(CRAFT, "setItem");
        assertTrue(slots.contains("teaneko$equipment"));
        assertTrue(slots.contains("teaneko$setSlot"));
        ordered(calls(CRAFT, "teaneko$equipment"), "holdsOffhand", "set");
    }

    @Test
    void keepsBothCommandPathsAndChecksGiftsAtTheScheduledCallback() {
        for (var command : List.of("performUnsignedChatCommand", "performSignedChatCommand")) {
            var path = calls(PACKETS, command);
            assertFalse(path.stream().anyMatch(name -> name.contains("teaneko$")));
            ordered(path, "parseCommand", "performCommand");
        }
        ordered(calls(PACKETS, "performSignedChatCommand"), "collectSignedArguments", "performCommand");
        ordered(calls(GIVE, "giveItem"), "teaneko$give", "track", "sendFeedback");
        assertTrue(calls(GIVE, "teaneko$give").contains("scheduleOrExecute"));
        ordered(calls(GIVE, "lambda$giveItem$0"), "add", "createItemStackToDrop");
    }

    @Test
    void leavesHitTimingAndArrowResultToVanillaAndStopsBeforeDeathDrops() {
        for (var type : List.of(PLAYER, LIVING)) {
            assertFalse(calls(type, "hurtServer").stream().anyMatch(name -> name.contains("teaneko$")));
        }
        ordered(calls(LIVING, "hurtServer"), "actuallyHurt", "checkTotemDeathProtection", "die");
        ordered(calls(ARROW, "onHitEntity"), "hurtOrSimulate", "deflect", "spawnAtLocation");
        ordered(calls(PLAYER, "die"), "teaneko$death", "getContents", "callPlayerDeathEvent");
        assertTrue(calls(INVENTORY, "getSelectedItem").contains("teaneko$hand"));
        assertFalse(calls(INVENTORY, "save").contains("getSelectedItem"));
    }

    @Test
    void keepsDisconnectRemovalAndTicketCleanupInOneBranch() {
        ordered(calls(REGION, "tickConnections"), "teaneko$keep", "handleDisconnection", "removeConnection",
                "cleanUpConnection", "teaneko$tick");
        assertEquals(2, Collections.frequency(calls(CONNECTION, "tick"), "teaneko$disconnect"));
        ordered(calls(CONNECTION, "teaneko$disconnect"), "deferDisconnect", "handleDisconnection");
        assertTrue(calls(REGION, "teaneko$keep").contains("deferDisconnect"));
        assertTrue(calls(REGION, "teaneko$tick").contains("deferDisconnect"));
        var disconnect = calls(PACKETS, "onDisconnect");
        assertFalse(disconnect.stream().anyMatch(name -> name.contains("teaneko$")));
        ordered(disconnect, "removePlayerFromWorld", "onDisconnect");
        ordered(calls(PACKETS, "removePlayerFromWorld"), "remove", "addTicketAtLevel");
        ordered(calls(REGION, "cleanUpConnection"), "removeTicketAtLevel", "resumeFlushing");
    }

    @Test
    void correctsHeldSlotAndBothPredictedBlocksAfterNativeAcknowledgement() {
        ordered(calls(PACKETS, "handleSetCarriedItem"), "getSlot", "teaneko$select", "setSelectedSlot");
        ordered(calls(PACKETS, "teaneko$select"), "getSelectedSlot", "ClientboundSetHeldSlotPacket", "send");
        ordered(calls(PACKETS, "handleUseItemOn"), "ackBlockChangesUpTo", "isTickThreadFor",
                "isWithinBlockInteractionRange", "teaneko$place", "teaneko$useItemOn");
        ordered(calls(PACKETS, "teaneko$useItemOn"), "sequence", "useItemOn");
        ordered(calls(PACKETS, "teaneko$place"), "ClientboundBlockUpdatePacket", "send", "relative",
                "ClientboundBlockUpdatePacket", "send", "cancel");
        ordered(calls(PACKETS, "handleUseItem"), "ackBlockChangesUpTo", "teaneko$use", "useItem");
        ordered(calls(PACKETS, "teaneko$action"), "ackBlockChangesUpTo", "isTickThreadFor", "send", "cancel");
    }

    /** 保留构造器所属类型和实际调用顺序，忽略 Mixin 按加载顺序生成的前缀。 */
    private static List<String> calls(String type, String method) {
        var names = new ArrayList<String>();
        for (var member : WOVEN.get(type).methods) {
            if (!member.name.equals(method) && !member.name.endsWith("$" + method)) {
                continue;
            }
            for (var instruction : member.instructions) {
                if (instruction instanceof MethodInsnNode call) {
                    int prefix = call.name.indexOf("teaneko$");
                    if (call.name.equals("<init>")) {
                        names.add(call.owner.substring(call.owner.lastIndexOf('/') + 1));
                    } else {
                        names.add(prefix < 0 ? call.name : call.name.substring(prefix));
                    }
                }
            }
        }
        assertFalse(names.isEmpty(), type + "." + method);
        return names;
    }

    private static void ordered(List<String> calls, String... expected) {
        int start = 0;
        for (String name : expected) {
            int index = calls.subList(start, calls.size()).indexOf(name);
            assertTrue(index >= 0, () -> "实际调用顺序中缺少 " + name + "，已找到 " + calls);
            start += index + 1;
        }
    }
}
