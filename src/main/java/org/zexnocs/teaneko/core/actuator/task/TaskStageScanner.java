package org.zexnocs.teaneko.core.actuator.task;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStage;
import org.zexnocs.teaneko.core.actuator.task.api.TaskStage;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.*;

/**
 * 在扫描阶段按命名空间和优先级编排任务阶段，执行任务时直接复用只读列表。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since 4.0.2
 * @version MC-1.8.0
 */
@Service
public class TaskStageScanner extends AbstractScanner<Map<String, List<ITaskStage>>> {
    private final IBeanScanner beanScanner;

    public TaskStageScanner(IBeanScanner beanScanner) {
        this.beanScanner = beanScanner;
    }

    /** @return 是否已经发布可供定时任务使用的完整阶段快照，不触发扫描 */
    public boolean ready() {
        return lastSuccessfulScan().isPresent();
    }

    /** 优先级高的阶段先执行，同优先级沿用发现顺序。 */
    @Override
    protected Map<String, List<ITaskStage>> scan() {
        var stages = beanScanner.getBeansWithAnnotationAndInterface(TaskStage.class, ITaskStage.class);
        var ordered = new ArrayList<>(stages.values());
        ordered.sort(Comparator.comparingInt((Pair<TaskStage, ITaskStage> pair) -> pair.first().priority()).reversed());
        Map<String, List<ITaskStage>> grouped = new HashMap<>();
        for (var pair : ordered) {
            for (var namespace : pair.first().value()) {
                grouped.computeIfAbsent(namespace, ignored -> new ArrayList<>()).add(pair.second());
            }
        }
        grouped.replaceAll((namespace, list) -> List.copyOf(list));
        return Map.copyOf(grouped);
    }

    /**
     * @param namespace 任务命名空间
     * @return 按优先级排列的只读阶段列表，未指定或未注册时为空
     */
    public List<ITaskStage> getTaskStages(@Nullable String namespace) {
        return namespace == null ? List.of() : snapshot().getOrDefault(namespace, List.of());
    }
}
