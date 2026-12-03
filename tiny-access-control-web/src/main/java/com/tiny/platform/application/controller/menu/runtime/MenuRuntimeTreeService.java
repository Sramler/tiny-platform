package com.tiny.platform.application.controller.menu.runtime;

import com.tiny.platform.core.oauth.security.AuthenticationResponseContext;
import com.tiny.platform.infrastructure.auth.resource.dto.ResourceResponseDto;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuNavigation;
import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.security.core.Authentication;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.List;

@Service
public class MenuRuntimeTreeService {

    private final PbacMenuNavigation navigation;
    private final MenuConfigVersionProvider menuConfigVersionProvider;
    private final AuthenticationResponseContext authenticationResponseContext;
    private final ObjectMapper mapper;

    public MenuRuntimeTreeService(PbacMenuNavigation navigation,
                                  MenuConfigVersionProvider menuConfigVersionProvider,
                                  AuthenticationResponseContext authenticationResponseContext,
                                  ObjectMapper mapper) {
        this.navigation = navigation;
        this.menuConfigVersionProvider = menuConfigVersionProvider;
        this.authenticationResponseContext = authenticationResponseContext;
        this.mapper = mapper;
    }

    public MenuRuntimeTreeSnapshot loadRuntimeTree(Authentication authentication, String ifNoneMatch) {
        // Every request executes current PBAC, including conditional HTTP requests.
        var projection = readCurrentNavigation();
        var identity = authenticationResponseContext.read(authentication);
        MenuRuntimeTreeContext context = resolveContext(identity);
        if (!Objects.equals(identity.actorId(), projection.actorId())
                || !Objects.equals(context.activeTenantId(), projection.tenantId())) {
            throw new AccessDeniedException("Navigation actor or scope changed");
        }
        List<ResourceResponseDto> menus = projection.menus().stream().map(MenuRuntimeTreeService::response).toList();
        String etag = quoteEtag(sha256Hex(mapper.writeValueAsString(List.of(
            "menu-tree-pbac-v3-structural", context.userKey(), String.valueOf(context.activeTenantId()),
            context.activeScopeType(), String.valueOf(context.activeScopeId()), context.permissionsVersion(),
            context.menuConfigVersion(), projection.policyEpoch(), menus))));
        String cacheKey = sha256Hex("menu-runtime|" + etag + "|" + context.userKey());
        return new MenuRuntimeTreeSnapshot(matchesIfNoneMatch(ifNoneMatch, etag) ? List.of() : menus,
            etag, context.menuConfigVersion(), context.permissionsVersion(), cacheKey,
            matchesIfNoneMatch(ifNoneMatch, etag), false);
    }

    private PbacMenuNavigation.Snapshot readCurrentNavigation() {
        try {
            return navigation.read();
        } catch (com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected
                 | org.springframework.security.authorization.AuthorizationDeniedException rejected) {
            String reason=rejected instanceof com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected policy
                ? policy.decision().reason()
                : ((org.springframework.security.authorization.AuthorizationDeniedException)rejected).getAuthorizationResult()
                    instanceof com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager.Rejected policy
                    ? policy.decision().reason() : null;
            if (!"AUTHORIZATION_SNAPSHOT_STALE".equals(reason)) throw rejected;
            // The failed read has rolled back. Reload all fences, sources and policies in
            // a new owned transaction; never reuse the expired projection or retry a write.
            return navigation.read();
        }
    }

    private static ResourceResponseDto response(MenuView menu) {
        ResourceResponseDto dto = new ResourceResponseDto();
        dto.setProjectionKind(menu.projectionKind().name()); dto.setId(menu.id()); dto.setRecordTenantId(menu.tenantId()); dto.setName(menu.name());
        dto.setTitle(menu.title()); dto.setUrl(menu.url()); dto.setIcon(menu.icon());
        dto.setShowIcon(menu.showIcon()); dto.setSort(menu.sort()); dto.setComponent(menu.contentPage() == null ? menu.component() : null);
        dto.setContentPage(menu.contentPage());
        dto.setRedirect(menu.redirect()); dto.setHidden(menu.hidden()); dto.setKeepAlive(menu.keepAlive());
        dto.setPresentation(menu.presentation()); dto.setType(menu.type()); dto.setCarrierKind("menu"); dto.setParentId(menu.parentId());
        dto.setEnabled(menu.enabled()); dto.setLeaf(menu.leaf());
        dto.setChildren(menu.children().stream().map(MenuRuntimeTreeService::response).toList());
        return dto;
    }

    private MenuRuntimeTreeContext resolveContext(AuthenticationResponseContext.Snapshot identity) {
        return new MenuRuntimeTreeContext(
            "id:" + identity.actorId(), identity.activeTenantId(), identity.scopeType(), identity.scopeId(),
            normalizeVersion(identity.permissionsVersion()),
            normalizeVersion(menuConfigVersionProvider.resolveMenuConfigVersion(
                identity.activeTenantId(), identity.scopeType(), identity.scopeId())));
    }

    private static String normalizeVersion(String version) {
        if (version == null || version.isBlank()) {
            return "none";
        }
        return version.trim();
    }

    static boolean matchesIfNoneMatch(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null || ifNoneMatch.isBlank() || etag == null || etag.isBlank()) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String trimmed = candidate.trim();
            if ("*".equals(trimmed) || etag.equals(trimmed) || stripWeakPrefix(etag).equals(stripWeakPrefix(trimmed))) {
                return true;
            }
        }
        return false;
    }

    private static String stripWeakPrefix(String value) {
        return value != null && value.startsWith("W/") ? value.substring(2) : value;
    }

    private static String quoteEtag(String value) {
        return "\"" + value + "\"";
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm is not available", e);
        }
    }
}
