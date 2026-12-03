package com.tiny.platform.infrastructure.scheduling.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;

/** Pure selection over eligible live nodes. Counters are maintained transactionally by the caller. */
public final class TaskRouteSelector {
    private TaskRouteSelector() {}
    public record Node(String id, String name, long dispatchCount, LocalDateTime lastDispatch, long activeForTask) {}

    public static Optional<Node> select(TaskRouteStrategy strategy, List<Node> candidates, long taskId, long sequence) {
        List<Node> nodes = candidates.stream().sorted(Comparator.comparing(Node::name).thenComparing(Node::id)).toList();
        if (nodes.isEmpty()) return Optional.empty();
        return switch (strategy) {
            case FIRST, FAILOVER -> Optional.of(nodes.getFirst());
            case LAST -> Optional.of(nodes.getLast());
            case ROUND -> Optional.of(nodes.get((int) Math.floorMod(sequence, nodes.size())));
            // Every polling worker must agree on the same choice until reservation advances the sequence.
            case RANDOM -> Optional.of(nodes.get((int) Math.floorMod(hash(taskId + ":" + sequence), nodes.size())));
            case BUSYOVER -> nodes.stream().filter(node -> node.activeForTask() == 0).findFirst();
            case LEAST_FREQUENTLY_USED -> nodes.stream().min(Comparator.comparingLong(Node::dispatchCount)
                    .thenComparing(Node::name).thenComparing(Node::id));
            case LEAST_RECENTLY_USED -> nodes.stream().min(Comparator.comparing(Node::lastDispatch,
                    Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(Node::name).thenComparing(Node::id));
            case CONSISTENT_HASH -> {
                TreeMap<Long, Node> ring = new TreeMap<>();
                for (Node node : nodes) {
                    for (int replica = 0; replica < 160; replica++) ring.put(hash(node.name() + ":" + node.id() + ":" + replica), node);
                }
                var entry = ring.ceilingEntry(hash(Long.toString(taskId)));
                yield Optional.of((entry == null ? ring.firstEntry() : entry).getValue());
            }
        };
    }

    private static long hash(String value) {
        try {
            return ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))).getLong();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
