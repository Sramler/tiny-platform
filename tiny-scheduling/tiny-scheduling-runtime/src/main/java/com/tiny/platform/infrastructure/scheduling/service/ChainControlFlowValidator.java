package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Validates explicit editor boundaries without introducing executable synthetic tasks. */
public final class ChainControlFlowValidator {
    static final String START = "__chain_start__";
    static final String END = "__chain_end__";

    public record Link(String from, String to) {}

    private ChainControlFlowValidator() {}

    /** Keep legacy JSON control edges in the same transaction as node mutations. */
    static String rewriteNode(String definition, String oldCode, String newCode, ObjectMapper mapper) {
        if (definition == null || definition.isBlank()) return definition;
        JsonNode root = mapper.readTree(definition);
        if (root == null || !root.path("controlFlow").path("edges").isArray()) return definition;
        var edges = mapper.createArrayNode();
        for (JsonNode edge : root.path("controlFlow").path("edges")) {
            boolean from = oldCode.equals(edge.path("fromNodeCode").asString());
            boolean to = oldCode.equals(edge.path("toNodeCode").asString());
            if ((from || to) && newCode == null) continue;
            var copy = (tools.jackson.databind.node.ObjectNode) edge.deepCopy();
            if (from) copy.put("fromNodeCode", newCode);
            if (to) copy.put("toNodeCode", newCode);
            edges.add(copy);
        }
        ((tools.jackson.databind.node.ObjectNode) root.path("controlFlow")).set("edges", edges);
        ((tools.jackson.databind.node.ObjectNode) root).put("revision", java.util.UUID.randomUUID().toString());
        return mapper.writeValueAsString(root);
    }

    public static void validate(String definition, List<String> tasks, List<Link> taskEdges,
                         boolean publish, ObjectMapper mapper) {
        JsonNode root = mapper.readTree(definition == null ? "{}" : definition);
        if (root == null || !root.has("controlFlow")) {
            return; // Existing published versions retain their legacy executable graph.
        }
        JsonNode flow = root.path("controlFlow");
        if (!flow.isObject() || flow.path("version").asInt() != 1 || !flow.path("edges").isArray()) {
            throw SchedulingExceptions.validation("起止编排格式无效");
        }
        point(flow.path("start"));
        boolean hasEnd = flow.has("end") && !flow.path("end").isNull();
        if (hasEnd) {
            point(flow.path("end"));
        }
        Set<String> codes = new HashSet<>(tasks);
        if (codes.size() != tasks.size() || codes.contains(START) || codes.contains(END)) {
            throw SchedulingExceptions.validation("任务编码重复或与控制节点冲突");
        }
        codes.add(START);
        if (hasEnd) {
            codes.add(END);
        }
        List<Link> links = new ArrayList<>(taskEdges);
        for (JsonNode edge : flow.path("edges")) {
            if (!edge.path("fromNodeCode").isTextual() || !edge.path("toNodeCode").isTextual()) {
                throw SchedulingExceptions.validation("控制连线格式无效");
            }
            Link link = new Link(edge.path("fromNodeCode").asString(), edge.path("toNodeCode").asString());
            if (!START.equals(link.from()) && !END.equals(link.to())) {
                throw SchedulingExceptions.validation("控制连线必须连接开始或结束");
            }
            links.add(link);
        }
        Set<Link> unique = new HashSet<>();
        Map<String, Integer> degree = new HashMap<>();
        codes.forEach(code -> degree.put(code, 0));
        for (Link link : links) {
            if (!codes.contains(link.from()) || !codes.contains(link.to()) || START.equals(link.to())
                    || END.equals(link.from()) || !unique.add(link)) {
                throw SchedulingExceptions.validation("起止编排存在无效或重复连线");
            }
            degree.merge(link.to(), 1, Integer::sum);
        }
        ArrayDeque<String> pending = new ArrayDeque<>();
        degree.forEach((code, count) -> { if (count == 0) { pending.add(code); } });
        int visited = 0;
        while (!pending.isEmpty()) {
            String code = pending.remove();
            visited++;
            for (Link link : links) {
                if (code.equals(link.from()) && degree.merge(link.to(), -1, Integer::sum) == 0) {
                    pending.add(link.to());
                }
            }
        }
        if (visited != codes.size()) {
            throw SchedulingExceptions.validation("任务链存在环路");
        }
        if (publish && (!hasEnd || tasks.isEmpty())) {
            throw SchedulingExceptions.validation("发布需要结束节点及至少一个任务");
        }
        if (publish && (!reachable(START, links, false).containsAll(codes)
                || !reachable(END, links, true).containsAll(codes))) {
            throw SchedulingExceptions.validation("所有任务必须处于开始到结束的有效路径中");
        }
    }

    private static void point(JsonNode point) {
        if (!point.isObject() || !point.path("x").isNumber() || !point.path("y").isNumber()
                || !Double.isFinite(point.path("x").asDouble()) || !Double.isFinite(point.path("y").asDouble())) {
            throw SchedulingExceptions.validation("控制节点坐标无效");
        }
    }

    private static Set<String> reachable(String start, List<Link> links, boolean reverse) {
        Set<String> seen = new HashSet<>();
        ArrayDeque<String> pending = new ArrayDeque<>();
        pending.add(start);
        while (!pending.isEmpty()) {
            String code = pending.remove();
            if (!seen.add(code)) {
                continue;
            }
            for (Link link : links) {
                if (code.equals(reverse ? link.to() : link.from())) {
                    pending.add(reverse ? link.from() : link.to());
                }
            }
        }
        return seen;
    }
}
