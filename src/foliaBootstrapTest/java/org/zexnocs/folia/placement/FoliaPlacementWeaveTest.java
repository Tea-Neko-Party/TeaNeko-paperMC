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
 * 使用真实 #31 转换器确认选面插在原事件返回与保存判定之间，单格和多格均只分发一次。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class FoliaPlacementWeaveTest {
    @Test
    void hooksTheFinalInteractDecisionAndBothNativePlacementPaths() throws Throwable {
        var mode = "net.minecraft.server.level.ServerPlayerGameMode";
        var events = "org.bukkit.craftbukkit.event.CraftEventFactory";
        var item = "net.minecraft.world.item.BlockItem";
        var woven = FoliaTestWeaver.transform(Map.of(mode, "FoliaContainerBreakMixin",
                events, "FoliaPlacementEventMixin", item, "FoliaBlockItemMixin"));
        var path = instructions(woven.get(mode), "useItemOn");
        assertEquals(1, path.stream().filter("callPlayerInteractEvent"::equals).count());
        int callback = path.indexOf("teaneko$interaction");
        assertTrue(path.indexOf("callPlayerInteractEvent") < callback && callback < path.indexOf("firedInteract"));
        for (var entry : Map.of("callBlockPlaceEvent", "teaneko$single",
                "callBlockMultiPlaceEvent", "teaneko$multiple").entrySet()) {
            var dispatch = instructions(woven.get(events), entry.getKey());
            assertEquals(1, dispatch.stream().filter(entry.getValue()::equals).count());
            assertTrue(!dispatch.contains("callEvent"));
        }
        var use = instructions(woven.get(item), "useOn");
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
