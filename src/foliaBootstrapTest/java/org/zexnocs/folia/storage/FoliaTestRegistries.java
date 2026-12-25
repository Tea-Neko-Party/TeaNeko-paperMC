package org.zexnocs.folia.storage;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;

/**
 * 在同一测试进程中只为 #31 的原生物品绑定一次默认组件。持有者由首次使用的隔离测试初始化。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaTestRegistries {
    static final HolderLookup.Provider REGISTRIES;

    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        REGISTRIES = VanillaRegistries.createWorldLookup();
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(REGISTRIES).forEach(entry -> entry.apply());
    }

    private FoliaTestRegistries() {
    }
}
