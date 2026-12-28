package org.zexnocs.teaneko.mc.core.render.api;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 随同版资源包发布的不可变姿势目录。物品键指向 Java 物品定义，裁剪范围按最终方块单位给出。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaNpcModel(String still, float scale, Bounds bounds, Map<String, Clip> clips) {
    /** 目录不完整时由调用方保留原生外观。 */
    public FoliaNpcModel {
        if (!Frame.KEY.matcher(still).matches() || !(scale > 0) || !Float.isFinite(scale) || bounds == null) {
            throw new IllegalArgumentException("NPC 静态模型键、缩放或裁剪范围无效。");
        }
        clips = Map.copyOf(clips);
        for (var key : List.of("idle", "walk", "greet")) {
            var clip = clips.get(key);
            boolean loop = !key.equals("greet");
            if (clip == null || clip.loop() != loop) {
                throw new IllegalArgumentException("NPC 缺少必要动作或循环设置错误：" + key);
            }
        }
    }

    /**
     * 宽度覆盖绕脚底旋转的直径，高度从脚底起算，不改变真身命中箱。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Bounds(float width, float height) {
        public Bounds {
            if (!(width > 0 && height > 0) || !Float.isFinite(width) || !Float.isFinite(height)) {
                throw new IllegalArgumentException("NPC 裁剪宽高必须是有限正数。");
            }
        }
    }

    /**
     * 每段从零毫秒开始，末帧保持到片段结束。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Clip(int durationMs, boolean loop, List<Frame> frames) {
        public Clip {
            frames = List.copyOf(frames);
            if (durationMs <= 0 || frames.isEmpty() || frames.getFirst().atMs() != 0) {
                throw new IllegalArgumentException("NPC 动作必须有正时长和零时刻姿势。");
            }
            int previous = -1;
            for (var frame : frames) {
                if (frame.atMs() <= previous || frame.atMs() >= durationMs) {
                    throw new IllegalArgumentException("NPC 姿势时间必须严格递增并位于动作时长内。");
                }
                previous = frame.atMs();
            }
        }
    }

    /**
     * 相对动作起点的切换时刻和已烘焙的物品模型。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Frame(int atMs, String itemModel) {
        private static final Pattern KEY = Pattern.compile("[a-z0-9._-]+:[a-z0-9._/-]+");

        public Frame {
            if (atMs < 0 || !KEY.matcher(itemModel).matches()) {
                throw new IllegalArgumentException("NPC 姿势时间或物品键无效。");
            }
        }
    }
}
