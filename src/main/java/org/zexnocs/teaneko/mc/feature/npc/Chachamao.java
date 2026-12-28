package org.zexnocs.teaneko.mc.feature.npc;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcDefinition;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcInteraction;
import org.zexnocs.teaneko.mc.core.npc.api.IFoliaNpcRole;

import java.util.Map;

/**
 * 茶茶猫使用同一份声明提供原生人形、可选小头模型和公开简介。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
@Service
public final class Chachamao implements IFoliaNpcRole {
    private static final FoliaNpcDefinition ROLE = new FoliaNpcDefinition(
            "teaneko:chachamao", 1, "npc", "npc.chachamao.name", "teaneko:chachamao", true);

    @Override
    public FoliaNpcDefinition definition() {
        return ROLE;
    }

    /** 只读页面使用原版图标，无资源包时也能完整阅读。 */
    @Override
    public FoliaMenu greet(FoliaNpcInteraction interaction) {
        var text = interaction.messages();
        var card = FoliaMenuButton.named(Material.BOOK, Component.text(text.text("npc.chachamao.greet")),
                text.text("npc.chachamao.intro").lines().map(Component::text).toList());
        return new FoliaMenu(Component.text(text.text(ROLE.nameKey())), 1, Map.of(4, card));
    }
}
