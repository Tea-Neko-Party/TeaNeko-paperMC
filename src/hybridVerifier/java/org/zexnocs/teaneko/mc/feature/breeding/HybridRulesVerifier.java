package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFormula;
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

/**
 * 在打包前用真实种袋、文案和亲本计算验证内置规则。额外输出与计算器相同的原图清单摘要。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class HybridRulesVerifier {
    private HybridRulesVerifier() {
    }

    /**
     * @param args 原图根和构建临时目录
     * @throws IOException 原图缺失或不可读
     * @throws NoSuchAlgorithmException 运行环境不提供 SHA-256
     */
    public static void main(String[] args) throws IOException, NoSuchAlgorithmException {
        var rules = HybridFile.bundled();
        if (!rules.channel().equals(System.getProperty("teaneko.hybrid.channel", "official"))) {
            throw new IllegalArgumentException("育种配置与指定构建渠道不一致，请检查 hybridChannel。");
        }
        var root = Path.of(args[0]).toRealPath();
        var images = new TreeMap<String, String>();
        var digest = MessageDigest.getInstance("SHA-256");
        var hex = HexFormat.of();
        var crops = new NekoCrops(new CropLabels(args[1]));
        try (var breeding = new CropBreeding(List.of(crops))) {
            var types = crops.species();
            for (int i = 0; i < types.size(); i++) {
                var species = types.get(i);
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
        images.forEach((path, hash) -> digest.update((hash + "  " + path + "\n").getBytes(StandardCharsets.UTF_8)));
        System.out.printf("育种规则 %s / %s，共 %d 种，算法 %s，规则 SHA-256 %s，原图 SHA-256 %s。%n",
                rules.channel(), rules.release(), rules.species().size(), HybridFormula.ALGORITHM, rules.rulesSha256(),
                hex.formatHex(digest.digest()));
    }
}
