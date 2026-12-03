import java.time.Instant;
public final class StandingPolicyGovernanceTest {
 static StandingPolicyGovernance.Plan plan(long epoch,String deployment,String digest){return new StandingPolicyGovernance.Plan("00000000-0000-0000-0000-000000000001","bliu","STANDING_20261022",deployment,"server","tiny_web",epoch,digest,"a".repeat(64),"b".repeat(64),"c".repeat(64),Instant.parse("2026-10-22T00:00:00Z"));}
 public static void main(String[] args){String local="LOCAL_IDEA_DEV:/Users/bliu/code/tiny-platform:tiny_web";StandingPolicyGovernance.boundary(plan(12,local,"a".repeat(64)));reject(()->StandingPolicyGovernance.boundary(plan(11,local,"a".repeat(64))));reject(()->StandingPolicyGovernance.boundary(plan(12,"other-deployment","a".repeat(64))));reject(()->StandingPolicyGovernance.boundary(plan(12,local,"missing")));System.out.println("PASS: exact epoch/deployment/digest standing plan boundaries");}
 static void reject(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Expected rejection");}
}
