package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 用实际登记的种袋、文案和亲本验证规则，输出原图清单摘要及供客户端构建的原版播种材料。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
final class HybridRulesVerifier {
    private HybridRulesVerifier() {
    }

    /**
     * @param args 原图根、构建临时目录和原版播种材料清单的输出路径
     * @throws IllegalArgumentException 构建渠道、原图或原版播种材料登记无效
     * @throws IllegalStateException 配对概率不守恒或缺少原版播种材料
     * @throws IOException 无法读取原图或写入清单
     * @throws NoSuchAlgorithmException 运行环境不提供 SHA-256
     */
    public static void main(String[] args) throws IOException, NoSuchAlgorithmException {
        var rules = HybridFile.bundled();
        if (!rules.channel().equals(System.getProperty("teaneko.hybrid.channel", "official"))) {
            throw new IllegalArgumentException("育种配置与指定构建渠道不一致，请检查 hybridChannel。");
        }
        var root = Path.of(args[0]).toRealPath();
        var images = new TreeMap<String, String>();
        var starters = new TreeSet<String>();
        var digest = MessageDigest.getInstance("SHA-256");
        var hex = HexFormat.of();
        var crops = new NekoCrops(new CropLabels(args[1]));
        try (var breeding = new CropBreeding(List.of(crops))) {
            var types = crops.species();
            for (int i = 0; i < types.size(); i++) {
                var species = types.get(i);
                // 旧作物由代码登记，通用作物取自配置。客户端只需要实际能播种的原版物品键。
                var starter = species.starter();
                if (starter != null) {
                    var key = starter.getKey().asString();
                    if (!key.matches("minecraft:[a-z0-9_./-]+") || !starters.add(key)) {
                        throw new IllegalArgumentException("原版播种材料标识无效或重复：" + key);
                    }
                }
                var model = species.form().normalModel();
                var path = model.getNamespace() + "/textures/item/" + model.getKey() + "/7.png";
                var source = root.resolve(path).toRealPath();
                if (!source.startsWith(root)) {
                    throw new IllegalArgumentException("育种原图超出指定目录：" + path);
                }
                var bytes = Files.readAllBytes(source);
                var image = ImageIO.read(new ByteArrayInputStream(bytes));
                if (image == null || image.getWidth() != 16 || image.getHeight() != 16) {
                    throw new IllegalArgumentException("育种原图必须是 16×16 的 PNG：" + path);
                }
                images.put(path, hex.formatHex(digest.digest(bytes)));
                for (int j = i; j < types.size(); j++) {
                    var parents = List.of(new CropParent(0, species.initial(), 0),
                            new CropParent(8, types.get(j).initial(), 0));
                    var outcomes = breeding.forecast(parents);
                    double chance = 0;
                    double perCheck = 0;
                    for (var outcome : outcomes.values()) {
                        chance += outcome.chance();
                        perCheck += outcome.perCheck();
                    }
                    if (!outcomes.isEmpty() && (!(Math.abs(chance - 1) <= 1e-12) || !(perCheck <= 1 + 1e-12))) {
                        throw new IllegalStateException("育种初始配对概率不守恒：" + parents);
                    }
                }
            }
        }
        if (starters.isEmpty()) {
            throw new IllegalStateException("未登记原版播种材料。");
        }
        Files.writeString(Path.of(args[2]), String.join("\n", starters) + "\n", StandardCharsets.UTF_8);
        images.forEach((path, hash) -> digest.update((hash + "  " + path + "\n").getBytes(StandardCharsets.UTF_8)));
        System.out.printf("育种规则 %s / %s，共 %d 种，算法 %s，规则 SHA-256 %s，原图 SHA-256 %s。%n",
                rules.channel(), rules.release(), rules.species().size(), rules.rules().formula().algorithm(),
                rules.rulesSha256(), hex.formatHex(digest.digest()));
    }
}
