package com.tiny.platform.boot.pbac;
import java.lang.reflect.Field;import java.util.*;import org.springframework.context.ApplicationContext;
import com.tiny.platform.numbering.api.*;
import com.tiny.platform.numbering.grpc.server.*;
/** Plug into the formal owned full-App runner with gRPC enabled/port0; not a standalone mock proof. */
public final class NumberingGrpcActualCompositionAssertions {
 private NumberingGrpcActualCompositionAssertions(){}
 public static Map<String,Object> verify(ApplicationContext app)throws Exception{
  if(!Boolean.TRUE.equals(app.getEnvironment().getProperty("tiny.numbering.grpc.enabled",Boolean.class)))throw new IllegalStateException("Explicit actual gRPC composition enablement required");
  var service=only(app,GrpcNumberingService.class);var numbers=only(app,AuthorizedNumberingFacade.class);var flows=only(app,AuthorizedNumberingBusinessFlowFacade.class);var regulatory=only(app,AuthorizedRegulatoryNumberingFacade.class);
  require(numbers.getClass().getName().equals("com.tiny.platform.numbering.pbac.PbacNumberingAllocationCommands"),"Actual allocation PBAC port");require(flows.getClass().getName().equals("com.tiny.platform.numbering.pbac.PbacNumberingBusinessFlowOperations"),"Actual business-flow PBAC port");require(regulatory.getClass().getName().equals("com.tiny.platform.numbering.pbac.PbacNumberingRegulatoryOperations"),"Actual regulatory PBAC port");
  for(var pair:Map.of("facade",numbers,"businessFlow",flows,"regulatory",regulatory).entrySet()){Field field=GrpcNumberingService.class.getDeclaredField(pair.getKey());field.setAccessible(true);require(field.get(service)==pair.getValue(),"Same actual authorized bean injected into generated service");}
  only(app,NumberingGrpcAuthenticationInterceptor.class);var admission=only(app,NumberingGrpcCredentialAdmission.class);require(admission.getClass().getName().equals("com.tiny.platform.core.oauth.security.pbac.JdbcNumberingGrpcCredentialAdmission"),"Actual original-proof/current-source credential admission");
  var methods=service.bindService().getMethods().stream().map(v->v.getMethodDescriptor().getFullMethodName()).sorted().toList();require(methods.size()==16,"Complete generated service16 methods");
  var servers=app.getBeansOfType(org.springframework.grpc.server.lifecycle.GrpcServerLifecycle.class);var bound=new ArrayList<Integer>();for(var lifecycle:servers.values()){require(lifecycle.isRunning()&&lifecycle.getPort()>0,"Actual gRPC server lifecycle listening");bound.add(lifecycle.getPort());}
  require(!bound.isEmpty(),"Formal App actually exposes generated service, not only a bean");
  // No database mutation: unauthenticated call must be rejected before actual final facade.
  for(int port:bound){var channel=io.grpc.ManagedChannelBuilder.forAddress("127.0.0.1",port).usePlaintext().build();try{
   try{com.tiny.platform.numbering.grpc.v1.NumberingServiceGrpc.newBlockingStub(channel).withDeadlineAfter(5,java.util.concurrent.TimeUnit.SECONDS).registerExternalNumber(com.tiny.platform.numbering.grpc.v1.RegisterExternalNumberRequest.getDefaultInstance());throw new AssertionError("No-proof gRPC call must deny");}catch(io.grpc.StatusRuntimeException rejection){require(rejection.getStatus().getCode()==io.grpc.Status.Code.UNAUTHENTICATED,"Generated listening endpoint must use credential interceptor");}
  }finally{channel.shutdownNow().awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);}}
  return Map.of("evidenceLevel","ACTUAL_FULL_APP_GENERATED_GRPC_COMPOSITION_AND_UNAUTHENTICATED_TRANSPORT","methodCount",16,"actualFinalPorts",List.of(numbers.getClass().getName(),flows.getClass().getName(),regulatory.getClass().getName()),"credentialAdmission",admission.getClass().getName(),"listeningCount",bound.size(),"noOriginalProofRejected",true,"authenticatedBusinessEffects","REQUIRES_SEPARATE_CURRENT_SOURCE_MYSQL_TCP_CASES");
 }
 private static<T>T only(ApplicationContext app,Class<T> type){var beans=app.getBeansOfType(type);require(beans.size()==1,"Exactly one actual bean for "+type.getName());return beans.values().iterator().next();}
 private static void require(boolean b,String what){if(!b)throw new IllegalStateException(what);}
}
