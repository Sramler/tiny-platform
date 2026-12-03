import java.util.*;
import java.time.Instant;
import tools.jackson.databind.ObjectMapper;
/** Receipt roundtrip/rejection tests; no datasource, installation, identity or authority writes. */
public final class ReviewedHumanWorkloadGovernanceReceiptTest {
    public static void main(String[] args) {
        var json=new ObjectMapper();var id=UUID.randomUUID();var hash="a".repeat(64);
        var grant=new ReviewedHumanWorkloadGovernance.GrantEntry(10,"example:read","example","grant:"+UUID.randomUUID());
        var first=new ReviewedHumanWorkloadGovernance.Entry(11,21,31,"first",1,hash,List.of(grant),Set.of("MENU:1"),"1");
        var second=new ReviewedHumanWorkloadGovernance.Entry(12,22,32,"second",1,hash,List.of(new ReviewedHumanWorkloadGovernance.GrantEntry(20,"example:approve","example","grant:"+UUID.randomUUID())),Set.of("MENU:1"),"1");
        var receipt=new ReviewedHumanWorkloadGovernance.Receipt("HUMAN_WORKLOAD_GOVERNANCE_V1",id,hash,List.of(first,second));
        String document=json.writeValueAsString(receipt);
        if(!receipt.equals(ReviewedHumanWorkloadGovernance.decodeReceipt(id,hash,document)))throw new AssertionError("Receipt roundtrip changed exact sources");
        reject(()->ReviewedHumanWorkloadGovernance.decodeReceipt(UUID.randomUUID(),hash,document));
        reject(()->ReviewedHumanWorkloadGovernance.decodeReceipt(id,"b".repeat(64),document));
        reject(()->ReviewedHumanWorkloadGovernance.decodeReceipt(id,hash,json.writeValueAsString(new ReviewedHumanWorkloadGovernance.Receipt("OTHER_PROTOCOL",id,hash,List.of(first,second)))));
        reject(()->ReviewedHumanWorkloadGovernance.decodeReceipt(id,hash,json.writeValueAsString(new ReviewedHumanWorkloadGovernance.Receipt(receipt.kind(),id,hash,List.of(first,first)))));
        reject(()->ReviewedHumanWorkloadGovernance.decodeReceipt(id,hash,json.writeValueAsString(new ReviewedHumanWorkloadGovernance.Receipt(receipt.kind(),id,hash,List.of(first)))));
        // Target decoding must not ask Jackson to instantiate abstract conditions from the full plan.
        var target=new ReviewedWorkloadRegistration.TargetBinding("standard_cluster","database","namespace","deployment","server",17,hash,hash,"operator");
        String wrapped=json.writeValueAsString(Map.of("target",target,"grantLimits",Map.of("condition",Map.of("unexpectedAbstractType",true))));
        if(!target.equals(json.treeToValue(json.readTree(wrapped).path("target"),ReviewedWorkloadRegistration.TargetBinding.class)))throw new AssertionError("Target-only cleanup decode failed");
        var directory=new com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Node("MENU:1",null,"System","DIRECTORY","/system","",true,List.of(new com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement(0,99,false)));
        var button=new com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Node("UI_ACTION:2","MENU:1","Propose","UI_ACTION","/system","propose",true,List.of(new com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement(0,3,false)));
        var catalog=new com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog(List.of(directory,button));
        var selected=new ReviewedHumanWorkloadGovernancePlan.Navigation(catalog.revision(),Set.of("MENU:1","UI_ACTION:2"));
        ReviewedHumanWorkloadGovernance.validateNavigationRequirements(catalog,selected,Set.of("workload:propose"),Map.of(3L,"workload:propose"));
        reject(()->ReviewedHumanWorkloadGovernance.validateNavigationRequirements(catalog,selected,Set.of("workload:read"),Map.of(3L,"workload:propose")));
        reject(()->ReviewedHumanWorkloadGovernance.validateNavigationRequirements(catalog,new ReviewedHumanWorkloadGovernancePlan.Navigation(catalog.revision(),Set.of("UI_ACTION:2")),Set.of("workload:propose"),Map.of(3L,"workload:propose")));
        reject(()->ReviewedHumanWorkloadGovernance.validateNavigationRequirements(catalog,new ReviewedHumanWorkloadGovernancePlan.Navigation(hash,selected.selectedKeys()),Set.of("workload:propose"),Map.of(3L,"workload:propose")));
        var start=Instant.parse("2026-11-17T10:00:00Z");var end=start.plusSeconds(1800);
        ReviewedHumanWorkloadGovernance.requireProvisionWindow(start,end,start.minusSeconds(1),true);
        reject(()->ReviewedHumanWorkloadGovernance.requireProvisionWindow(start,end,start.minusSeconds(1),false));
        ReviewedHumanWorkloadGovernance.requireProvisionWindow(start,end,start,false);
        ReviewedHumanWorkloadGovernance.requireProvisionWindow(start,end,end.minusSeconds(1),false);
        reject(()->ReviewedHumanWorkloadGovernance.requireProvisionWindow(start,end,end,false));
        reject(()->ReviewedHumanWorkloadGovernance.requireProvisionWindow(start,end,end,true));
        reject(()->ReviewedHumanWorkloadGovernance.requireProvisionWindow(start,start,start,true));
        System.out.println("HUMAN_GOVERNANCE_RECEIPT_PASS checks=18 NO_DATABASE_NO_PROVISION");
    }
    private static void reject(Runnable action){try{action.run();}catch(IllegalStateException|IllegalArgumentException expected){return;}throw new AssertionError("Mismatched original receipt accepted");}
}
