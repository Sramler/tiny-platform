package com.tiny.platform.boot;

import com.tiny.platform.infrastructure.auth.resource.pbac.CarrierHttpBindingOwnership;
import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;
import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Scope;
import com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.WorkloadDependency;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.core.oauth.config.DefaultSecurityConfig;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Proxy;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Deployed API attributes are persisted; actual controller ownership remains independently verified. */
public final class CodeOwnedCarrierHttpBindingOwnership implements CarrierHttpBindingOwnership {
 private final ObjectProvider<RequestMappingHandlerMapping> mappings;
 private final TinyAuthorizationManager catalog;
 private final java.util.function.Supplier<OperationRegistry> operations;
 public CodeOwnedCarrierHttpBindingOwnership(ObjectProvider<RequestMappingHandlerMapping> mappings,TinyAuthorizationManager catalog,java.util.function.Supplier<OperationRegistry> operations){this.mappings=Objects.requireNonNull(mappings);this.catalog=Objects.requireNonNull(catalog);this.operations=Objects.requireNonNull(operations);}
 public com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView describe(String method,String template,String scope) {
  var catalog=this.catalog.snapshot();
  var ownership=resolveOwnership(method,template,catalog);
  if(!ownership.registered())return attributeStatus(ownership.status());
  var mapping=ownership.mapping();
  var handler=ownership.handler();
  var operationRegistry=operations.get();
  var variants=new ArrayList<com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView.Variant>();
  for(var route:catalog.routes()) {
   if(!route.method().equals(method)||!routeMatches(route,template,handler))continue;
   var request=request(method,routeSample(route));
   if(!resolvesTo(mapping,request,handler)||DefaultSecurityConfig.classifyAuthenticationProtocol(request).isPresent())continue;
   List<String> matches;
   try {matches=catalog.registeredBindingIds(request);}catch(com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.AmbiguousBindingException ambiguous){return attributeStatus("AMBIGUOUS");}
   if(matches.size()>1)return attributeStatus("AMBIGUOUS");
   if(matches.size()!=1||!matches.getFirst().equals(route.bindingId()))continue;
   boolean direct=route.executionCommands().isEmpty();
   variants.add(new HttpResourceView.Variant(route.bindingId(),method,route.template(),route.scope().name(),direct?route.tenantExecutionPoint():null,direct?route.platformExecutionPoint():null,route.resourceExpression(),route.authenticationCheck().name(),
       direct?operationAttributes(operationRegistry,route.tenantExecutionPoint(),route.scope(),Scope.TENANT,scope):null,
       direct?operationAttributes(operationRegistry,route.platformExecutionPoint(),route.scope(),Scope.PLATFORM,scope):null,
       route.executionCommands().stream().map(command->new HttpResourceView.ExecutionCommand(command.commandKey(),
           operationAttributes(operationRegistry,command.tenantExecutionPoint(),route.scope(),Scope.TENANT,scope),
           operationAttributes(operationRegistry,command.platformExecutionPoint(),route.scope(),Scope.PLATFORM,scope))).toList()));
  }
  if(!variants.isEmpty()){
   var first=variants.getFirst();boolean single=variants.size()==1;
   return new com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView("REGISTERED",single?first.bindingId():null,single?first.scope():null,single?first.tenantExecutionPoint():null,single?first.platformExecutionPoint():null,single?first.resourceExpression():null,single?first.credentialAdmission():null,true,variants);
  }
  var ids=new LinkedHashSet<String>();List<String> samples;
  try {samples=materialize(template,handler);}catch(AccessDeniedException unavailable){return attributeStatus("UNREGISTERED");}
  for(String path:samples) {
   var request=request(method,path);if(!resolvesTo(mapping,request,handler)||DefaultSecurityConfig.classifyAuthenticationProtocol(request).isPresent())continue;
   List<String> matches;
   try { matches=catalog.registeredBindingIds(request); }catch(com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.AmbiguousBindingException ambiguous){return attributeStatus("AMBIGUOUS");}
   if(matches.size()>1)return attributeStatus("AMBIGUOUS");ids.addAll(matches);
  }
  return ids.isEmpty()?attributeStatus("UNREGISTERED"):new com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView("REGISTERED",String.join(",",ids),null,null,null,null,null,false);
 }
 private static HttpResourceView.OperationAttributes operationAttributes(OperationRegistry registry,String point,Scope routeScope,Scope operationScope,String carrierScope) {
  if(routeScope!=Scope.PLATFORM_OR_TENANT && routeScope!=operationScope)
      return HttpResourceView.OperationAttributes.unavailable("NOT_APPLICABLE",point);
  final OperationRegistry.Operation operation;
  try {operation=registry.requireExecutionPoint(point);}catch(IllegalArgumentException missing){return HttpResourceView.OperationAttributes.unavailable("UNREGISTERED",point);}
  var attributes=operation.attributeSchema().attributes().entrySet().stream()
      .map(entry->new HttpResourceView.Attribute(entry.getKey().namespace().name(),entry.getKey().name(),entry.getValue().name()))
      .sorted(Comparator.comparing(HttpResourceView.Attribute::namespace).thenComparing(HttpResourceView.Attribute::name)).toList();
  List<WorkloadDependency> dependencies=operationScope.name().equals(carrierScope)?OperationContracts.workloadDependencies(point):List.of();
  return new HttpResourceView.OperationAttributes("REGISTERED",point,operation.action(),operation.resourceType(),attributes,"DIRECT_ENTRY_ONLY",dependencies);
 }
 private static boolean resolvesTo(RequestMappingHandlerMapping mapping,HttpServletRequest request,HandlerMethod handler){
  try {var selected=mapping.getHandler(request);return selected!=null&&selected.getHandler() instanceof HandlerMethod resolved&&sameRegisteredHandler(resolved,handler);}catch(Exception invalid){return false;}
 }
 private static String routeSample(com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Route route){
  String path=route.template();for(var variable:route.variables().entrySet())path=path.replace("{"+variable.getKey()+"}",switch(variable.getValue()){case UUID->"00000000-0000-0000-0000-000000000001";case POSITIVE_LONG,POSITIVE_INT->"2";default->"probe";});return path;
 }
 private static com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView attributeStatus(String status){return com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView.unavailable(status);}
 private static boolean routeMatches(com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Route route,String template,HandlerMethod handler){
  var expected=route.template().split("/",-1);var actual=template.split("/",-1);if(expected.length!=actual.length)return false;
  for(int i=0;i<actual.length;i++){
   if(!actual[i].startsWith("{")){if(!actual[i].equals(expected[i]))return false;continue;}
   if(!actual[i].endsWith("}"))return false;
   String name=actual[i].substring(1,actual[i].length()-1);Class<?> javaType=null;
   for(var parameter:handler.getMethodParameters()){
    var annotation=parameter.getParameterAnnotation(PathVariable.class);if(annotation==null)continue;
    String parameterName=!annotation.name().isBlank()?annotation.name():!annotation.value().isBlank()?annotation.value():parameter.getParameterName();if(name.equals(parameterName))javaType=parameter.getParameterType();
   }
   if(javaType==null)return false;
   if(!expected[i].startsWith("{")){
    if(javaType==String.class)continue;
    String literal=expected[i];if(javaType.isEnum()&&Arrays.stream(javaType.getEnumConstants()).anyMatch(v->((Enum<?>)v).name().equals(literal)))continue;
    return false;
   }
   var type=route.variables().get(expected[i].substring(1,expected[i].length()-1));
   if(javaType==long.class||javaType==Long.class){if(type!=com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.VariableType.POSITIVE_LONG)return false;}
   else if(javaType==int.class||javaType==Integer.class){if(type!=com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.VariableType.POSITIVE_INT)return false;}
   else if(javaType==UUID.class){if(type!=com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.VariableType.UUID)return false;}
   else if(javaType!=String.class)return false;
  }
  return true;
 }
 public void requireBusinessBinding(String method,String template,String scope){
  var catalog=this.catalog.snapshot();
  if(!Objects.equals(scope,TenantContext.getActiveScopeType()))deny();
  var ownership=resolveOwnership(method,template,catalog);
  if(!ownership.registered())deny();
  var mapping=ownership.mapping();
  var handler=ownership.handler();
  if(!handler.getBeanType().getName().startsWith("com.tiny.platform."))deny();
  var auth=SecurityContextHolder.getContext().getAuthentication();
  boolean admitted=false;
  for(String path:materialize(template,handler)) {
   var request=request(method,path);
   if(DefaultSecurityConfig.classifyAuthenticationProtocol(request).isPresent())deny();
   try {
    var selected=mapping.getHandler(request);
    if(selected==null||!(selected.getHandler() instanceof HandlerMethod resolved)||!sameRegisteredHandler(resolved,handler))continue;
   } catch(Exception failedMapping) {throw new AccessDeniedException("Actual mapping resolution required",failedMapping);}
   var result=catalog.authorize(()->auth,new RequestAuthorizationContext(request));
   admitted|=result!=null&&result.isGranted();
  }
  if(!admitted)deny();
 }
 /** Resolve against one current MVC registry per call, never cache across requests or authorize here. */
 private ResolvedOwnership resolveOwnership(String method,String template,TinyAuthorizationManager snapshot){
  var mapping=mappings.getObject();
  var handlers=mapping.getHandlerMethods().entrySet().stream()
   .filter(e->e.getKey().getPatternValues().contains(template))
   .filter(e->e.getKey().getMethodsCondition().getMethods().stream().anyMatch(v->v.name().equals(method))).toList();
  if(handlers.size()>1)return new ResolvedOwnership(mapping,null,"AMBIGUOUS");
  if(handlers.isEmpty()){
   // A concrete carrier may be owned by a constrained MVC variable route (e.g. /prepare/{verb}).
   // Prove the same actual handler using a persisted route sample; never infer ownership by prefix.
   var candidates=new LinkedHashSet<HandlerMethod>();
   var routes=snapshot.routes();
   for(var entry:mapping.getHandlerMethods().entrySet()){
    if(entry.getKey().getMethodsCondition().getMethods().stream().noneMatch(v->v.name().equals(method)))continue;
    for(var route:routes)if(route.method().equals(method)&&routeMatches(route,template,entry.getValue())
        &&resolvesTo(mapping,request(method,routeSample(route)),entry.getValue()))candidates.add(entry.getValue());
   }
   if(candidates.size()>1)return new ResolvedOwnership(mapping,null,"AMBIGUOUS");
   return candidates.isEmpty()?new ResolvedOwnership(mapping,null,"UNREGISTERED"):new ResolvedOwnership(mapping,candidates.iterator().next(),"REGISTERED");
  }
  return new ResolvedOwnership(mapping,handlers.getFirst().getValue(),"REGISTERED");
 }
 private record ResolvedOwnership(RequestMappingHandlerMapping mapping,HandlerMethod handler,String status){
  boolean registered(){return handler!=null;}
 }
 private static boolean sameRegisteredHandler(HandlerMethod resolved,HandlerMethod registered){
  HandlerMethod original=resolved.getResolvedFromHandlerMethod();
  return original==null?resolved.equals(registered):original.equals(registered);
 }
 private static List<String> materialize(String template,HandlerMethod handler){
  var paths=new ArrayList<String>();paths.add(template);
  for(var parameter:handler.getMethodParameters()){
   var annotation=parameter.getParameterAnnotation(PathVariable.class);if(annotation==null)continue;
   String name=!annotation.name().isBlank()?annotation.name():!annotation.value().isBlank()?annotation.value():parameter.getParameterName();
   if(name==null)throw new AccessDeniedException("Explicit code-owned route variable required");
   Class<?> type=parameter.getParameterType();
   List<String> values;
   if(type==UUID.class)values=List.of("00000000-0000-0000-0000-000000000001");
   else if(type==long.class||type==Long.class||type==int.class||type==Integer.class)values=List.of("1");
   else if(type.isEnum())values=Arrays.stream(type.getEnumConstants()).map(v->((Enum<?>)v).name()).toList();
   else if(type==String.class)values=List.of("1","probe","00000000-0000-0000-0000-000000000001","create");
   else throw new AccessDeniedException("Known code-owned route variable type required");
   if((long)paths.size()*values.size()>64)deny();
   var next=new ArrayList<String>();for(String path:paths)for(String value:values)next.add(path.replace("{"+name+"}",value));paths=next;
  }
  if(paths.stream().anyMatch(p->p.contains("{")||p.contains("}")))deny();return List.copyOf(paths);
 }
 private static HttpServletRequest request(String method,String path){var attributes=new HashMap<String,Object>();return (HttpServletRequest)Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),new Class<?>[]{HttpServletRequest.class},(proxy,operation,args)->switch(operation.getName()){
  case "getMethod"->method;case "getRequestURI","getServletPath"->path;case "getContextPath"->"";case "getDispatcherType"->jakarta.servlet.DispatcherType.REQUEST;case "getHttpServletMapping"->new jakarta.servlet.http.HttpServletMapping(){public String getMatchValue(){return "";}public String getPattern(){return "/";}public String getServletName(){return "dispatcherServlet";}public jakarta.servlet.http.MappingMatch getMappingMatch(){return jakarta.servlet.http.MappingMatch.DEFAULT;}};
  case "getAttribute"->attributes.get((String)args[0]);case "setAttribute"->{attributes.put((String)args[0],args[1]);yield null;}case "removeAttribute"->{attributes.remove((String)args[0]);yield null;}case "getAttributeNames"->Collections.enumeration(attributes.keySet());
  case "getParameterMap"->Map.of();case "getParameterNames","getHeaderNames"->Collections.emptyEnumeration();case "getHeaders"->Collections.emptyEnumeration();case "getLocale"->Locale.ROOT;case "getLocales"->Collections.enumeration(List.of(Locale.ROOT));
  case "toString"->method+" "+path;case "hashCode"->System.identityHashCode(proxy);case "equals"->proxy==args[0];
  default-> {Class<?> type=operation.getReturnType();if(type==boolean.class)yield false;if(type==int.class)yield 0;if(type==long.class)yield 0L;yield null;}
 });}
 private static void deny(){throw new AccessDeniedException("Only an exact code-owned business HTTP binding in the current scope is mutable");}
}
