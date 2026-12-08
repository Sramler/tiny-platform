package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.infrastructure.export.core.NativeExportCommands;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import com.tiny.platform.infrastructure.export.core.NativeExportCapacityExceeded;
import com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode;
import com.tiny.platform.infrastructure.export.core.NativeExportConfirmation;
import java.util.Objects;
import java.util.UUID;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.access.AccessDeniedException;

/** Only opaque, original-source-bound browser confirmation can submit a native export. */
final class JdbcNativeExportConfirmation implements NativeExportConfirmation {
    private final NativeExportRequestAuthority authority;
    private final JdbcNativeExportPreparations preparations;
    private final NativeExportCapture capture;
    private final NativeExportDocuments documents;
    private final long syncMaxRows;

    JdbcNativeExportConfirmation(NativeExportRequestAuthority authority, JdbcNativeExportPreparations preparations,
            NativeExportCapture capture, NativeExportDocuments documents) {
        this(authority, preparations, capture, documents, NativeExportCapacity.SYNC_ROWS);
    }

    JdbcNativeExportConfirmation(NativeExportRequestAuthority authority, JdbcNativeExportPreparations preparations,
            NativeExportCapture capture, NativeExportDocuments documents, long syncMaxRows) {
        this.authority = Objects.requireNonNull(authority);
        this.preparations = Objects.requireNonNull(preparations);
        this.capture = Objects.requireNonNull(capture);
        this.documents = Objects.requireNonNull(documents);
        if (syncMaxRows < 0 || syncMaxRows > NativeExportCapacity.SYNC_ROWS) throw new IllegalArgumentException("Invalid synchronous export row threshold");
        this.syncMaxRows = syncMaxRows;
    }

    @Override public Prepared prepare(Intent intent) {
        return authority.execute(intent.mode(), intent.request(), context -> {
            expected(context, intent.expected());
            preparations.budget();
            return prepareFixed(context, intent, false);
        });
    }

    @Override public Prepared prepareAuto(Intent intent) {
        UUID newJob = UUID.randomUUID();
        try {
            return prepareAuto(intent, newJob, true);
        } catch (ImmediateDownloadDenied denied) {
            // The synchronous authorization transaction has rolled back. Recheck all submission and row permissions.
            return prepareAuto(intent, newJob, false);
        }
    }

    private Prepared prepareAuto(Intent intent, UUID newJob, boolean considerDownload) {
        return authority.execute(Mode.ASYNC, intent.request(), base -> {
            expected(base, intent.expected());
            preparations.budget();
            var existing = preparations.existingMode(base, intent.commandId());
            if (existing.isPresent()) {
                var pinned = new Intent(intent.commandId(), existing.get(), intent.request(), intent.expected());
                return pinned.mode() == Mode.SYNC
                    ? authority.withDownloadSources(base, intent.request(), full -> prepareFixed(full, pinned, true))
                    : prepareFixed(base, pinned, true);
            }
            authority.authorize(base, newJob, Mode.ASYNC, intent.request());
            var selected = countSelection(base, intent.request(), Mode.ASYNC);
            var syncLimit = NativeExportCapacity.forMode(Mode.SYNC, capture.maximumRows());
            if (!considerDownload || syncMaxRows == 0 || selected.rows() > syncMaxRows
                    || !syncLimit.fits(selected.rows(), selected.valueCells()) || !authority.hasDownloadSource(base)) {
                return preparations.create(base, new Intent(intent.commandId(), Mode.ASYNC, intent.request(), intent.expected()), newJob, true);
            }
            return authority.withDownloadSources(base, intent.request(), full -> {
                try {
                    authority.authorizeImmediateDownload(full, newJob, intent.request());
                } catch (PbacExecutionService.AuthorizationRejected denied) {
                    if (!Set.of("EXPLICIT_DENY", "PLATFORM_CONSTRAINT", "NO_COMPLETE_AUTHORIZATION").contains(denied.decision().reason())) throw denied;
                    throw new ImmediateDownloadDenied(denied);
                }
                return preparations.create(full, new Intent(intent.commandId(), Mode.SYNC, intent.request(), intent.expected()), newJob, true);
            });
        });
    }

    private Prepared prepareFixed(NativeExportRequestAuthority.Context context, Intent intent, boolean automatic) {
        var previous = preparations.existing(context, intent.commandId());
        UUID job = previous.map(JdbcNativeExportPreparations.Held::reservedJob).orElseGet(UUID::randomUUID);
        authority.authorize(context, job, intent.mode(), intent.request());
        if (previous.isEmpty()) {
            countSelection(context, intent.request(), intent.mode());
            return preparations.create(context, intent, job, automatic);
        }
        var held = previous.get();
        String input = preparations.document(intent.commandId(), intent.mode(), intent.request(), job, automatic);
        if (held.mode() != intent.mode() || held.automatic() != automatic || !held.inputHash().equals(documents.documentHash(input))) {
            throw denied();
        }
        if (!held.consumed() || !automatic) requireCapacity(context, held);
        return preparations.response(context, held);
    }

    private NativeExportCapacity.Selection countSelection(NativeExportRequestAuthority.Context context, NativeExportRequest request, Mode mode) {
        return authority.countBudget(context, request, NativeExportCapacity.forMode(mode, capture.maximumRows()));
    }

    private long requireCapacity(NativeExportRequestAuthority.Context context, JdbcNativeExportPreparations.Held held) {
        boolean automaticSync = held.automatic() && held.mode() == Mode.SYNC;
        long count;
        try {
            count = countSelection(context, held.request(), held.mode()).rows();
        } catch (NativeExportCapacityExceeded exceeded) {
            if (!automaticSync) throw exceeded;
            throw new ResponseStatusException(HttpStatus.CONFLICT, "导出数据量已变化，请重新发起导出", exceeded);
        }
        if (automaticSync && (syncMaxRows == 0 || count > syncMaxRows)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "导出数据量已变化，请重新发起导出");
        }
        return count;
    }

    @Override public NativeExportCommands.Submitted commit(Mode mode, Commit commit) {
        Objects.requireNonNull(mode);
        Objects.requireNonNull(commit);
        var hint = preparations.hint(commit);
        if (hint.mode() != mode) throw denied();
        return authority.execute(mode, hint.request(), context -> {
            preparations.budget();
            var held = preparations.load(context, commit);
            if (held.mode() != mode || !held.inputHash().equals(hint.inputHash())) throw denied();
            authority.authorize(context, held.reservedJob(), mode, held.request());
            long authorizedRows = !held.automatic() || !held.consumed() ? requireCapacity(context, held) : 0;
            var submission = new NativeExportCommands.Submit(held.command(), held.request(), mode);
            var result = authorizedRows > 0
                    ? capture.submitPrepared(submission, held.reservedJob(), authorizedRows)
                    : capture.submitPrepared(submission, held.reservedJob());
            if (!held.consumed()) {
                preparations.consume(context, held, result);
            } else if (held.result() == null || !documents.mapper().readValue(held.result(), NativeExportCommands.Submitted.class).jobId().equals(result.jobId())) {
                throw denied();
            }
            return result;
        });
    }

    private static void expected(NativeExportRequestAuthority.Context context, Expected expected) {
        var original = context.original();
        if (!Long.toString(original.subjectId()).equals(expected.expectedActorId())
                || !original.scopeType().equals(expected.expectedScopeType())
                || !Objects.equals(original.scopeId() == null ? null : original.scopeId().toString(), expected.expectedScopeId())) throw denied();
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("Original native export confirmation changed");
    }

    private static final class ImmediateDownloadDenied extends RuntimeException {
        ImmediateDownloadDenied(PbacExecutionService.AuthorizationRejected cause) { super(cause); }
    }
}
