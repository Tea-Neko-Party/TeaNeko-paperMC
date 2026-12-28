package org.zexnocs.teaneko.mc.core.render;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcBody;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcModel;
import org.zexnocs.teaneko.mc.core.render.bridge.FoliaNpcFrame;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 真身域发布不可变动作起点。只通知实际跟踪该 UUID 的连接，帧采样由观察者域按需完成。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaNpcScene {
    private final ConcurrentHashMap<UUID, Pose> poses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Set<Runnable>> viewers = new ConcurrentHashMap<>();

    /**
     * 位移不会重启动作。一次招手期间仍保留最新的行走状态，结束后直接切回。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Pose(FoliaNpcBody body, long revision, long sequence, @Nullable FoliaNpcModel model,
                double x, double y, double z, float yaw, boolean walking, long motionStart, long greetEnd) {
        /** 所有观察者取同一单调时钟，迟到的观察者从当前帧开始。 */
        Sample sample(long now) {
            var active = Objects.requireNonNull(model);
            var clip = active.clips().get(walking ? "walk" : "idle");
            long elapsed;
            if (greetEnd - now > 0) {
                clip = active.clips().get("greet");
                elapsed = clip.durationMs() - (greetEnd - now);
            } else {
                elapsed = (now - Math.max(motionStart, greetEnd)) % clip.durationMs();
            }
            var item = active.still();
            long next = clip.durationMs();
            for (var frame : clip.frames()) {
                if (frame.atMs() > elapsed) {
                    next = frame.atMs();
                    break;
                }
                item = frame.itemModel();
            }
            return new Sample(new FoliaNpcFrame(x, y, z, yaw, item,
                    active.scale(), active.bounds().width(), active.bounds().height()), next - elapsed);
        }
    }

    /**
     * 一次取样及下一次可能改变物品的等待时间。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    record Sample(FoliaNpcFrame frame, long delayMs) {
    }

    /** 更新记录修订和同代序号，跨域通知在释放索引锁之后进行。 */
    void show(FoliaNpcBody body, long revision, long sequence, @Nullable FoliaNpcModel model,
              double x, double y, double z, float yaw, boolean walking, boolean greet) {
        long now = TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
        var current = poses.compute(body.entityUuid(), (key, old) -> {
            if (old != null && (!body.equals(old.body) || old.revision > revision || old.sequence >= sequence)) {
                return old;
            }
            boolean restart = old == null || old.model != model;
            long motion = restart || old.walking != walking ? now : old.motionStart;
            long end = greet && model != null ? now + model.clips().get("greet").durationMs()
                    : restart ? now : old.greetEnd;
            return new Pose(body, revision, sequence, model, x, y, z, yaw, walking, motion, end);
        });
        if (current.sequence == sequence && current.body.equals(body)) {
            viewers.getOrDefault(body.entityUuid(), Set.of()).forEach(Runnable::run);
        }
    }

    /** 旧代卸载不得撤掉后续认领的真身。 */
    void remove(FoliaNpcBody body) {
        poses.computeIfPresent(body.entityUuid(), (key, old) -> old.body.equals(body) ? null : old);
        viewers.getOrDefault(body.entityUuid(), Set.of()).forEach(Runnable::run);
    }

    @Nullable Pose current(UUID entity) {
        return poses.get(entity);
    }

    /** 先订阅再取快照，允许原生入场早于插件完成激活。 */
    void watch(UUID entity, Runnable viewer, boolean active) {
        viewers.compute(entity, (key, group) -> {
            if (active) {
                var result = group == null ? ConcurrentHashMap.<Runnable>newKeySet() : group;
                result.add(viewer);
                return result;
            }
            if (group != null) {
                group.remove(viewer);
            }
            return group == null || group.isEmpty() ? null : group;
        });
    }
}
