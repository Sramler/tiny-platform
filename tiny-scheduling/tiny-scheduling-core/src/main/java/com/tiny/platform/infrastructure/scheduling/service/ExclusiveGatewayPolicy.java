package com.tiny.platform.infrastructure.scheduling.service;

import java.math.BigDecimal;
import java.util.*;

/** Pure routing rules. Runtime integration must persist the decision before advancing successors. */
public final class ExclusiveGatewayPolicy {
    private ExclusiveGatewayPolicy() {}
    public enum State { WAITING, SELECTED }
    public enum Operator { EQ, NE, GT, GE, LT, LE }
    public record Condition(String status, List<String> resultPath, Operator operator, Object value) {
        public Condition {
            resultPath = resultPath == null ? List.of() : List.copyOf(resultPath);
            if (status != null && !Set.of("SUCCESS", "FAILED").contains(status))
                throw new IllegalArgumentException("条件状态只支持 SUCCESS 或 FAILED");
            if (resultPath.isEmpty() && status == null) throw new IllegalArgumentException("条件不能为空");
            if (!resultPath.isEmpty() && (operator == null || resultPath.size() > 16
                    || resultPath.stream().anyMatch(k -> !k.matches("[A-Za-z_][A-Za-z0-9_]{0,63}"))))
                throw new IllegalArgumentException("结果字段路径无效");
            if (!resultPath.isEmpty() && !(value == null || value instanceof String || value instanceof Boolean || value instanceof Number))
                throw new IllegalArgumentException("条件值必须是标量");
        }
    }
    public record Branch(String target, int priority, Condition condition) {}
    public record Decision(State state, String target, Set<String> skippedTargets) {}

    /** Evaluate only terminal business evidence, never asynchronous acceptance or retry-in-progress. */
    public static Decision decide(String status, Map<String, Object> result, List<Branch> branches, String fallback) {
        if (fallback == null || fallback.isBlank() || branches == null || branches.isEmpty())
            throw new IllegalArgumentException("排他网关需要条件分支和默认分支");
        Set<String> targets = new LinkedHashSet<>();
        Set<Integer> priorities = new HashSet<>();
        targets.add(fallback);
        for (Branch branch : branches) {
            if (branch == null || branch.target() == null || branch.target().isBlank() || branch.condition() == null
                    || !targets.add(branch.target()) || !priorities.add(branch.priority()))
                throw new IllegalArgumentException("分支目标和优先级必须唯一");
        }
        if (!Set.of("SUCCESS", "FAILED").contains(Objects.requireNonNullElse(status, "")))
            return new Decision(State.WAITING, null, Set.of());
        String selected = branches.stream().sorted(Comparator.comparingInt(Branch::priority))
                .filter(b -> matches(b.condition(), status, result)).map(Branch::target).findFirst().orElse(fallback);
        targets.remove(selected);
        return new Decision(State.SELECTED, selected, Collections.unmodifiableSet(targets));
    }

    private static boolean matches(Condition condition, String status, Map<String, Object> result) {
        if (condition.status() != null && !condition.status().equals(status)) return false;
        if (condition.resultPath().isEmpty()) return true;
        Object actual = result;
        for (String key : condition.resultPath()) {
            // Missing is not null and must not satisfy NE by accident.
            if (!(actual instanceof Map<?, ?> map) || !map.containsKey(key)) return false;
            actual = map.get(key);
        }
        Object expected = condition.value();
        if (actual instanceof Number a && expected instanceof Number b) {
            try { return compare(new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString())), condition.operator()); }
            catch (NumberFormatException ignored) { return false; }
        }
        if (condition.operator() == Operator.EQ) return Objects.equals(actual, expected);
        if (condition.operator() == Operator.NE) return !Objects.equals(actual, expected);
        return false; // Ordered comparisons are numeric only; no scripts, coercion or reflection.
    }

    private static boolean compare(int comparison, Operator operator) {
        return switch (operator) {
            case EQ -> comparison == 0; case NE -> comparison != 0;
            case GT -> comparison > 0; case GE -> comparison >= 0;
            case LT -> comparison < 0; case LE -> comparison <= 0;
        };
    }

    public enum Join { WAITING, READY, SKIPPED, BLOCKED }
    /** Inclusive convergence of an exclusive split: wait for every incoming route to settle. */
    public static Join join(Collection<String> statuses) {
        if (statuses == null || statuses.isEmpty()) throw new IllegalArgumentException("汇合需要上游节点");
        if (statuses.stream().anyMatch(s -> !Set.of("SUCCESS", "FAILED", "CANCELLED", "SKIPPED").contains(Objects.requireNonNullElse(s, ""))))
            return Join.WAITING;
        if (statuses.contains("FAILED") || statuses.contains("CANCELLED")) return Join.BLOCKED;
        return statuses.contains("SUCCESS") ? Join.READY : Join.SKIPPED;
    }
}
