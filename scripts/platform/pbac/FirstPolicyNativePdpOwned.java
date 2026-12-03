import java.time.*;import java.util.*;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.jdbc.datasource.DriverManagerDataSource;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantReader;
/** Owned-schema probe for the real source reader, native codec, and grant AND policy kernel. No HTTP-authentication claim. */
class FirstPolicyNativePdpOwned {
 static void require(boolean value,String label){if(!value)throw new AssertionError(label);}
 public static void main(String[] args)throws Exception {
  String db=System.getenv("DB_NAME");if(db==null||!db.matches("tp_pbac_[a-f0-9]{32}"))throw new IllegalArgumentException("Owned schema only");
  var source=new DriverManagerDataSource("jdbc:mysql://"+System.getenv().getOrDefault("DB_HOST","127.0.0.1")+":"+System.getenv().getOrDefault("DB_PORT","3306")+"/"+db+"?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC",System.getenv().getOrDefault("DB_USER","root"),System.getenv("DB_PASSWORD"));
  var jdbc=new JdbcTemplate(source);var codec=new PolicyReleaseCodec();var release=codec.decode(jdbc.queryForObject("SELECT document FROM pbac_policy_release WHERE epoch=1",byte[].class));
  require(release.epoch()==1,"Official codec reads actual published document");
  long actor=jdbc.queryForObject("SELECT id FROM `user` WHERE username='OWNED_FIRST_POLICY_USER'",Long.class);
  var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");String action="platform:user:read",resource="platform-user";var now=Instant.now();
  var reader=new JdbcPlatformRoleGrantReader(source,ZoneOffset.UTC);
  var grants=reader.read(actor,action,now).stream().map(g->new PolicyModel.Grant(g.assignmentId()+":"+g.effectiveRoleId()+":"+g.permissionId(),Long.toString(g.permissionId()),Long.toString(actor),scope,action,resource,codec.decodeCondition(g.conditionDocument().getBytes(java.nio.charset.StandardCharsets.UTF_8)),g.startsAt(),g.endsAt())).toList();
  require(!grants.isEmpty(),"Real native source grant read");var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(Long.toString(actor)));
  var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,resource,true,facts,now);var pdp=new PolicyDecisionPoint();
  require(pdp.evaluate(request,grants,release.policies(),release.platformConstraints(),Set.of()).outcome()==PolicyModel.Outcome.ALLOW,"Current grant AND finite explicit policy");
  require(pdp.evaluate(request,List.of(),release.policies(),release.platformConstraints(),Set.of()).outcome()!=PolicyModel.Outcome.ALLOW,"Policy cannot manufacture missing grant");
  require(pdp.evaluate(request,grants,List.of(),release.platformConstraints(),Set.of()).outcome()!=PolicyModel.Outcome.ALLOW,"Grant cannot manufacture missing policy");
  var denied=new PolicyModel.PlatformConstraint("owned-mandatory-deny",action,resource,new PolicyModel.Constant(true));
  require(pdp.evaluate(request,grants,release.policies(),List.of(denied),Set.of()).outcome()==PolicyModel.Outcome.DENY,"Platform prohibition remains dominant");
  var foreign=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"999");
  require(pdp.evaluate(new PolicyModel.Request(Long.toString(actor),foreign,scope,action,resource,true,facts,now),grants,release.policies(),List.of(),Set.of()).outcome()==PolicyModel.Outcome.DENY,"Cross-scope cannot inherit initial policy");
  System.out.println("Real source reader + official stored codec + native grant AND policy/constraint/scope PDP PASS");
 }
}
