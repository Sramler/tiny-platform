package com.tiny.platform.accesscontrol.domain.pbac;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
class GrantConditionContainmentTest {
    private final Attribute owner=new Attribute(Namespace.RESOURCE,"ownerId");
    private final Attribute subject=new Attribute(Namespace.SUBJECT,"id");
    @Test void restrictedSelfCannotBecomeAllOrAnotherRecipientsSelf() {
        var source=new Same(owner,subject);var issuer=Map.<Attribute,Value>of(subject,new Text("7"));
        assertFalse(GrantConditionContainment.covered(new Constant(true),List.of(source),issuer));
        assertFalse(GrantConditionContainment.covered(source,List.of(source),issuer));
        assertTrue(GrantConditionContainment.covered(new Equal(owner,new Text("7")),List.of(source),issuer));
    }
    @Test void extraConjunctionMayNarrowButUnionCannotBroaden() {
        var allowed=new Equal(owner,new Text("7"));var extra=new Equal(new Attribute(Namespace.RESOURCE,"status"),new Text("DRAFT"));
        assertTrue(GrantConditionContainment.covered(new All(List.of(allowed,extra)),List.of(allowed),Map.of()));
        assertFalse(GrantConditionContainment.covered(new Any(List.of(allowed,extra)),List.of(allowed),Map.of()));
    }
    @Test void unknownSubjectAndNegationNeverProveWidening() {
        assertFalse(GrantConditionContainment.covered(new Constant(true),List.of(new Not(new Same(owner,subject))),Map.of()));
        assertFalse(GrantConditionContainment.covered(new Constant(true),List.of(new Same(owner,subject)),Map.of()));
        assertFalse(GrantConditionContainment.covered(new Constant(true),List.of(),Map.of()));
    }
    @Test void unknownOrSubjectOnlyPredicatesCannotClaimRestrictedObjectRange() {
        assertTrue(GrantConditionContainment.mayBeUnrestricted(new Same(subject,subject)));
        assertTrue(GrantConditionContainment.mayBeUnrestricted(new Equal(subject,new Text("7"))));
        assertTrue(GrantConditionContainment.mayBeUnrestricted(new Equal(new Attribute(Namespace.RESOURCE,"scopeType"),new Text("PLATFORM"))));
        assertTrue(GrantConditionContainment.mayBeUnrestricted(new Compare(owner,Comparison.GTE,new IntegerValue(Long.MIN_VALUE))));
        assertTrue(GrantConditionContainment.mayBeUnrestricted(new Not(new Equal(owner,new Text("7")))));
    }
    @Test void explicitObjectConjunctionIsRestrictedButUnionNeedsIndependentProof() {
        var range=new Equal(owner,new Text("7"));
        assertFalse(GrantConditionContainment.mayBeUnrestricted(range));
        assertFalse(GrantConditionContainment.mayBeUnrestricted(new All(List.of(new Same(subject,subject),range))));
        assertFalse(GrantConditionContainment.mayBeUnrestricted(new Same(owner,subject)));
        var flag=new Attribute(Namespace.RESOURCE,"enabled");
        assertTrue(GrantConditionContainment.mayBeUnrestricted(new Any(List.of(new Equal(flag,new Flag(true)),new Equal(flag,new Flag(false))))));
        assertTrue(GrantConditionContainment.mayBeUnrestricted(new Any(List.of(range,new Constant(true)))));
    }
}
