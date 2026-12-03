package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Append-only ceilings tied to immutable activation receipts; missing records never imply ALL. */
public final class JdbcGrantAuthorityLimitsStore {
    public static String ACTION(OperationRegistry registry){return ((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action());}
    /** Execution contracts identify governance capabilities; configurable permission names are not semantic markers. */
    public static boolean requiresLimits(String action,OperationRegistry registry) {
        return registry.requireAction(action).executionPoints().stream().anyMatch(Set.of("role.grant-condition.write","workload-source.propose","workload-source.approve")::contains);
    }
    private final JdbcTemplate jdbc;private final OperationRegistry registry;private final GrantAuthorityLimitsCodec codec=new GrantAuthorityLimitsCodec();
    public JdbcGrantAuthorityLimitsStore(JdbcTemplate jdbc,OperationRegistry registry){this.jdbc=Objects.requireNonNull(jdbc);this.registry=Objects.requireNonNull(registry);}
    public GrantAuthorityLimits read(String receipt){
        return readForAction(receipt,ACTION(registry));
    }
    /** The caller must authorize this exact governance action and use the same activation source. */
    public GrantAuthorityLimits readForAction(String receipt,String governanceAction){
        registry.requireAction(governanceAction);
        var values=jdbc.queryForList("SELECT l.document,l.document_sha256 FROM pbac_grant_limit_receipt l JOIN pbac_source_authorization_receipt r ON r.receipt_id=l.receipt_id WHERE l.receipt_id=? AND BINARY r.action=BINARY ? FOR SHARE",receipt,governanceAction);
        if(values.size()!=1)throw new AccessDeniedException("GRANT_LIMIT_PROOF_REQUIRED: governance source has no ceiling receipt");
        var row=values.getFirst();String document=(String)row.get("document");if(!hash(document).equals(row.get("document_sha256")))throw new AccessDeniedException("Grant limit receipt digest mismatch");return codec.decode(document);
    }
    public void append(String receipt,GrantAuthorityLimits limits){
        String document=codec.encode(limits);
        if(jdbc.update("INSERT INTO pbac_grant_limit_receipt(receipt_id,document,document_sha256) VALUES(?,?,?)",receipt,document,hash(document))!=1)throw new IllegalStateException("Grant limit receipt insert failed");
    }
    public static String hash(String text){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
