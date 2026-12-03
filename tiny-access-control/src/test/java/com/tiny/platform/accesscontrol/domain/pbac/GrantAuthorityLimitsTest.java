package com.tiny.platform.accesscontrol.domain.pbac;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
class GrantAuthorityLimitsTest {
    final Attribute owner=new Attribute(Namespace.RESOURCE,"ownerId"),subject=new Attribute(Namespace.SUBJECT,"id");
    final String action="business:item:read",resource="item";
    @Test void explicitWideAndEmptyBoundedHaveDifferentSemantics(){
        assertTrue(GrantAuthorityLimits.unrestricted().covers(action,resource,new Constant(true),Map.of(),true));
        assertFalse(new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of()).covers(action,resource,new Constant(true),Map.of(),false));
    }
    @Test void boundedAuthorityBindsIssuerRatherThanFutureRecipient(){
        var limits=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry(action,resource,new Same(owner,subject))));
        var issuer=Map.<Attribute,Value>of(subject,new Text("7"));
        assertTrue(limits.covers(action,resource,new Equal(owner,new Text("7")),issuer,false));
        assertFalse(limits.covers(action,resource,new Equal(owner,new Text("8")),issuer,false));
        assertFalse(limits.covers(action,resource,new Same(owner,subject),issuer,false));
        assertFalse(limits.covers(action,resource,new Constant(true),issuer,false));
        assertFalse(limits.covers(action,resource,new Equal(owner,new Text("7")),issuer,true));
        assertFalse(limits.covers("business:item:delete",resource,new Equal(owner,new Text("7")),issuer,false));
        assertFalse(limits.covers(action,"other",new Equal(owner,new Text("7")),issuer,false));
    }
    @Test void duplicateAndImplicitWideDefinitionsAreRejected(){
        var entry=new GrantAuthorityLimits.Entry(action,resource,new Constant(true));
        assertThrows(IllegalArgumentException.class,()->new GrantAuthorityLimits(GrantAuthorityLimits.Mode.UNRESTRICTED,List.of(entry)));
        assertThrows(IllegalArgumentException.class,()->new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(entry,entry)));
    }
    @Test void fieldCeilingMustCoverBothRowConditionAndEachFieldMode(){
        var ceiling=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry(action,resource,new Equal(owner,new Text("7")),new FieldAccess.Rules(Set.of("name","amount"),Set.of("name")))));
        var own=new Equal(owner,new Text("7"));
        assertTrue(ceiling.covers(action,resource,own,Map.of(),false,new FieldAccess.Rules(Set.of("name"),Set.of("name"))));
        assertFalse(ceiling.covers(action,resource,own,Map.of(),false,new FieldAccess.Rules(Set.of("name"),Set.of("amount"))));
        assertFalse(ceiling.covers(action,resource,new Constant(true),Map.of(),false,new FieldAccess.Rules(Set.of("name"),Set.of())));
    }
    @Test void oldBoundedRowCeilingDoesNotImplyFieldGrantAuthority(){
        var ceiling=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry(action,resource,new Constant(true))));
        assertFalse(ceiling.covers(action,resource,new Constant(true),Map.of(),false,new FieldAccess.Rules(Set.of("name"),Set.of())));
        assertTrue(GrantAuthorityLimits.unrestricted().covers(action,resource,new Constant(true),Map.of(),false,new FieldAccess.Rules(Set.of("name"),Set.of())));
    }
}
