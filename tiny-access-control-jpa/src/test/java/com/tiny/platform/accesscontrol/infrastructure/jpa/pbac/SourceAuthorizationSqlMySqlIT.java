package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Read-only MySQL derived rows: no schema, fixture table, or persistent data changes. */
class SourceAuthorizationSqlMySqlIT {
    private static final Instant NOW=Instant.parse("2026-10-27T00:00:00Z");
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    private static final Attribute ID=new Attribute(Namespace.RESOURCE,"id");
    private static final String ACTION="access:api-endpoint:view",RESOURCE="api-endpoint";
    @Test void activatedQueriesMatchObjectKernelIncludingUnknownDeniesAndMixedSources(){
        String password=System.getenv("DB_PASSWORD"),database=System.getenv("DB_NAME");
        if(password==null||database==null)throw new IllegalStateException("DB_PASSWORD and DB_NAME required; read-only acceptance");
        var jdbc=new NamedParameterJdbcTemplate(new DriverManagerDataSource("jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/"+database+"?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=10000",env("DB_USER","root"),password));
        var compiler=new SqlPolicyQueryCompiler();var pdp=new PolicyDecisionPoint();
        var query=new Request("1481",SCOPE,SCOPE,ACTION,RESOURCE,true,Map.of(),NOW);
        var binding=new SqlPolicyQueryCompiler.Bindings("r.tenant_id",Map.of(ID,"r.object_id"),new AttributeSchema(Map.of(ID,AttributeSchema.Type.TEXT)));
        var allow=new Policy("historical",SCOPE,ACTION,RESOURCE,Effect.ALLOW,new Equal(ID,new Text("21295")),Set.of());
        var deny=new Policy("deny",SCOPE,ACTION,RESOURCE,Effect.DENY,new Equal(ID,new Text("other")),Set.of());
        var legacy=grant("legacy",null);var direct=grant("direct",new SourceAuthorization("activation:direct",SCOPE,ACTION,RESOURCE,List.of()));
        var historical=grant("historical",new SourceAuthorization("activation:historical",SCOPE,ACTION,RESOURCE,List.of(allow)));
        var branches=List.of(List.of(direct),List.of(historical),List.of(legacy),List.of(direct,legacy),List.of(direct,historical));
        for(var sources:branches)for(var policies:List.of(List.<Policy>of(),List.of(allow),List.of(deny))){
            var plan=compiler.compile(query,sources,policies,List.of(),binding,NOW.plusSeconds(30));
            var actual=jdbc.queryForList("SELECT r.id FROM (SELECT 1 id, NULL tenant_id, '21295' object_id UNION ALL SELECT 2,NULL,'other' UNION ALL SELECT 3,NULL,NULL) r WHERE "+plan.predicate()+" ORDER BY r.id",plan.parameters(),Integer.class);
            var expected=new ArrayList<Integer>();
            for(int i=1;i<=3;i++){
                Map<Attribute,Value> facts=i==3?Map.of():Map.of(ID,new Text(i==1?"21295":"other"));
                var request=new Request("1481",SCOPE,SCOPE,ACTION,RESOURCE,true,facts,NOW);
                if(pdp.evaluate(request,sources,policies,List.of(),Set.of()).outcome()==Outcome.ALLOW)expected.add(i);
            }
            assertEquals(expected,actual);
        }
    }
    private static Grant grant(String id,SourceAuthorization proof){return new Grant(id,id,"1481",SCOPE,ACTION,RESOURCE,new Constant(true),NOW.minusSeconds(1),NOW.plusSeconds(60),proof);}
    private static String env(String name,String fallback){String value=System.getenv(name);return value==null?fallback:value;}
}
