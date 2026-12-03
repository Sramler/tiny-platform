import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.util.*;

/** Pure condition checks; no database or authentication material. */
public final class PlatformInitialRoleTransitionTest {
    public static void main(String[] args) {
        var subject=(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"));
        var field=(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency"));
        Condition original=new Equal(field,new Text("RECENT"));
        Condition moved=PlatformInitialRoleTransition.restricted(1481,original);
        require(moved.evaluate(Map.of(subject,new Text("1481"),field,new Text("RECENT")))==Match.TRUE);
        require(moved.evaluate(Map.of(subject,new Text("1481"),field,new Text("STALE")))==Match.FALSE);
        require(moved.evaluate(Map.of(subject,new Text("1481")))==Match.UNKNOWN);
        require(moved.evaluate(Map.of(subject,new Text("3287"),field,new Text("RECENT")))==Match.FALSE);
        require(moved.evaluate(Map.of(subject,new Text("3287")))==Match.FALSE);
        // Adding the restricted branch must preserve every other holder's old outcome.
        for(String actor:List.of("3287","3288","3289"))for(Condition old:List.of(new Constant(true),new Constant(false),original)) {
            var merged=new Any(List.of(old,moved));
            for(var facts:List.of(Map.<Attribute,Value>of(subject,new Text(actor)),Map.<Attribute,Value>of(subject,new Text(actor),field,new Text("RECENT")),Map.<Attribute,Value>of(subject,new Text(actor),field,new Text("STALE"))))
                require(merged.evaluate(facts)==old.evaluate(facts));
        }
        System.out.println("PASS: owner preservation, freshness, UNKNOWN and other-holder equivalence (32 checks)");
    }
    static void require(boolean result){if(!result)throw new AssertionError("Role source condition widened");}
}
