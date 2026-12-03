package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands;
import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

/** Page composition for adapters which explicitly support rendering under a second entry. */
final class MenuPageContentReferences {
    private static final Map<String, String> ADAPTERS = Map.of(
        "/system/role", "role/role.vue",
        "/system/menu", "menu/Menu.vue");
    private static final java.util.regex.Pattern REFERENCE_PATH = java.util.regex.Pattern.compile(
        "(?:/(?!\\.{1,2}(?:/|$))[A-Za-z0-9._~-]+)+");
    private static final Set<String> CONTENT_FIELDS = Set.of("type", "presentation", "url");
    private final JdbcTemplate jdbc;

    MenuPageContentReferences(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    static boolean reusable(MenuView page) {
        if (page == null || page.projectionKind() != MenuView.ProjectionKind.MENU || page.type() != 1 ||
                !page.enabled() || page.url() == null || !"PAGE".equals(page.presentation()) || page.contentPage() != null ||
                !Objects.toString(page.redirect(), "").isEmpty()) return false;
        String key = ADAPTERS.get(page.url());
        return key != null && (key.equals(page.component()) || ("/views/" + key).equals(page.component()) ||
            ("views/" + key).equals(page.component()) ||
            ("@tiny-platform/access-control-ui/pages/" + key).equals(page.component()));
    }

    /** Old clients which omit the feature must preserve both the target and its single content source. */
    static Long desiredSource(Long previous, MenuCommands.Definition input) {
        Long desired = input.contentSource() == null ? previous : input.contentPageId();
        if (input.contentSource() != null && !Objects.equals(previous, input.expectedContentPageId()))
            throw conflict("页签内容来源已变更，请重新读取");
        if (desired != null && (input.type() != 1 || !"TAB".equals(input.presentation()) ||
                !Objects.toString(input.component(), "").isEmpty() || !Objects.toString(input.redirect(), "").isEmpty()))
            throw conflict("引用页签只使用引用页面作为内容来源");
        if (desired != null && !REFERENCE_PATH.matcher(input.url()).matches())
            throw new IllegalArgumentException("引用页签需要固定的站内路由");
        return desired;
    }

    static void requireOwnContent(Map<String,Object> menu) {
        if (menu.get("contentPageId") != null)
            throw conflict("路由页签的内容关联请在被引用页面维护");
    }

    void protectProductEntry(String level, String path) {
        if (!jdbc.queryForList("SELECT module_code FROM menu_function_module_binding WHERE resource_level=? AND route_path=? FOR SHARE", level, path).isEmpty())
            throw conflict("产品内置入口的内容和路由由产品功能绑定维护");
    }

    void protectSource(long id) {
        if (!jdbc.queryForList("SELECT id FROM menu WHERE content_page_id=? ORDER BY id LIMIT 1 FOR SHARE", id).isEmpty())
            throw conflict("页面正在被路由页签引用，请先在引用入口解除关联");
    }

    void guardUpdate(MenuTransaction.Context context, long id, Map<String,Object> before, Map<String,Object> after,
                     boolean changedSource) {
        boolean contentChanged = CONTENT_FIELDS.stream().anyMatch(key -> !Objects.equals(before.get(key), after.get(key)))
            || !Objects.toString(before.get("component"), "").equals(Objects.toString(after.get("component"), ""))
            || !Objects.toString(before.get("redirect"), "").equals(Objects.toString(after.get("redirect"), ""));
        if (contentChanged || !Objects.equals(before.get("enabled"), after.get("enabled"))) protectSource(id);
        if (changedSource || contentChanged) {
            String level = context.tenant() == null ? "PLATFORM" : "TENANT";
            protectProductEntry(level, (String) before.get("url"));
            if (!Objects.equals(before.get("url"), after.get("url"))) protectProductEntry(level, (String) after.get("url"));
        }
    }

    static void verifySource(MenuView source, Long owner, Long entryId, Long parentId) {
        if (!reusable(source) || !Objects.equals(owner, source.tenantId()) ||
                !Objects.equals(owner == null ? "PLATFORM" : "TENANT", source.resourceLevel()))
            throw new AccessDeniedException("当前作用域内需要可复用的独立页面");
        if (Objects.equals(entryId, source.id()) || Objects.equals(parentId, source.id()))
            throw conflict("页签不能引用自身或所属父页面");
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
