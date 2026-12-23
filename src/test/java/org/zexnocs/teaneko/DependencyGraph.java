package org.zexnocs.teaneko;

import java.util.*;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 对模块、包、顶层类型和 Spring Bean 使用同一套有向环检查，按稳定顺序输出整条路径。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
final class DependencyGraph {
    private final Map<String, Set<String>> edges = new TreeMap<>();

    void add(String source, String target) {
        edges.computeIfAbsent(source, ignored -> new TreeSet<>()).add(target);
    }

    void assertAcyclic() {
        assertFalse(edges.isEmpty(), "没有读取到依赖，请检查输入和解析结果");
        var complete = new HashSet<String>();
        for (String node : edges.keySet()) {
            visit(node, new ArrayList<>(), complete);
        }
    }

    private void visit(String node, List<String> path, Set<String> complete) {
        if (complete.contains(node)) {
            return;
        }
        int start = path.indexOf(node);
        if (start >= 0) {
            fail("发现循环依赖 " + String.join(" → ", path.subList(start, path.size())) + " → " + node);
        }
        path.add(node);
        for (String next : edges.getOrDefault(node, Set.of())) {
            visit(next, path, complete);
        }
        path.removeLast();
        complete.add(node);
    }
}
