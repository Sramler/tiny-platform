package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority;
import com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader;
import java.util.*;
import tools.jackson.databind.ObjectMapper;

/** Source projection only, after the persistent store has validated the entire original delegation. */
public final class VerifiedExportDelegationSources {
    public record Action(String action,List<AuthorizationSourceProofReader.Proof> sources){
        public Action{if(action==null||sources==null||sources.isEmpty())throw new IllegalArgumentException("Exact verified original source action required");sources=List.copyOf(sources);if(sources.stream().anyMatch(proof->!action.equals(proof.action())))throw new IllegalArgumentException("Original source action differs");}
    }
    private VerifiedExportDelegationSources(){}
    public static List<Action> read(ObjectMapper mapper,String verifiedDocument){
        return read(mapper.readValue(verifiedDocument,JdbcDelegationCurrentAuthority.Document.class));
    }
    static List<Action> read(JdbcDelegationCurrentAuthority.Document document){
        if(document.actions().isEmpty()||document.actions().size()>512)throw new IllegalArgumentException("Bounded original source projection required");
        var result=new ArrayList<Action>();
        var seen=new HashSet<String>();
        for(var action:document.actions()){
            var decoded=new Action(action.action(),action.sources());
            if(!seen.add(decoded.action()))throw new IllegalArgumentException("Duplicate original source action");
            result.add(decoded);
        }
        return List.copyOf(result);
    }
}
