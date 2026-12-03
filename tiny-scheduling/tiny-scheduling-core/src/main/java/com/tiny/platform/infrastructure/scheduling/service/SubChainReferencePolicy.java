package com.tiny.platform.infrastructure.scheduling.service;

import java.util.*;

/** Validate a resolved immutable version graph, never a mutable latest-version pointer. */
public final class SubChainReferencePolicy {
    private SubChainReferencePolicy() {}
    public record Version(Long tenantId, long chainId, long versionId, boolean published, List<Long> children) {
        public Version { children = List.copyOf(children); }
    }
    public static Set<Long> validate(long rootVersionId, Map<Long, Version> versions, int maxDepth) {
        if (maxDepth < 1 || maxDepth > 32) throw new IllegalArgumentException("子链深度限制无效");
        Version root = Objects.requireNonNull(versions.get(rootVersionId), "根版本不存在");
        Set<Long> pinned = new LinkedHashSet<>();
        visit(rootVersionId, root.tenantId(), versions, new HashSet<>(), pinned, 1, maxDepth, new int[]{10000});
        return Collections.unmodifiableSet(pinned);
    }
    private static void visit(long id, Long tenant, Map<Long, Version> versions, Set<Long> chainPath,
                              Set<Long> pinned, int depth, int maxDepth, int[] remaining) {
        if(--remaining[0]<0) throw new IllegalArgumentException("子链展开规模超过限制");
        Version version = versions.get(id);
        if (version == null || version.versionId() != id || !version.published())
            throw new IllegalArgumentException("子链必须绑定存在的已发布版本");
        if (!Objects.equals(tenant, version.tenantId())) throw new IllegalArgumentException("禁止跨平台或租户引用子链");
        if (depth > maxDepth || !chainPath.add(version.chainId()))
            throw new IllegalArgumentException("子链存在循环引用或超出深度限制");
        pinned.add(id);
        // Do not globally skip visited versions: a shared child may occur at a deeper nesting level.
        for (Long child : version.children()) visit(child, tenant, versions, chainPath, pinned, depth + 1, maxDepth, remaining);
        chainPath.remove(version.chainId());
    }
}
