package com.tiny.platform.accesscontrol.application.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.TrustedRiskAttributes;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.util.*;
/** Trusted-risk subset of the shared policy condition references; never invents missing facts. */
public final class TrustedRiskDependencies {
 private TrustedRiskDependencies(){}
 public static Set<PolicyModel.Attribute> referenced(Collection<PolicyModel.Condition> conditions){return trusted(PolicyFactDependencies.referenced(conditions));}
 public static Set<PolicyModel.Attribute> applicable(PolicyModel.Request request,Collection<PolicyModel.Grant> grants,Collection<PolicyModel.Policy> policies,Collection<PolicyModel.PlatformConstraint> constraints){return trusted(PolicyFactDependencies.applicable(request,grants,policies,constraints));}
 private static Set<PolicyModel.Attribute> trusted(Set<PolicyModel.Attribute> dependencies){var result=new HashSet<>(dependencies);result.retainAll(TrustedRiskAttributes.TYPES.keySet());return Set.copyOf(result);}
}
