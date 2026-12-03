import com.tiny.platform.accesscontrol.adapter.web.pbac.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.model.SecurityUser;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import java.util.*;
public class ResourceConversionDiff {
 static int comparisons=0,differences=0,routeChecks=0;
 static final List<String> errors=new ArrayList<>();
 static String result(java.util.function.Supplier<?> f){try{return f.get().toString();}catch(Exception e){return "THROW:"+e.getClass().getSimpleName();}}
 static void compare(String key,String old,String now){comparisons++;if(!old.equals(now)){differences++;if(errors.size()<20)errors.add(key+" old="+old+" new="+now);}}
 static String sample(String type){return switch(type){case "POSITIVE_LONG","POSITIVE_INT"->"17";case "UUID"->"12345678-1234-1234-1234-123456789abc";default->"sample";};}
 public static void main(String[] args){
  var old=snapshot.oldpbac.PbacHttpBindingCatalog.STANDARD;
  var now=PbacHttpBindingCatalog.STANDARD;
  Set<String> oldUnified=new HashSet<>();for(var r:snapshot.oldpbac.ApiResourceDeclarations.routes())oldUnified.add(r.bindingId());
  Set<String> migratedGroups=new TreeSet<>();int migratedRoutes=0;
  var oldAttrs=new TreeSet<String>();for(var r:old.resourceAttributes())oldAttrs.add(attr(r.bindingId(),r.method(),r.template(),r.variables(),r.tenantExecutionPoint(),r.platformExecutionPoint(),r.resourceExpression(),r.scope(),r.credentialAdmission()));
  var newAttrs=new TreeSet<String>();for(var r:now.resourceAttributes())newAttrs.add(attr(r.bindingId(),r.method(),r.template(),r.variables(),r.tenantExecutionPoint(),r.platformExecutionPoint(),r.resourceExpression(),r.scope(),r.credentialAdmission()));
  compare("all structured attributes",oldAttrs.toString(),newAttrs.toString());
  for(var r:old.resourceAttributes()){
   boolean migrated=!oldUnified.contains(r.bindingId());if(migrated){migratedGroups.add(r.bindingId());migratedRoutes++;}
   String path=r.template();for(var v:r.variables().entrySet())path=path.replace("{"+v.getKey()+"}",sample(v.getValue().name()));
   var paths=new LinkedHashSet<String>(List.of(path));
   if(migrated){paths.add(path+"/");paths.add(path+"/unknown");for(var v:r.variables().entrySet())for(String replacement:List.of("0","01","-1","+1","9223372036854775807","9223372036854775808","1;extra","%31","1%2f2"," ")){
    String p=r.template();for(var q:r.variables().entrySet())p=p.replace("{"+q.getKey()+"}",q.getKey().equals(v.getKey())?replacement:sample(q.getValue().name()));paths.add(p);
   }}
   for(String scope:List.of("TENANT","PLATFORM","UNKNOWN","MISMATCH")){
    TenantContext.clear();TenantContext.setActiveScopeType(scope.equals("MISMATCH")?"TENANT":scope);
    if(scope.equals("TENANT")||scope.equals("MISMATCH")){TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(scope.equals("MISMATCH")?22L:21L);}
    var actor=UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,TenantContext.getActiveTenantId(),"diff","",List.of(),true,true,true,true),null,List.of());
    for(String p:paths)for(String method:migrated?List.of("GET","POST","PUT","PATCH","DELETE","HEAD","OPTIONS"):List.of(r.method()))for(boolean context:List.of(false,true)){
     var req=new MockHttpServletRequest(method,(context?"/app":"")+p);if(context)req.setContextPath("/app");
     String label=r.bindingId()+" "+scope+" "+method+" "+p;
     compare(label+" resolution",result(()->old.resolve(req)),result(()->now.resolve(req)));
     compare(label+" admission",result(()->old.authorize(()->actor,new RequestAuthorizationContext(req)).isGranted()),result(()->now.authorize(()->actor,new RequestAuthorizationContext(req)).isGranted()));
     compare(label+" registration",result(()->old.registeredBindingIds(req)),result(()->now.registeredBindingIds(req)));
     routeChecks++;
    }
   }
  }
  TenantContext.clear();
  for(String error:errors)System.out.println(error);
  System.out.println("{\"routes\":"+old.resourceAttributes().size()+",\"migratedGroups\":"+migratedGroups.size()+",\"migratedRoutes\":"+migratedRoutes+",\"requestCases\":"+routeChecks+",\"comparisons\":"+comparisons+",\"differences\":"+differences+"}");
  if(differences>0)System.exit(1);
 }
 static String attr(Object id,Object method,Object template,Map<?,?> vars,Object tenant,Object platform,Object resource,Object scope,Object credential){var canonical=new TreeMap<String,String>();vars.forEach((key,value)->canonical.put(key.toString(),value.toString()));return id+"|"+method+"|"+template+"|"+canonical+"|"+tenant+"|"+platform+"|"+resource+"|"+scope+"|"+credential;}
}
