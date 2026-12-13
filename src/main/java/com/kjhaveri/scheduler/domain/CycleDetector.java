package com.kjhaveri.scheduler.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Finds cycles with Kahn's algorithm in O(steps + dependencies) (design §5). */
final class CycleDetector {

    /**
     * Repeatedly removes steps that have no unmet dependencies. Whatever is left is in a cycle or depends on one.
     *
     * @param dependenciesByStepId every dependency must itself be a key, and no step may list itself
     * @return the steps that are left, in the map's iteration order; empty if there is no cycle
     */
    List<String> findStepsInOrBehindCycle(Map<String, Set<String>> dependenciesByStepId) {
        Map<String, Integer> unmetCounts = new HashMap<>();
        Map<String, List<String>> dependentsByStepId = new HashMap<>();
        Deque<String> ready = new ArrayDeque<>();

        dependenciesByStepId.forEach((stepId, dependencies) -> {
            unmetCounts.put(stepId, dependencies.size());
            if (dependencies.isEmpty()) {
                ready.add(stepId);
            }
            for (String dependency : dependencies) {
                dependentsByStepId.computeIfAbsent(dependency, id -> new ArrayList<>()).add(stepId);
            }
        });

        while (!ready.isEmpty()) {
            for (String dependent : dependentsByStepId.getOrDefault(ready.remove(), List.of())) {
                if (unmetCounts.merge(dependent, -1, Integer::sum) == 0) {
                    ready.add(dependent);
                }
            }
        }

        return dependenciesByStepId.keySet().stream()
                .filter(stepId -> unmetCounts.get(stepId) > 0)
                .toList();
    }
}
