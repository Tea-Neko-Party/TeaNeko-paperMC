package org.zexnocs.teaneko.core.actuator.task.result;

import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * 只保存尚需等待的阶段关系，不持有队列、业务键、回调或结果。
 * 不同队列可以同时加边，检查与更新必须在同一临界区内完成。这里不执行用户代码。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
final class StageDependency {
    // 同步检查跨队列的关系，不在静态字段中保存任何节点。
    private static final Object LINKS = new Object();

    private @Nullable StageDependency first;
    private final @Nullable StageDependency second;
    private final boolean either;
    private boolean queued;
    private boolean rejected;

    StageDependency(@Nullable StageDependency previous, boolean queued) {
        this(previous, null, false);
        this.queued = queued;
    }

    private StageDependency(@Nullable StageDependency first, @Nullable StageDependency second, boolean either) {
        this.first = first;
        this.second = second;
        this.either = either;
    }

    /** 等待任一结果时，只要另一路可以独立完成就不构成互等。 */
    static @Nullable StageDependency combine(@Nullable StageDependency left, @Nullable StageDependency right,
                                            boolean either) {
        if (left == null || right == null) {
            return either ? null : left == null ? right : left;
        }
        return left == right ? left : new StageDependency(left, right, either);
    }

    /** 排到本项时解除对前项的等待，被回路拒绝的操作不能启动。 */
    boolean start() {
        synchronized (LINKS) {
            queued = false;
            first = null;
            return !rejected;
        }
    }

    /** 业务操作或组合回调返回后，改为等待其返回值。 */
    void follow(@Nullable StageDependency target) {
        synchronized (LINKS) {
            if (rejectCycle(target)) {
                throw new IllegalStateException("异步阶段形成循环等待。");
            }
            first = target;
        }
    }

    /** 已结束的节点不再等待其他阶段，观察者保留结果时也不会保留整条历史。 */
    void release() {
        synchronized (LINKS) {
            first = null;
            queued = false;
        }
    }

    /**
     * 沿单前驱链查找闭环。只拒绝最靠近目标的排队项，保留更早提交的独立操作。
     * 只有遇到需要合并两个结果的分支才分配遍历容器。
     */
    private boolean rejectCycle(@Nullable StageDependency target) {
        StageDependency waiting = null;
        for (var node = target; node != null; node = node.first) {
            if (node == this) {
                if (waiting != null) {
                    waiting.rejected = true;
                }
                return true;
            }
            if (waiting == null && node.queued) {
                waiting = node;
            }
            if (node.second != null) {
                return rejectCombinedCycle(target);
            }
        }
        return false;
    }

    /**
     * 暂时把本节点当作无法完成的起点，从其余无前驱的节点向上推导可完成的分支。
     * 任一分支即可完成的组合可能含有合法的回边，因此不能只检查两点是否连通。
     */
    private boolean rejectCombinedCycle(StageDependency root) {
        var parents = new IdentityHashMap<StageDependency, List<StageDependency>>();
        var ready = Collections.newSetFromMap(new IdentityHashMap<StageDependency, Boolean>());
        var pending = new ArrayDeque<StageDependency>();
        var independent = new ArrayDeque<StageDependency>();
        parents.put(root, new ArrayList<>());
        pending.add(root);
        while (!pending.isEmpty()) {
            var node = pending.remove();
            if (node == this) {
                continue;
            }
            if (node.first == null) {
                independent.add(node);
                continue;
            }
            for (var child : node.second == null ? List.of(node.first) : List.of(node.first, node.second)) {
                parents.computeIfAbsent(child, dependency -> {
                    pending.add(dependency);
                    return new ArrayList<>();
                }).add(node);
            }
        }
        while (!independent.isEmpty()) {
            var node = independent.remove();
            if (!ready.add(node)) {
                continue;
            }
            if (node == root) {
                return false;
            }
            for (var parent : parents.get(node)) {
                if (parent.either || parent.second == null
                        || (ready.contains(parent.first) && ready.contains(parent.second))) {
                    independent.add(parent);
                }
            }
        }
        // 多个必需分支都可能等待本次操作。只沿未就绪的边前进，到每条路径的首个排队项为止。
        pending.add(root);
        while (!pending.isEmpty()) {
            var node = pending.remove();
            if (node == this || ready.contains(node) || parents.remove(node) == null) {
                continue;
            }
            if (node.queued) {
                node.rejected = true;
                continue;
            }
            if (node.first != null) {
                pending.add(node.first);
            }
            if (node.second != null) {
                pending.add(node.second);
            }
        }
        return true;
    }
}
