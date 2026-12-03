package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.function.*;
import org.springframework.security.authorization.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/** Test expectations for comparing registered metadata with the actual production SecurityFilterChain. */
public final class PbacHttpAuthorizationExpectations {
    public record Binding(String id,Function<HttpServletRequest,Optional<Invocation>> resolver,
                          AuthorizationManager<RequestAuthorizationContext> manager) {
        public Binding { if(id==null||id.isBlank())throw new IllegalArgumentException("HTTP binding ID required");Objects.requireNonNull(resolver);Objects.requireNonNull(manager); }
    }
    private record Match(Invocation invocation,AuthorizationManager<RequestAuthorizationContext> manager) {}
    public static final PbacHttpAuthorizationExpectations STANDARD=new PbacHttpAuthorizationExpectations(
        com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.bindings().stream().map(b->new Binding(b.id(),b,HttpResourceBindingFixture.authorizer(b.id()))).toList());
    private final List<Binding> bindings;
    public PbacHttpAuthorizationExpectations(List<Binding> bindings) {
        this.bindings=List.copyOf(bindings);
        if(this.bindings.stream().map(Binding::id).distinct().count()!=this.bindings.size())throw new IllegalArgumentException("Duplicate HTTP binding ID");
    }
    public boolean matches(HttpServletRequest request) {return !find(request).isEmpty();}
    public Optional<Invocation> resolve(HttpServletRequest request) {
        var matches=find(request);if(matches.size()>1)throw new IllegalStateException("Ambiguous PBAC HTTP execution binding");
        return matches.isEmpty()?Optional.empty():Optional.of(matches.getFirst().invocation());
    }
    public AuthorizationResult authorize(Supplier<? extends Authentication> authentication,RequestAuthorizationContext context) {
        var matches=find(context.getRequest());
        // Ambiguity must never fall through to another manager or legacy authorization.
        if(matches.size()!=1)return new AuthorizationDecision(false);
        var result=matches.getFirst().manager().authorize(authentication,context);
        return result==null?new AuthorizationDecision(false):result;
    }
    private List<Match> find(HttpServletRequest request) {
        var result=new ArrayList<Match>();
        for(var binding:bindings)binding.resolver().apply(request).ifPresent(invocation->result.add(new Match(invocation,binding.manager())));
        return List.copyOf(result);
    }
}
