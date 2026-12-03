package com.tiny.platform.accesscontrol.application.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.TrustedRiskAttributes;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.Instant;
import java.util.*;
/** Application PIP scope, explicitly bound by trusted admission/worker adapters. Pure domain requests never read this context. */
public final class TrustedRiskFactsPip {
 private static final ThreadLocal<TrustedRiskFactsPort> CURRENT=new ThreadLocal<>();
 private TrustedRiskFactsPip(){}
 public static Scope bind(TrustedRiskFactsPort provider){var old=CURRENT.get();CURRENT.set(Objects.requireNonNull(provider));return new Scope(Thread.currentThread(),provider,old);}
 public record Result(PolicyModel.Request request,Instant validUntil){}
 public static Result enrich(PolicyModel.Request request,Instant until,Set<PolicyModel.Attribute> dependencies){
  var facts=new HashMap<>(request.facts());TrustedRiskAttributes.TYPES.keySet().forEach(facts::remove);
  dependencies=Set.copyOf(dependencies);if(dependencies.stream().anyMatch(a->!TrustedRiskAttributes.TYPES.containsKey(a)))throw new IllegalArgumentException("Registered risk dependencies required");
  var port=CURRENT.get();
  if(port!=null&&!dependencies.isEmpty()){
   var subject=new TrustedRiskFactsPort.SubjectBinding(request.subjectId(),request.subjectScope());if(!port.supports(subject))return result(request,until,facts);var captured=port.capture(subject);captured.requireFresh(subject,captured.observedAt());facts.putAll(captured.facts());
   request=new PolicyModel.Request(request.subjectId(),request.subjectScope(),request.resourceScope(),request.action(),request.resourceType(),request.subjectEnabled(),request.facts(),captured.observedAt());
   var deadline=captured.deadlineFor(dependencies);if(deadline.isBefore(until))until=deadline;port.guardPhase(captured,until);
  }
  // Unbound provider leaves registered fields absent: UNKNOWN, including under NOT. Never client facts/default TRUSTED.
  return result(request,until,facts);
 }
 public static void requireBound(){if(CURRENT.get()==null)throw new IllegalStateException("Trusted operation verification provider required by command adapter");}
 public static Instant verifyOperation(PolicyModel.Request request,Instant until){var port=CURRENT.get();return port==null?until:port.verifyOperation(request,until);}
 private static Result result(PolicyModel.Request request,Instant until,Map<PolicyModel.Attribute,PolicyModel.Value> facts){return new Result(new PolicyModel.Request(request.subjectId(),request.subjectScope(),request.resourceScope(),request.action(),request.resourceType(),request.subjectEnabled(),facts,request.now()),until);
 }
 public static final class Scope implements AutoCloseable {
  private final Thread thread;private final TrustedRiskFactsPort current,previous;private boolean closed;
  private Scope(Thread t,TrustedRiskFactsPort c,TrustedRiskFactsPort p){thread=t;current=c;previous=p;}
  public void close(){if(closed)return;if(thread!=Thread.currentThread()||CURRENT.get()!=current)throw new IllegalStateException("Risk PIP requires owner-thread LIFO cleanup");closed=true;if(previous==null)CURRENT.remove();else CURRENT.set(previous);}
 }
}
