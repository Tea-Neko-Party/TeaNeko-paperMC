package org.zexnocs.teaneko.mc.build;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 按菜单背景原图生成同名独立字体，保留原始 PNG 字节和透明边界。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class MenuSkinResources {
    private static final Pattern BACKGROUND = Pattern.compile("([^/]+)/textures/gui/menu/(.+)\\.png");
    private static final Pattern PREVIEW = Pattern.compile("(^|[./_-])previews?([./_-]|$)");
    private final Map<NamespacedKey, Path> backgrounds = new LinkedHashMap<>();

    /**
     * @param assets 资源包的源 assets 目录
     * @param name 使用正斜杠的相对资源路径
     * @param file 这次文件遍历发现的源文件
     * @return 是否属于菜单背景目录，其他文件交回原物品资源校验
     * @throws IllegalArgumentException 原图越界、属于校样或标识重复
     * @throws IOException 无法核对实际文件位置
     */
    boolean collect(Path assets, String name, Path file) throws IOException {
        var match = BACKGROUND.matcher(name);
        if (!match.matches()) {
            return false;
        }
        var key = FoliaItemModelUtils.parse(match.group(1) + ":" + match.group(2), name);
        if (PREVIEW.matcher(key.value()).find() || !file.toRealPath().startsWith(assets.toRealPath())) {
            throw new IllegalArgumentException("菜单背景必须是资源目录内的正式原图：" + file);
        }
        if (backgrounds.putIfAbsent(key, file) != null) {
            throw new IllegalArgumentException("菜单背景标识重复：" + key);
        }
        return true;
    }

    /**
     * @param documents 资源包生成器统一序列化的字体文档
     * @param files 直接写入资源包的原图
     * @throws IOException PNG 无法读取或解码
     * @throws IllegalArgumentException 原图尺寸错误或没有可见像素
     */
    void generate(Map<String, Object> documents, Map<String, byte[]> files) throws IOException {
        for (var entry : backgrounds.entrySet()) {
            var key = entry.getKey();
            Path file = entry.getValue();
            byte[] bytes = Files.readAllBytes(file);
            var reader = ImageIO.getImageReadersByFormatName("png").next();
            int height;
            int visibleWidth = 0;
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                reader.setInput(input, true, true);
                height = reader.getHeight(0);
                if (reader.getWidth(0) != 176 || height < 35 || height > 125 || (height - 17) % 18 != 0) {
                    throw new IllegalArgumentException("菜单背景宽度应为 176，高度应为 17 加一至六行各 18 像素：" + file);
                }
                var image = reader.read(0);
                // 原版计算前进量时忽略右侧全透明列，不能直接拿画布宽度回移。
                for (int x = image.getWidth() - 1; x >= 0 && visibleWidth == 0; x--) {
                    for (int y = 0; y < height; y++) {
                        if ((image.getRGB(x, y) >>> 24) != 0) {
                            visibleWidth = x + 1;
                            break;
                        }
                    }
                }
            } catch (IOException failure) {
                throw new IOException("无法解码菜单背景 PNG：" + file, failure);
            } finally {
                reader.dispose();
            }
            if (visibleWidth == 0) {
                throw new IllegalArgumentException("菜单背景不能完全透明：" + file);
            }
            String root = "assets/" + key.namespace() + "/";
            String texture = "gui/menu/" + key.value() + ".png";
            files.put(root + "textures/" + texture, bytes);
            // 标题起点 (8,6)，字形顶部为 6 + 7 - ascent。绘图后将正文起点还原到 x=8。
            documents.put(root + "font/menu/" + key.value() + ".json", Map.of("providers", List.of(
                    Map.of("type", "space", "advances", Map.of("\uE001", -8, "\uE003", 8 - (visibleWidth + 1))),
                    Map.of("type", "bitmap", "file", key.namespace() + ":" + texture,
                            "height", height, "ascent", 13, "chars", List.of("\uE002")))));
        }
    }
}
