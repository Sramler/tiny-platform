package com.tiny.platform.application.controller.user;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.runtime.version.*;
import com.tiny.platform.accesscontrol.application.pbac.PolicyEpochReader;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Session-bound hints, never permission results. No transaction or DB connection spans the stream. */
@RestController
public final class AuthorizationEventsController {
    private record Scope(Long tenant,String type) {}
    private record Client(String session,Scope scope,SseEmitter emitter,long opened) {}
    private final RuntimeVersionStore versions;
    private final PolicyEpochReader policies;
    private final Map<UUID,Client> clients=new ConcurrentHashMap<>();
    private final Set<Scope> dirty=ConcurrentHashMap.newKeySet();
    private final Map<Scope,String> observed=new HashMap<>();
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(r->{var t=new Thread(r,"authorization-events");t.setDaemon(true);return t;});
    private long lastPoll,lastHeartbeat;
    public AuthorizationEventsController(RuntimeVersionStore versions,PolicyEpochReader policies) {
        this.versions=versions;this.policies=policies;
        worker.scheduleWithFixedDelay(this::tick,250,250,TimeUnit.MILLISECONDS);
    }
    @GetMapping(value="/self/authorization/events",produces="text/event-stream")
    public synchronized SseEmitter subscribe(HttpServletRequest request,HttpServletResponse response) {
        var session=request.getSession(false);
        if(session==null || request.getUserPrincipal()==null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        String type=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId();
        if(!"PLATFORM".equals(type)&&!("TENANT".equals(type)&&tenant!=null)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if(clients.size()>=256 || clients.values().stream().filter(c->c.session().equals(session.getId())).count()>=4)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        response.setHeader("Cache-Control","no-store");response.setHeader("X-Accel-Buffering","no");
        var emitter=new SseEmitter(65000L);var id=UUID.randomUUID();
        var client=new Client(session.getId(),new Scope("PLATFORM".equals(type)?null:tenant,type),emitter,System.nanoTime());
        clients.put(id,client);
        emitter.onCompletion(()->clients.remove(id));emitter.onTimeout(()->clients.remove(id));emitter.onError(e->clients.remove(id));
        send(id,client,"recheck"); // Close the subscribe/commit race; reconnect always reloads PBAC.
        return emitter;
    }
    @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT,fallbackExecution=true)
    public void committed(RuntimeVersionChanged event) {
        var key=event.key();
        if("MENU_CONFIG".equals(key.domain())||"AUTHORIZATION".equals(key.domain()))
            dirty.add(new Scope(key.tenantId(),key.scopeType()));
    }
    private String fingerprint(Scope scope,long epoch) {
        StringBuilder value=new StringBuilder(Long.toString(epoch));
        for(String domain:List.of("MENU_CONFIG","AUTHORIZATION"))
            value.append('|').append(versions.find(RuntimeVersionKey.of(domain,scope.tenant(),scope.type(),scope.tenant()))
                .map(RuntimeVersionSnapshot::versionValue).orElse("absent"));
        return value.toString();
    }
    private void tick() {
        try {
            long now=System.nanoTime();
            var scopes=new HashSet<Scope>();clients.values().forEach(c->scopes.add(c.scope()));
            observed.keySet().retainAll(scopes);
            if(now-lastPoll>=TimeUnit.SECONDS.toNanos(2)&&!scopes.isEmpty()) {
                long epoch=policies.currentPolicyEpoch();
                for(var scope:scopes) {
                    var version=fingerprint(scope,epoch);var previous=observed.put(scope,version);
                    if(previous!=null&&!previous.equals(version)) dirty.add(scope);
                }
                lastPoll=now;
            }
            var changed=new HashSet<Scope>();for(var scope:scopes) if(dirty.remove(scope))changed.add(scope);
            dirty.retainAll(scopes);
            boolean heartbeat=now-lastHeartbeat>=TimeUnit.SECONDS.toNanos(15);
            for(var entry:clients.entrySet()) {
                var client=entry.getValue();
                // Reconnect through the real security chain; an old stream cannot live indefinitely.
                if(now-client.opened()>=TimeUnit.SECONDS.toNanos(60)) {clients.remove(entry.getKey());client.emitter().complete();}
                else if(changed.contains(client.scope())) send(entry.getKey(),client,"recheck");
                else if(heartbeat) send(entry.getKey(),client,"heartbeat");
            }
            if(heartbeat)lastHeartbeat=now;
        } catch(Exception failure) {
            // Let clients reconnect and use ordinary PBAC polling; never report a stale healthy stream.
            clients.forEach((id,c)->{clients.remove(id);c.emitter().complete();});
        }
    }
    private void send(UUID id,Client client,String event) {
        try {client.emitter().send(SseEmitter.event().name(event).data("{}"));}
        catch(Exception disconnected) {clients.remove(id);}
    }
    @PreDestroy public void close() {worker.shutdownNow();clients.values().forEach(c->c.emitter().complete());clients.clear();}
}
