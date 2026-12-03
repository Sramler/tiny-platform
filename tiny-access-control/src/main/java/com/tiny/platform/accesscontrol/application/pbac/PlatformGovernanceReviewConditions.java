package com.tiny.platform.accesscontrol.application.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.util.List;

/** Current platform membership and role scope are fenced by the final executor, never by account names. */
public final class PlatformGovernanceReviewConditions {
    private PlatformGovernanceReviewConditions() {}
    public static Condition independent() {
        return new All(List.of(
            new Not(new Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")))),
            new Not(new Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId"))))));
    }
    public static Condition write() {
        var grant=new All(List.of(
            new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")),new Text("GRANT")),
            new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new Flag(true)),
            new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new Flag(true))));
        var revoke=new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")),new Text("REVOKE"));
        return new All(List.of(independent(),new Any(List.of(grant,revoke))));
    }
}
