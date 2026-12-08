package com.tiny.platform.accesscontrol.adapter.web.pbac;

import java.nio.file.*;
import java.util.*;

/** The pre-persistence routes and the seven later routes used by configured-action tests. */
public final class HttpResourceBindingFixture {
    private HttpResourceBindingFixture() {}
    private static final List<TinyAuthorizationManager.Route> BEFORE_PERSISTENCE =
            load("test-support/http-resource-bindings-before-persistence.tsv");
    private static final List<TinyAuthorizationManager.Route> ROUTES = java.util.stream.Stream.concat(
            BEFORE_PERSISTENCE.stream(),
            load("docs/acceptance/configured-action-authorization-20261109/test-http-bindings.tsv").stream()).toList();
    public static final TinyAuthorizationManager STANDARD=standard(java.time.Clock.systemUTC());
    public static TinyAuthorizationManager standard(java.time.Clock clock){return TinyAuthorizationManager.fromRoutes(ROUTES,clock);}
    public static List<TinyAuthorizationManager.Route> routes(){return ROUTES;}
    public static List<TinyAuthorizationManager.Route> beforePersistenceRoutes(){return BEFORE_PERSISTENCE;}
    public static TinyAuthorizationManager authorizer(String id){return TinyAuthorizationManager.fromRoutes(binding(id).routes(),java.time.Clock.systemUTC());}
    public static TinyAuthorizationManager.Binding binding(String id){return new TinyAuthorizationManager.Binding(ROUTES.stream().filter(r->r.bindingId().equals(id)).toList());}
    private static List<TinyAuthorizationManager.Route> load(String source){
        Path root=Path.of("").toAbsolutePath();
        while(root!=null&&!Files.isDirectory(root.resolve(".agent")))root=root.getParent();
        if(root==null)throw new IllegalStateException("Repository test fixture required");
        try{return Files.readAllLines(root.resolve(source)).stream().map(line->{
            var p=line.split("\t",-1);var variables=new LinkedHashMap<String,TinyAuthorizationManager.VariableType>();
            if(!p[3].equals("{}"))for(String entry:p[3].substring(1,p[3].length()-1).split(", ")){var v=entry.split("=");variables.put(v[0],TinyAuthorizationManager.VariableType.valueOf(v[1]));}
            var commands=p[1].equals("POST")&&p[2].equals("/scheduling/execution-log/{log}/control")
                    ? List.of("PAUSE","RESUME","TERMINATE").stream().map(key->new TinyAuthorizationManager.ExecutionCommand(key,"tenant.scheduling.execution."+key.toLowerCase(java.util.Locale.ROOT),"platform.scheduling.execution."+key.toLowerCase(java.util.Locale.ROOT))).toList()
                    : List.<TinyAuthorizationManager.ExecutionCommand>of();
            return new TinyAuthorizationManager.Route(p[0],p[1],p[2],variables,p[4],p[5],p[6],TinyAuthorizationManager.Scope.valueOf(p[7]),TinyAuthorizationManager.AuthenticationCheck.valueOf(p[8]),commands);
        }).toList();}catch(java.io.IOException failure){throw new IllegalStateException(failure);}
    }
}
