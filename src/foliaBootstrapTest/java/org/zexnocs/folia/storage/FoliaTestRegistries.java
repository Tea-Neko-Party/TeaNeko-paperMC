package org.zexnocs.folia.storage;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;

/**
 * 在同一测试进程中为存储与放置测试共享 #31 的原生注册表，只绑定一次物品默认组件。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
public final class FoliaTestRegistries {
    public static final HolderLookup.Provider REGISTRIES;

    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        REGISTRIES = VanillaRegistries.createWorldLookup();
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(REGISTRIES).forEach(entry -> entry.apply());
    }

    private FoliaTestRegistries() {
    }
}
