package com.tiny.platform.accesscontrol.application.pbac;

import java.time.Instant;
import java.util.*;

/** Additional per-operation proof. It never replaces a grant, a policy or mandatory business checks. */
public final class OperationVerification {
    private OperationVerification() {}
    public enum Method { PASSWORD, TOTP }
    /** Authorization predicates describe business scope; step-up belongs to resource security configuration. */
    public static void requireResourceConfiguration(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Condition condition) {
        if (PolicyFactDependencies.referenced(List.of(condition)).contains(
                new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Attribute(
                    com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Namespace.ENVIRONMENT,"totpRecency"))) {
            throw new IllegalArgumentException("Configure secondary verification in resource security, not authorization predicates");
        }
    }
    public record Requirement(String action,String revision,boolean required,Set<Method> methods,int maxAgeSeconds) {
        public Requirement {
            if(action==null||!action.matches("[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}"))throw new IllegalArgumentException("Canonical operation action required");
            if(revision==null||!revision.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical verification revision required");
            Long.parseLong(revision);methods=Set.copyOf(methods);
            if(required&&(methods.isEmpty()||maxAgeSeconds<30||maxAgeSeconds>1800)
                ||!required&&(!methods.isEmpty()||maxAgeSeconds!=0))throw new IllegalArgumentException("Required verification needs explicit supported methods and 30–1800 seconds");
        }
        public static Requirement absent(String action){return new Requirement(action,"0",false,Set.of(),0);}
    }
    /** Read-only protocol constraints; configurable step-up never replaces credential mutation checks. */
    public record Configuration(String action,String revision,boolean required,Set<Method> methods,int maxAgeSeconds,List<String> mandatoryChecks){
        public static Configuration of(Requirement r,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){return new Configuration(r.action(),r.revision(),r.required(),r.methods(),r.maxAgeSeconds(),mandatoryChecks(registry.requireAction(r.action()).executionPoints()));}
        private static List<String> mandatoryChecks(Set<String> points){
            if(points.contains("identity.global.delete"))return List.of("禁止删除本人或内置账号，删除后全账号会话失效。");
            if(points.contains("identity.global.password.reset"))return List.of("独立重置权限、目标凭据世代及全账号会话失效继续校验。");
            if(points.contains("identity.self.password.change")||points.contains("identity.platform.self.password.change"))return List.of("本人改密必须校验真实旧密码、原始凭据及材料世代，配置不能替代。");
            if(points.stream().anyMatch(point->point.matches("identity\\.(platform\\.)?self\\.totp\\.(setup|activate|revoke)")))return List.of("因子变更校验本人原始凭据、材料归属及世代；激活校验新因子的真实验证码，解绑需明确确认。", "因子变更使全账号旧会话失效。");
            return List.of();
        }
    }
    public static final class Required extends RuntimeException {
        private final Requirement requirement;
        public Required(Requirement requirement){super("Operation verification required; retain the draft and confirm submission after verification");this.requirement=Objects.requireNonNull(requirement);}
        public Requirement requirement(){return requirement;}
    }
    @FunctionalInterface public interface Gate {
        Instant check(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request request,Instant validUntil);
    }
    /** HTTP-only evidence reader, installed after original admission; background work cannot fabricate it. */
    private static final ThreadLocal<java.util.function.Function<String,Object>> EVIDENCE=new ThreadLocal<>();
    public static Object evidence(String key){var reader=EVIDENCE.get();return reader==null?null:reader.apply(key);}
    public static AutoCloseable bind(java.util.function.Function<String,Object> reader){
        var old=EVIDENCE.get();var thread=Thread.currentThread();EVIDENCE.set(Objects.requireNonNull(reader));
        return ()->{if(Thread.currentThread()!=thread||EVIDENCE.get()!=reader)throw new IllegalStateException("Verification evidence requires owner-thread LIFO cleanup");if(old==null)EVIDENCE.remove();else EVIDENCE.set(old);};
    }
}
