package org.zexnocs.teaneko.view;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 同源资源清单。以相对路径和每个文件的实际字节为准，不依赖 ZIP 的压缩方式和文件时间。
 *
 * @param fingerprint 含清单格式版本的完整 SHA-256
 * @param hashes 资源路径到内容 SHA-256 的映射，不含服务器专用文件和客户端独有插图
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record ViewAssets(String fingerprint, Map<String, String> hashes) {
    public static final String FILE = "teaneko-assets.index";
    private static final String HEADER = "teaneko-assets-v1\n";
    private static final Pattern ROW = Pattern.compile("([0-9a-f]{64}) (assets/[a-z0-9_.-]+/[a-z0-9_./-]+)");

    /** 保存独立快照，重载和配置协商可以分别读取。 */
    public ViewAssets {
        hashes = Map.copyOf(hashes);
    }

    /**
     * @param files 资源生成器的完整输出
     * @return 按路径排列的清单，使用固定换行符
     */
    public static byte[] index(Map<String, byte[]> files) {
        var text = new StringBuilder(HEADER);
        new TreeMap<>(files).forEach((path, bytes) -> {
            if (path.startsWith("assets/")) {
                text.append(ViewCatalog.digest(bytes)).append(' ').append(path).append('\n');
            }
        });
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * @param bytes 随插件或 Mod 分发的本地清单，不接受远端传入的清单
     * @return 供当前构建的资源协商和文件核验使用的快照
     * @throws IllegalArgumentException 文件残缺、格式不受支持或路径无效
     */
    public static ViewAssets read(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (!text.startsWith(HEADER) || !text.endsWith("\n")) {
            throw new IllegalArgumentException("资源清单版本不受支持或内容残缺。");
        }
        var hashes = new LinkedHashMap<String, String>();
        for (String row : text.substring(HEADER.length()).lines().toList()) {
            var match = ROW.matcher(row);
            if (!match.matches() || row.contains("/../") || row.contains("/./") || row.contains("//")
                    || hashes.putIfAbsent(match.group(2), match.group(1)) != null) {
                throw new IllegalArgumentException("资源清单包含无效或重复的文件。");
            }
        }
        if (hashes.isEmpty()) {
            throw new IllegalArgumentException("资源清单为空。");
        }
        return new ViewAssets(ViewCatalog.digest(bytes), hashes);
    }
}
