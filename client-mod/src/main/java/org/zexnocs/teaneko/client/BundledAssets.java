package org.zexnocs.teaneko.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.zexnocs.teaneko.view.ViewAssets;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

/**
 * 只信任本 Mod 自带的清单。准备阶段校验实际分发的文件和当前资源栈，配置回调只读取最终指纹。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class BundledAssets {
    private BundledAssets() {
    }

    /**
     * 不把其他包恰好补齐的文件当成自带文件。若玩家覆盖了其中一项，仍允许服务器正常推包。
     *
     * @param manager 当前重载正在准备的资源栈
     * @return 清单及全部有效文件一致时的指纹，不一致时为空串
     * @throws IOException 本地文件损坏或读取失败
     */
    static String verify(ResourceManager manager) throws IOException {
        var mod = FabricLoader.getInstance().getModContainer("teaneko_render").orElseThrow();
        var index = mod.findPath(ViewAssets.FILE).orElseThrow();
        var assets = ViewAssets.read(Files.readAllBytes(index));
        for (var entry : assets.hashes().entrySet()) {
            var path = entry.getKey();
            var file = mod.findPath(path).orElseThrow();
            try (var input = Files.newInputStream(file)) {
                if (!entry.getValue().equals(digest(input))) {
                    return "";
                }
            }
            int separator = path.indexOf('/', "assets/".length());
            var id = Identifier.fromNamespaceAndPath(path.substring("assets/".length(), separator),
                    path.substring(separator + 1));
            var effective = manager.getResource(id);
            if (effective.isEmpty()) {
                return "";
            }
            try (var input = effective.get().open()) {
                if (!entry.getValue().equals(digest(input))) {
                    return "";
                }
            }
        }
        return assets.fingerprint();
    }

    /** 外部覆盖包中的单文件也必须受尺寸限制，超限时放弃免包资格。 */
    private static String digest(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(16 * 1024 * 1024 + 1);
        if (bytes.length > 16 * 1024 * 1024) {
            throw new IOException("客户端同源资源文件过大。");
        }
        return ViewCatalog.digest(bytes);
    }
}
