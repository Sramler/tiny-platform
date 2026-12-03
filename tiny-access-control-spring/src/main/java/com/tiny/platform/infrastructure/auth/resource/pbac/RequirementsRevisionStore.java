package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.RequirementsView;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/** Independent revision for every requirements write, including empty and no-op replacements. */
public final class RequirementsRevisionStore {
    public enum Owner { MENU, UI_ACTION, API_ENDPOINT }
    private final JdbcTemplate jdbc;
    public RequirementsRevisionStore(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    /** The surrounding command must first authorize the complete requirement set and atoms. */
    public String readRevision(Owner owner, long id, Long tenant) {
        requireTransaction();
        var values = jdbc.queryForList("SELECT requirements_revision FROM " + table(owner)
                + " WHERE id=? AND tenant_id <=> ? FOR UPDATE", Long.class, id, tenant);
        if (values.size() != 1) throw new AccessDeniedException("Current requirements owner required");
        String revision = String.valueOf(values.getFirst());
        RequirementsView.requireRevision(revision);
        return revision;
    }

    /** Advance under the same owner transaction before replacing rows; any later failure rolls it back. */
    public void compareAndAdvance(Owner owner, long id, Long tenant, String expectedRevision) {
        requireTransaction();
        RequirementsView.requireRevision(expectedRevision);
        if (jdbc.update("UPDATE " + table(owner)
                + " SET requirements_revision=requirements_revision+1 WHERE id=? AND tenant_id <=> ?"
                + " AND requirements_revision=? AND requirements_revision<999999999999999999",
                id, tenant, Long.parseLong(expectedRevision)) != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "访问要求已变化，请重新加载后编辑");
    }
    private static String table(Owner owner) {
        return switch (Objects.requireNonNull(owner)) {
            case MENU -> "menu";
            case UI_ACTION -> "ui_action";
            case API_ENDPOINT -> "api_endpoint";
        };
    }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Owned transaction required");
    }
}
