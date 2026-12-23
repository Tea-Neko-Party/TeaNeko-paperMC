package org.zexnocs.teaneko.mc.build;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 构建期间复用的图标底图和印刷区域。每次印刷生成独立贴图，透明像素保留底色，原始素材不变。
 *
 * @param background 经尺寸和格式校验的底图
 * @param left 印刷区左边界
 * @param top 印刷区上边界
 * @param right 印刷区右边界，不含该列
 * @param bottom 印刷区下边界，不含该行
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.3.1
 * @version MC-1.3.1
 */
record ItemIconTemplate(BufferedImage background, int left, int top, int right, int bottom) {
    /**
     * @param json 构建器共用的解析器
     * @param source 与模板 PNG 同名的印刷区域声明
     * @param background 模板原图
     * @return 左上角为原点的有效印刷区域及对应底图
     * @throws IOException 模板文件无法读取
     * @throws IllegalArgumentException 印刷区域缺失、越界或为空
     */
    static ItemIconTemplate read(JsonMapper json, Path source, BufferedImage background) throws IOException {
        try {
            var area = json.readTree(Files.readString(source)).path("print");
            if (!area.isArray() || area.size() != 4) {
                throw new IllegalArgumentException("图标模板的 print 需要四个边界坐标：" + source);
            }
            for (var value : area) {
                if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0 || value.asInt() > 16) {
                    throw new IllegalArgumentException("图标模板的坐标必须是 0 至 16 的整数：" + source);
                }
            }
            int left = area.get(0).asInt();
            int top = area.get(1).asInt();
            int right = area.get(2).asInt();
            int bottom = area.get(3).asInt();
            if (left >= right || top >= bottom) {
                throw new IllegalArgumentException("图标模板的印刷区域必须有正的宽度和高度：" + source);
            }
            return new ItemIconTemplate(background, left, top, right, bottom);
        } catch (JacksonException failure) {
            throw new IllegalArgumentException("图标模板 JSON 无法解析：" + source, failure);
        }
    }

    /**
     * 使用最近邻采样保留像素边缘，不在透明边缘插入过渡色。
     *
     * @param image 该物品自己的图案
     * @return 可直接打包的 16×16 透明 PNG
     * @throws IOException 图标无法编码
     */
    byte[] print(BufferedImage image) throws IOException {
        var icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var graphics = icon.createGraphics();
        try {
            graphics.drawImage(background, 0, 0, null);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            graphics.drawImage(image, left, top, right - left, bottom - top, null);
        } finally {
            graphics.dispose();
        }
        var output = new ByteArrayOutputStream();
        if (!ImageIO.write(icon, "png", output)) {
            throw new IOException("缺少用于生成物品图标的 PNG 编码器。");
        }
        return output.toByteArray();
    }
}
