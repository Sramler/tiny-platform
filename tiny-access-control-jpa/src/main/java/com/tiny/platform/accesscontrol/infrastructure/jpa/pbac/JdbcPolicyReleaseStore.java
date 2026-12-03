package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;

/**
 * One platform-owned release stream containing the complete cross-tenant policy snapshot.
 * No cache, dual read, legacy lookup, or tenant-admin publication API. The caller must authorize
 * publication and provide a code-owned registry. This store does not grant publication authority.
 */
public final class JdbcPolicyReleaseStore implements com.tiny.platform.accesscontrol.application.pbac.PolicyEpochReader {
    private final JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final TransactionTemplate transaction;
    private final TransactionTemplate activeRead;
    private final OperationRegistry registry;
    private final Set<String> executableObligations;
    private final PolicyReleaseCodec codec = new PolicyReleaseCodec();
    private final JdbcOperationConfigurationPublication configurationPublication;

    public JdbcPolicyReleaseStore(DataSource dataSource, OperationRegistry registry,
                                  Set<String> executableObligations) {
        this(dataSource, registry, executableObligations, new DataSourceTransactionManager(dataSource));
    }

    /** Use the application's manager when publication callbacks participate in JPA/audit transactions. */
    public JdbcPolicyReleaseStore(DataSource dataSource, OperationRegistry registry,
                                  Set<String> executableObligations,
                                  org.springframework.transaction.PlatformTransactionManager manager) {
        Objects.requireNonNull(manager, "transactionManager");
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
        this.dataSource = dataSource;
        this.configurationPublication = new JdbcOperationConfigurationPublication(dataSource);
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setTimeout(10);
        this.activeRead = new TransactionTemplate(manager);
        this.activeRead.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.activeRead.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.activeRead.setReadOnly(true);
        this.activeRead.setTimeout(10);
        this.registry = Objects.requireNonNull(registry, "registry");
        this.executableObligations = Set.copyOf(executableObligations);
    }

    /** First release expects epoch 0. Stale publishers fail; rows and head commit in a dedicated transaction. */
    public void bootstrapIsolatedValidation(long expectedEpoch, PolicyRelease release, String actorId) {
        if (expectedEpoch < 0 || expectedEpoch == Long.MAX_VALUE || release.epoch() != expectedEpoch + 1) {
            throw new IllegalArgumentException("Publication requires the next epoch");
        }
        if (actorId == null || actorId.isBlank() || actorId.length() > 128 || !actorId.equals(actorId.trim())) {
            throw new IllegalArgumentException("Canonical publication actor is required");
        }
        release.compile(registry, executableObligations);
        byte[] payload = codec.encode(release);
        transaction.executeWithoutResult(status -> {
            String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
            if (database == null || !database.matches("tp_pbac_[a-f0-9_]+")) {
                throw new IllegalStateException("Unauthenticated bootstrap is restricted to owned isolated validation databases");
            }
            Long active = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id = 1 FOR UPDATE", Long.class);
            if (active == null || active != expectedEpoch) {
                throw new PublicationConflictException();
            }
            jdbc.update("INSERT INTO pbac_policy_release (epoch, document, digest, actor_id) VALUES (?, ?, ?, ?)",
                release.epoch(), payload, digest(payload), actorId);
            int updated = jdbc.update("UPDATE pbac_policy_head SET epoch = ? WHERE id = 1 AND epoch = ?",
                release.epoch(), expectedEpoch);
            if (updated != 1) { throw new PublicationConflictException(); }
        });
    }

    /** Trusted adapter must lock actor/grant/approval evidence through this same transaction's commit. */
    @FunctionalInterface
    public interface PublicationAuthority {
        com.tiny.platform.accesscontrol.application.pbac.PolicyPublication.Evidence lockCurrentEvidence(
            long expectedEpoch, String candidateDigest);
    }

    /** Caller must already own the read-authorized business transaction. Loading only creates a draft. */
    public String configurationDocument() {
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Authorized configuration read transaction required");
        var active=readCurrentDocument(true);
        if(active.epoch()==Long.MAX_VALUE)throw new IllegalStateException("Policy epoch exhausted");
        var draft=new PolicyRelease(active.epoch()+1,active.policies(),active.platformConstraints(),configurationPublication.snapshot());
        return new String(codec.encode(draft),java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Proposal validation reads configuration through the same formal publication contract. */
    public void validateConfigurationCandidate(PolicyRelease candidate) {
        configurationPublication.validate(candidate,registry,false);
    }

    /** Runtime publisher: evidence is loaded only after the authoritative head is exclusively locked. */
    public void publishGoverned(long expectedEpoch, PolicyRelease candidate, PublicationAuthority authority,
                                java.time.Clock clock) {
        Objects.requireNonNull(authority); Objects.requireNonNull(clock);
        if (expectedEpoch < 1 || expectedEpoch == Long.MAX_VALUE || candidate.epoch() != expectedEpoch + 1) {
            throw new IllegalArgumentException("Governed publication requires an existing release and next epoch");
        }
        candidate.compileCandidate(registry, executableObligations);
        byte[] payload = codec.encode(candidate);
        String candidateDigest = digest(payload);
        transaction.executeWithoutResult(status -> {
            Long head = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE", Long.class);
            if (head == null || head != expectedEpoch) { throw new PublicationConflictException(); }
            PolicyRelease active = readCurrentDocument(true);
            configurationPublication.validate(candidate,registry,true);
            var evidence = Objects.requireNonNull(authority.lockCurrentEvidence(expectedEpoch, candidateDigest));
            com.tiny.platform.accesscontrol.application.pbac.PolicyPublication.authorize(
                active, candidate, candidateDigest, evidence, registry, clock.instant());
            jdbc.update("INSERT INTO pbac_policy_release (epoch, document, digest, actor_id) VALUES (?, ?, ?, ?)",
                candidate.epoch(), payload, candidateDigest, evidence.approver().request().subjectId());
            configurationPublication.apply(candidate,candidateDigest,evidence.proposer().request().subjectId(),evidence.approver().request().subjectId(),registry);
            if (jdbc.update("UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?", candidate.epoch(), expectedEpoch) != 1) {
                throw new PublicationConflictException();
            }
            // Approval expiry or clock regression while persistence blocks cannot commit an authorization.
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        com.tiny.platform.accesscontrol.application.pbac.PolicyPublication.authorize(
                            active, candidate, candidateDigest, evidence, registry, clock.instant());
                    }
                });
        });
    }

    /** Domain authority must validate the fixed template, its issuer ranges and the new tenant together. */
    @FunctionalInterface
    public interface TenantProvisionAuthority {
        void validate(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope target,
                      String candidateDigest, java.time.Instant now);
    }

    /** New-scope initialization records only independent denies; positive template constraints live on source proofs.
     * Empty fragments still create an immutable initialization publication in the onboarding transaction. */
    public Publication instantiateTenantPolicies(long expectedEpoch,
            com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope target,
            List<com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy> fragment,
            String actorId,TenantProvisionAuthority authority,java.time.Clock clock) {
        Objects.requireNonNull(target);Objects.requireNonNull(authority);Objects.requireNonNull(clock);
        if(target.kind()!=com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.TENANT
            || !target.id().matches("[1-9][0-9]{0,18}") || expectedEpoch<1 || expectedEpoch==Long.MAX_VALUE
            || actorId==null || !actorId.matches("[1-9][0-9]{0,18}") || fragment==null
            || fragment.size()>512 || fragment.stream().anyMatch(policy->!policy.scope().equals(target) || policy.effect()!=com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect.DENY))
            throw new IllegalArgumentException("Explicit bounded new-tenant policy fragment required");
        Long.parseLong(target.id());Long.parseLong(actorId);
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
            || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Objects.equals(org.springframework.transaction.support.TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))
            throw new IllegalStateException("Onboarding policy initialization requires owning repeatable-read transaction");
        var connection=org.springframework.jdbc.datasource.DataSourceUtils.getConnection(dataSource);
        try {
            if(!org.springframework.jdbc.datasource.DataSourceUtils.isConnectionTransactional(connection,dataSource))
                throw new IllegalStateException("Onboarding and policy initialization must share datasource");
            Long head=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE",Long.class);
            if(head==null || head!=expectedEpoch)throw new PublicationConflictException();
            if(!jdbc.queryForList("SELECT tenant_id FROM pbac_tenant_policy_initialization WHERE tenant_id=? FOR UPDATE",Long.parseLong(target.id())).isEmpty())
                throw new IllegalStateException("Tenant policy initialization already recorded");
            var active=readCurrentDocument(true);
            if(active.policies().stream().anyMatch(policy->policy.scope().equals(target)))
                throw new IllegalStateException("Tenant policy scope already initialized");
            var combined=new java.util.ArrayList<>(active.policies());combined.addAll(List.copyOf(fragment));
            var candidate=new PolicyRelease(expectedEpoch+1,combined,active.platformConstraints());
            candidate.compile(registry,executableObligations);
            byte[] payload=codec.encode(candidate);String candidateDigest=digest(payload);
            authority.validate(target,candidateDigest,clock.instant());
            jdbc.update("INSERT INTO pbac_tenant_policy_initialization(tenant_id,epoch,digest,actor_id,created_at) VALUES(?,?,?,?,?)",
                Long.parseLong(target.id()),candidate.epoch(),candidateDigest,actorId,java.time.LocalDateTime.ofInstant(clock.instant(),java.time.ZoneOffset.UTC));
            jdbc.update("INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,?)",candidate.epoch(),payload,candidateDigest,actorId);
            if(jdbc.update("UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?",candidate.epoch(),expectedEpoch)!=1)
                throw new PublicationConflictException();
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){authority.validate(target,candidateDigest,clock.instant());}
            });
            return new Publication(candidate.epoch(),candidateDigest,actorId);
        } finally {
            org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection(connection,dataSource);
        }
    }

    /** An independent current read prevents a caller's older transaction snapshot masking publication. */
    @Override
    public long currentPolicyEpoch() {
        return Objects.requireNonNull(activeRead.execute(status -> {
            Long epoch = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1", Long.class);
            if (epoch == null || epoch < 0) { throw new IllegalStateException("Invalid policy publication head"); }
            return epoch;
        }));
    }

    /** One statement reads the active pointer and immutable document. Absence/corruption fails closed. */
    public PolicyRelease readActive() {
        // Never inherit an older REPEATABLE_READ snapshot from a business transaction.
        return Objects.requireNonNull(activeRead.execute(status -> readCurrentDocument()));
    }

    /** Immutable compilation result only; carries no subject or source authorization facts. */
    public static final class ValidatedRelease {
        private final PolicyRelease release;
        private final PolicyBundle bundle;
        private final DataSource owner;
        private final Object transactionResource;
        private ValidatedRelease(PolicyRelease release, PolicyBundle bundle) {
            this(release, bundle, null, null);
        }
        private ValidatedRelease(PolicyRelease release, PolicyBundle bundle, DataSource owner, Object transactionResource) {
            this.release = release; this.bundle = bundle; this.owner = owner; this.transactionResource = transactionResource;
        }
        private void held() {
            if (owner != null && (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                    || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || transactionResource == null
                    || org.springframework.transaction.support.TransactionSynchronizationManager.getResource(owner) != transactionResource))
                throw new IllegalStateException("Validated execution release belongs to its owning transaction");
        }
        public PolicyRelease release() { held(); return release; }
        public PolicyBundle bundle() { held(); return bundle; }
    }

    /** Current locking read in the owning business transaction, held through its commit. */
    public PolicyRelease readActiveForExecution() {
        return readValidatedActiveForExecution(registry, executableObligations).release();
    }

    /** Reuses only this locking read's compilation, never source facts or a prior transaction. */
    public ValidatedRelease readValidatedActiveForExecution(OperationRegistry expectedRegistry,
                                                           Set<String> expectedObligations) {
        Objects.requireNonNull(expectedRegistry, "expectedRegistry");
        Set<String> obligations = Set.copyOf(expectedObligations);
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
            || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("PBAC execution requires a writable transaction");
        }
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.hasResource(dataSource))
            throw new IllegalStateException("PBAC execution requires the already owned transaction datasource");
        var connection = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(dataSource);
        try {
            if (!org.springframework.jdbc.datasource.DataSourceUtils.isConnectionTransactional(connection, dataSource)) {
                throw new IllegalStateException("PBAC and business must share a transaction datasource");
            }
            Long epoch = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR SHARE", Long.class);
            if (epoch == null || epoch < 1) { throw new IllegalStateException("No active PBAC release"); }
            var validated = readValidatedCurrentDocument(true);
            // Preserve callers' exact schema/executor validation when their contract differs.
            var bundle = (registry == expectedRegistry || registry.operations().equals(expectedRegistry.operations()))
                    && executableObligations.equals(obligations) ? validated.bundle()
                    : validated.release().compile(expectedRegistry, obligations);
            return new ValidatedRelease(validated.release(), bundle, dataSource,
                org.springframework.transaction.support.TransactionSynchronizationManager.getResource(dataSource));
        } finally {
            org.springframework.jdbc.datasource.DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    /** The immutable committed release log is also the durable publication event source. */
    public record Publication(long epoch, String digest, String actorId) {}

    /** Only same-datasource transactional projections belong here; external delivery needs an outbox. */
    @FunctionalInterface
    public interface PublicationProjection {
        void apply(Publication publication, PolicyRelease release);
    }

    public record Consumption(long epoch, int applied) {}

    /**
     * A stable, code-owned consumer identity resumes after restart. The cursor and projection commit
     * together. Competing workers with the same identity serialize; a failed batch replays in full.
     * This is a projection delivery protocol, never an authorization freshness certificate.
     */
    public Consumption consumePublications(String consumerId, int limit, PublicationProjection projection) {
        if (consumerId == null || !consumerId.matches("[a-z][a-z0-9.-]{0,95}") || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid publication consumer or batch limit");
        }
        Objects.requireNonNull(projection, "projection");
        return Objects.requireNonNull(transaction.execute(status -> {
            jdbc.update("INSERT IGNORE INTO pbac_policy_consumer (consumer_id, epoch) VALUES (?, 0)", consumerId);
            Long cursor = jdbc.queryForObject("SELECT epoch FROM pbac_policy_consumer WHERE consumer_id=? FOR UPDATE",
                Long.class, consumerId);
            Long head = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR SHARE", Long.class);
            if (cursor == null || cursor < 0 || head == null || head < cursor) {
                throw new IllegalStateException("Publication consumer exceeds authority");
            }
            record Entry(Publication publication, PolicyRelease release) {}
            List<Entry> entries = jdbc.query("""
                SELECT epoch, document, digest, actor_id FROM pbac_policy_release
                WHERE epoch > ? AND epoch <= ? ORDER BY epoch LIMIT ? FOR SHARE
                """, (rs, row) -> {
                    byte[] payload = rs.getBytes("document");
                    if (!digest(payload).equals(rs.getString("digest"))) {
                        throw new IllegalStateException("Publication replay digest mismatch");
                    }
                    PolicyRelease release = codec.decode(payload);
                    if (release.epoch() != rs.getLong("epoch")) {
                        throw new IllegalStateException("Publication replay epoch mismatch");
                    }
                    release.compile(registry, executableObligations);
                    return new Entry(new Publication(release.epoch(), rs.getString("digest"), rs.getString("actor_id")), release);
                }, cursor, head, limit);
            if (entries.size() != Math.min((long) limit, head - cursor)) {
                throw new IllegalStateException("Publication replay is incomplete");
            }
            for (int i = 0; i < entries.size(); i++) {
                if (entries.get(i).publication().epoch() != cursor + i + 1) {
                    throw new IllegalStateException("Publication replay has a gap");
                }
            }
            for (Entry entry : entries) { projection.apply(entry.publication(), entry.release()); }
            long next = cursor + entries.size();
            if (jdbc.update("UPDATE pbac_policy_consumer SET epoch=? WHERE consumer_id=? AND epoch=?",
                    next, consumerId, cursor) != 1) {
                throw new IllegalStateException("Publication cursor changed during consumption");
            }
            return new Consumption(next, entries.size());
        }));
    }

    /**
     * Poll/replay by persisted epoch, not wall-clock order or transient Pub/Sub. Reading events does
     * not authorize execution; consumers still validate active authority at the execution boundary.
     */
    public List<Publication> readPublicationsAfter(long cursor, int limit) {
        if (cursor < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid publication replay cursor or batch limit");
        }
        return Objects.requireNonNull(activeRead.execute(status -> {
            Long head = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id = 1", Long.class);
            if (head == null || cursor > head) {
                throw new IllegalStateException("Publication cursor exceeds authority");
            }
            List<Publication> events = List.copyOf(jdbc.query("""
                SELECT epoch, digest, actor_id FROM pbac_policy_release
                WHERE epoch > ? AND epoch <= ? ORDER BY epoch LIMIT ?
                """, (rs, row) -> new Publication(rs.getLong("epoch"), rs.getString("digest"),
                    rs.getString("actor_id")), cursor, head, limit));
            if (events.size() != Math.min((long) limit, head - cursor)) {
                throw new IllegalStateException("Publication log is incomplete");
            }
            for (int i = 0; i < events.size(); i++) {
                if (events.get(i).epoch() != cursor + i + 1) {
                    throw new IllegalStateException("Publication log has a gap");
                }
            }
            return events;
        }));
    }

    private PolicyRelease readCurrentDocument() {
        return readCurrentDocument(false);
    }

    private PolicyRelease readCurrentDocument(boolean locking) {
        return readValidatedCurrentDocument(locking).release();
    }

    private ValidatedRelease readValidatedCurrentDocument(boolean locking) {
        List<ValidatedRelease> releases = jdbc.query("""
            SELECT r.epoch, r.document, r.digest
            FROM pbac_policy_head h JOIN pbac_policy_release r ON r.epoch = h.epoch
            WHERE h.id = 1
            """ + (locking ? " FOR SHARE" : ""), (rs, row) -> {
                byte[] payload = rs.getBytes("document");
                if (!digest(payload).equals(rs.getString("digest"))) {
                    throw new IllegalStateException("PBAC release digest mismatch");
                }
                PolicyRelease release = codec.decode(payload);
                if (release.epoch() != rs.getLong("epoch")) {
                    throw new IllegalStateException("PBAC release epoch mismatch");
                }
                return new ValidatedRelease(release, release.compile(registry, executableObligations));
            });
        if (releases.size() != 1) { throw new IllegalStateException("No active PBAC release"); }
        return releases.getFirst();
    }

    private static String digest(byte[] payload) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static final class PublicationConflictException extends RuntimeException {
        public PublicationConflictException() { super("Active PBAC epoch changed; reload before publishing"); }
    }
}
