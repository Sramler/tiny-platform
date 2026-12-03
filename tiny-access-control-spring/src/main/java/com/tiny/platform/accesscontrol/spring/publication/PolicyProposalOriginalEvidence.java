package com.tiny.platform.accesscontrol.spring.publication;
import com.tiny.platform.identityaccess.application.port.*;

import com.tiny.platform.accesscontrol.application.pbac.*;
import tools.jackson.databind.ObjectMapper;
import java.time.*;import java.util.*;import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
/** Server-owned immutable original proposer admission and source lineage. Never a client request field. */
final class PolicyProposalOriginalEvidence {
 record Document(int schemaVersion,VerifiedCredentialContext.Snapshot original,List<AuthorizationSourceProofReader.Proof> sources,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt operationReceipt) {
  Document(int version,VerifiedCredentialContext.Snapshot original,List<AuthorizationSourceProofReader.Proof> sources){this(version,original,sources,currentReceipt(original,actionOf(sources)));}
  Document{sources=List.copyOf(sources);String expectedAction=actionOf(sources);if(operationReceipt!=null&&(!com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.sameAuthentication(operationReceipt.original(),original)||!operationReceipt.action().equals(expectedAction)))throw new AccessDeniedException("Exact original proposer operation receipt required");if(schemaVersion!=1||original.kind()!=VerifiedCredentialContext.Kind.REQUEST||!original.scopeType().equals("PLATFORM")||sources.isEmpty()||sources.stream().anyMatch(p->!p.action().equals(expectedAction)))throw new AccessDeniedException("Independent original platform proposer evidence required");}
 }
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;private final JdbcTemplate jdbc;private final ObjectMapper mapper;private final AuthorizationSourceProofReader sources;private final OriginalAuthenticationProof credentials;private final TrustedRiskFactsPort risk;
 PolicyProposalOriginalEvidence(DataSource source,ObjectMapper mapper,AuthorizationSourceProofReader sources,OriginalAuthenticationProof credentials,TrustedRiskFactsPort risk,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=Objects.requireNonNull(registry);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.mapper=Objects.requireNonNull(mapper);this.sources=Objects.requireNonNull(sources);this.credentials=Objects.requireNonNull(credentials);this.risk=Objects.requireNonNull(risk);}

 record Current(List<AuthorizationSourceProofReader.Proof> sources,Instant validUntil){Current{sources=List.copyOf(sources);}}
 Current current(VerifiedCredentialContext.Snapshot original,String action,Instant now){
  var until=credentials.lockWithinTransaction(original);
  try(var scope=VerifiedCredentialContext.bind(original)){return new Current(sources.read(original.subjectId(),"PLATFORM",null,action,now),until);}
 }
 static com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt currentReceipt(VerifiedCredentialContext.Snapshot original,String action){var value=OperationVerification.evidence(original.scopeType()+":"+original.scopeId()+":"+action);return value instanceof com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt receipt&&com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.sameAuthentication(receipt.original(),original)?receipt:null;}
 TrustedRiskFactsPort independentRisk(VerifiedCredentialContext.Snapshot original){return independentRisk(original,currentReceipt(original,PolicyPublication.PROPOSE(registry)));}
 TrustedRiskFactsPort independentRisk(VerifiedCredentialContext.Snapshot original,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt receipt){return independentRisk(original,receipt,false);}
 TrustedRiskFactsPort independentRisk(VerifiedCredentialContext.Snapshot original,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt receipt,boolean persisted){return new TrustedRiskFactsPort(){
  public Instant verifyOperation(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request request,Instant until){try(var scope=VerifiedCredentialContext.bind(original);var evidence=OperationVerification.bind(key->receipt)){return risk.verifyOperation(request,until);}catch(OperationVerification.Required failure){if(persisted)throw new AccessDeniedException("Persisted proposer verification expired or changed; a new proposal is required",failure);throw failure;}catch(RuntimeException failure){throw failure;}catch(Exception failure){throw new IllegalStateException(failure);}}
  public boolean supports(SubjectBinding subject){return subject.subjectId().equals(Long.toString(original.subjectId()))&&subject.scope().equals(PolicyPublication.PLATFORM);}
  public Capture capture(SubjectBinding subject){if(!supports(subject))throw new AccessDeniedException("Independent risk subject mismatch");credentials.lockWithinTransaction(original);try(var scope=VerifiedCredentialContext.bind(original)){return risk.capture(subject);}}
  public void guardPhase(Capture capture,Instant until){risk.guardPhase(capture,until);}
 };}
 Document read(String id,long expectedSubject){var rows=jdbc.query("SELECT subject_id,proof_document,proof_sha256 FROM pbac_policy_proposal_original_proof WHERE proposal_id=? FOR SHARE",(rs,n)->{if(rs.getLong(1)!=expectedSubject)throw new AccessDeniedException("Original proposer binding mismatch");byte[] raw=rs.getBytes(2);if(!sha(raw).equals(rs.getString(3)))throw new IllegalStateException("Original proposer evidence digest mismatch");return mapper.readValue(raw,Document.class);},id);if(rows.size()!=1)throw new AccessDeniedException("No persisted original proposer proof; old proposal cannot be adopted");var document=rows.getFirst();requireCurrentAction(document);return document;}
 void write(String id,Document document,Instant now,Instant until){requireCurrentAction(document);byte[] raw=mapper.writeValueAsBytes(document);if(raw.length>262144)throw new IllegalArgumentException("Original proposal proof exceeds budget");jdbc.update("INSERT INTO pbac_policy_proposal_original_proof(proposal_id,subject_id,proof_document,proof_sha256,original_until,created_at) VALUES(?,?,?,?,?,?)",id,document.original().subjectId(),raw,sha(raw),LocalDateTime.ofInstant(until,ZoneOffset.UTC),LocalDateTime.ofInstant(now,ZoneOffset.UTC));}
 private void requireCurrentAction(Document document){if(!actionOf(document.sources()).equals(PolicyPublication.PROPOSE(registry)))throw new AccessDeniedException("Proposer action mapping changed");}
 private static String actionOf(List<AuthorizationSourceProofReader.Proof> sources){if(sources==null||sources.isEmpty())throw new AccessDeniedException("Original proposer source required");String action=sources.getFirst().action();if(sources.stream().anyMatch(p->!p.action().equals(action)))throw new AccessDeniedException("Proposer source actions disagree");return action;}
 private static String sha(byte[] bytes){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}
