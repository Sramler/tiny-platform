package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.adapter.web.api.RoleNavigationGrantUseCase.*;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.*;
import com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition;
import com.tiny.platform.identityaccess.application.service.GrantConditionCommands;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SharedFunctionScopeTest {
    static final String YES="{\"kind\":\"constant\",\"value\":true}",NO="{\"kind\":\"constant\",\"value\":false}";
    Node node=new Node("UI_ACTION:3","MENU:1","Edit","UI_ACTION","/test","edit",true,List.of(new Requirement(0,11,false),new Requirement(0,12,false)));
    SharedScope scope=new SharedScope(node.key(),0,Set.of(11L,12L));
    GrantConditionCommands.View view(long id,String type,String condition){return new GrantConditionCommands.View("1",""+id,"0",condition,List.of(),null,type);}
    Command command(SharedScope shared){return new Command(UUID.randomUUID(),"0","a".repeat(64),Set.of(),Set.of(),List.of(new Addition(11,"0",YES),new Addition(12,"0",YES)),List.of(),Set.of(),"b".repeat(64),List.of(shared));}
    void verify(SharedScope shared,Map<Long,GrantConditionCommands.View> views){RoleNavigationGrants.verifySharedScope(List.of(node),Set.of(node.key()),command(shared),shared,views);}
    @Test void sameObjectAndSchemaCanShareOneRange(){assertDoesNotThrow(()->verify(scope,Map.of(11L,view(11,"item",YES),12L,view(12,"item",YES))));}
    @Test void crossObjectCannotImplicitlyCopyRange(){assertThrows(IllegalArgumentException.class,()->verify(scope,Map.of(11L,view(11,"item",YES),12L,view(12,"dataset",YES))));}
    @Test void existingDifferentRangesRequireExplicitMerge(){var views=Map.of(11L,view(11,"item",YES),12L,view(12,"item",NO));assertThrows(IllegalArgumentException.class,()->verify(scope,views));assertDoesNotThrow(()->verify(new SharedScope(node.key(),0,scope.permissionIds(),true),views));}
    @Test void partialOrUnselectedFunctionRejected(){var views=Map.of(11L,view(11,"item",YES),12L,view(12,"item",YES));assertThrows(IllegalArgumentException.class,()->RoleNavigationGrants.verifySharedScope(List.of(node),Set.of(),command(scope),scope,views));assertThrows(IllegalArgumentException.class,()->verify(new SharedScope(node.key(),1,scope.permissionIds()),views));}
    @Test void staleSourceAndDifferentSchemaRejected(){var stale=new GrantConditionCommands.View("1","12","1",YES,List.of(),null,"item");assertThrows(IllegalArgumentException.class,()->verify(scope,Map.of(11L,view(11,"item",YES),12L,stale)));var different=new GrantConditionCommands.View("1","12","0",YES,List.of(new GrantConditionCommands.AttributeView("RESOURCE","id","TEXT")),null,"item");assertThrows(IllegalArgumentException.class,()->verify(scope,Map.of(11L,view(11,"item",YES),12L,different)));}

    @Test void independentReferenceScopeIsNotCopiedFromTheFunction() {
        node=new Node(node.key(),node.parentKey(),node.title(),node.kind(),node.path(),node.actionKey(),true,
            List.of(new Requirement(0,11,false),new Requirement(0,12,false),new Requirement(0,13,false)),false,"","revision",List.of(11L,12L),List.of(13L));
        var ownerOnly=new SharedScope(node.key(),0,Set.of(11L,12L));
        // The independent reference targets another object; it must be configured separately.
        assertDoesNotThrow(()->verify(ownerOnly,Map.of(11L,view(11,"item",YES),12L,view(12,"item",YES))));
        assertThrows(IllegalArgumentException.class,()->verify(new SharedScope(node.key(),0,Set.of(11L,12L,13L)),Map.of(11L,view(11,"item",YES),12L,view(12,"item",YES),13L,view(13,"item",YES))));
        assertEquals(3,node.requirements().size(),"complete requirements remain available to final grant proof");
    }

    @Test void negativeAndFixedConstraintsCannotBeErasedByClassification() {
        node=new Node(node.key(),node.parentKey(),node.title(),node.kind(),node.path(),node.actionKey(),true,
            List.of(new Requirement(0,11,false),new Requirement(0,12,false),new Requirement(0,13,true)),false,"","revision",List.of(11L,12L),List.of());
        assertThrows(IllegalArgumentException.class,()->verify(scope,Map.of(11L,view(11,"item",YES),12L,view(12,"item",YES))));
        node=new Node(node.key(),node.parentKey(),node.title(),node.kind(),node.path(),node.actionKey(),true,
            List.of(new Requirement(0,11,false),new Requirement(0,12,false),new Requirement(0,13,false,NO)),false,"","revision",List.of(11L,12L),List.of(13L));
        assertDoesNotThrow(()->verify(scope,Map.of(11L,view(11,"item",YES),12L,view(12,"item",YES))));
        assertEquals(NO,node.requirements().get(2).fixedGrantCondition());
    }
    @Test void governanceCeilingCannotBeHiddenInsideSharedFunctionRange() {
        var governance=new GrantConditionCommands.View("1","12","0",YES,List.of(),null,"item",null,Set.of(),Set.of(),Map.of(),true);
        assertThrows(IllegalArgumentException.class,()->verify(scope,Map.of(11L,view(11,"item",YES),12L,governance)));
    }

}
