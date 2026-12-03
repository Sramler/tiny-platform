package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;
import jakarta.servlet.http.HttpSession;
import java.util.*;

/** Session stores original provider/explicit target-admission evidence, never the current database state. */
public final class SessionTokenSecurityState {
    private static final String ATTRIBUTE=SessionTokenSecurityState.class.getName()+".originalEvidence";
    private SessionTokenSecurityState(){}
    public static VerifiedCredentialContext.Snapshot readOriginal(HttpSession session,long subject,String type,Long tenant,Long scope){
        if(session==null)return null;Object value=session.getAttribute(ATTRIBUTE);if(!(value instanceof VerifiedCredentialContext.Snapshot snapshot)||snapshot.kind()!=VerifiedCredentialContext.Kind.REQUEST||snapshot.subjectId()!=subject||!snapshot.scopeType().equals(type)||!Objects.equals(snapshot.tenantId(),tenant)||!Objects.equals(snapshot.scopeId(),scope))return null;
        return snapshot;
    }
    public static String readVersion(HttpSession session,TokenSecurityState state){if(state==null)return null;var original=readOriginal(session,state.userId(),state.scopeType(),state.tenantId(),state.scopeId());return original==null?null:original.tokenSecurityVersion();}
    public static void stampAcceptedScope(HttpSession session,VerifiedCredentialContext.Snapshot accepted){
        if(session==null||accepted==null||accepted.kind()!=VerifiedCredentialContext.Kind.REQUEST)throw new IllegalArgumentException("Original request admission required");
        session.setAttribute(ATTRIBUTE,accepted);
    }
    public static void clear(HttpSession session){if(session!=null)session.removeAttribute(ATTRIBUTE);}
    private static String key(long subject,String type,Long tenant,Long scope){return subject+":"+type+":"+(tenant==null?0:tenant)+":"+(scope==null?0:scope);}
}
