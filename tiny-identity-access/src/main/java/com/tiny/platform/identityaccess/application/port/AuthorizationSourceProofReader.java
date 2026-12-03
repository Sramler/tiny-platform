package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Original, independently associated source evidence for durable delegation. */
public interface AuthorizationSourceProofReader {
    record Revision(String kind, String id, long generation) {
        public Revision {
            if (kind == null || !kind.matches("[A-Z_]{1,32}") || id == null || id.isBlank()
                    || id.length() > 128 || generation <= 0) throw new IllegalArgumentException("Incomplete source revision");
        }
    }
    record Proof(long assignmentId, long effectiveRoleId, long permissionId, String action,
                 List<Revision> lineage, String conditionDocument, Instant startsAt, Instant endsAt, String authorizationDocument) {
        public Proof(long assignmentId,long effectiveRoleId,long permissionId,String action,List<Revision> lineage,String conditionDocument,Instant startsAt,Instant endsAt) {
            this(assignmentId,effectiveRoleId,permissionId,action,lineage,conditionDocument,startsAt,endsAt,null);
        }
        public Proof {
            if (assignmentId <= 0 || effectiveRoleId <= 0 || permissionId <= 0 || action == null)
                throw new IllegalArgumentException("Incomplete grant proof");
            lineage = List.copyOf(lineage);
            if (lineage.isEmpty() || lineage.size() > 100) throw new IllegalArgumentException("Incomplete or excessive source lineage");
            Objects.requireNonNull(startsAt); Objects.requireNonNull(endsAt);
            if (!startsAt.isBefore(endsAt)) throw new IllegalArgumentException("Invalid proof lifetime");
            if (conditionDocument == null || conditionDocument.isBlank() || conditionDocument.length() > 65536)
                throw new IllegalArgumentException("Explicit native source condition required");
        }
    }
    /** Caller must own the source fence transaction; missing native conditions produce no usable proof. */
    List<Proof> read(long subjectId, String scopeType, Long scopeId, String action, Instant now);
    /** Invocation-local batch; absent actions remain explicit empty results and never become grants. */
    default java.util.Map<String,List<Proof>> readBatch(long subjectId,String scopeType,Long scopeId,java.util.Set<String> actions,Instant now){
        if(actions==null||actions.isEmpty()||actions.size()>512||actions.stream().anyMatch(action->action==null||action.isBlank()))throw new IllegalArgumentException("Explicit bounded exact actions required");
        var result=new java.util.LinkedHashMap<String,List<Proof>>();
        for(String action:actions.stream().sorted().toList()){var proofs=List.copyOf(Objects.requireNonNull(read(subjectId,scopeType,scopeId,action,now)));if(proofs.stream().anyMatch(proof->!action.equals(proof.action())))throw new IllegalStateException("Source action differs");result.put(action,proofs);}
        return java.util.Map.copyOf(result);
    }
}
