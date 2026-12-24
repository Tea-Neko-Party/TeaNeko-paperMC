package org.zexnocs.teaneko.mc.feature.example;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;

/**
 * 在已有草方块上登记的静态标记。基础外观随实物登记和移除，不接管掉落或交互。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
@Component
@FoliaViewModel(value = "example:marker", lift = 1)
public final class MarkerBlock implements IFoliaBlockDefinition {
    /** @return 本实物的类型标识，与展示键独立 */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("example", "plot_marker");
    }

    /** @return 已经存在的载体 */
    @Override
    public Material carrier() {
        return Material.GRASS_BLOCK;
    }

    /** @return 仅供程序登记，无需物品定义 */
    @Override
    public boolean programmaticOnly() {
        return true;
    }
}
