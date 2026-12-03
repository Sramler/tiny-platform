package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import tools.jackson.databind.ObjectMapper;
/** Complete original generations and credential origin; no policy epoch or current evaluation time. */
final class NativeAvatarPreviewEvidence {
    static String digest(NativeAvatarAuthority.Context context,ObjectMapper mapper){
        var original=VerifiedCredentialContext.current();if(original==null||original.kind()!=VerifiedCredentialContext.Kind.REQUEST)throw NativeAvatarAuthority.denied();
        if(context.accountSelfService){
            // Session idle admission deadlines slide between requests. The persisted preview expiry
            // and current account fence enforce that deadline; it is not original authentication identity.
            try{var origin=(tools.jackson.databind.node.ObjectNode)mapper.valueToTree(original);origin.remove("authorityUntil");
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(Map.of(
                "original",origin,"sources",context.grants.stream().map(grant->grant.sourceId()).distinct().sorted().toList(),
                "actor",context.actor,"scope",context.scope,"actions",context.grants.stream().map(grant->grant.action()).sorted().toList()))));}
            catch(Exception error){throw new IllegalStateException("Account avatar confirmation evidence cannot be encoded",error);}
        }
        var proofs=context.grants.stream().map(grant->grant.action()).distinct().sorted().flatMap(action->context.sourceProofs(action).stream()).sorted(Comparator.comparing(proof->proof.action()+":"+proof.assignmentId()+":"+proof.permissionId())).toList();
        if(proofs.isEmpty()||proofs.size()>64||proofs.stream().mapToLong(proof->proof.conditionDocument().length()).sum()>65536||proofs.stream().mapToLong(proof->proof.lineage().size()).sum()>1024)throw new IllegalStateException("Bounded original avatar sources required");
        try{byte[] encoded=mapper.writeValueAsBytes(Map.of("original",original,"sources",proofs));return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded));}catch(Exception error){throw new IllegalStateException("Original avatar confirmation evidence cannot be encoded",error);}
    }
}
