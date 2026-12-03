import java.sql.*;
import java.util.*;
import com.tiny.platform.infrastructure.auth.resource.pbac.NavigationRequirementRows;
public class AccessRequirementsReadProbe {
 public static void main(String[] args) throws Exception {
  String host=System.getenv("DB_HOST"), port=System.getenv().getOrDefault("DB_PORT","3306");
  try(Connection c=DriverManager.getConnection("jdbc:mysql://"+host+":"+port+"/tiny_web",System.getenv("DB_USER"),System.getenv("DB_PASSWORD"))) {
   c.setReadOnly(true);c.setAutoCommit(false);
   try {
    for(String carrier:List.of("menu","ui_action")) {
     String sql="SELECT "+(carrier.equals("menu")?"c.type":"1")+" AS menu_type,r.tenant_id,r."+carrier+"_id,r.permission_id,r.requirement_group,r.negated,p.permission_code,p.enabled FROM "+carrier+"_permission_requirement r JOIN "+carrier+" c ON c.id=r."+carrier+"_id LEFT JOIN permission p ON p.id=r.permission_id AND p.normalized_tenant_id=COALESCE(c.tenant_id,0) WHERE c.enabled=1 AND ((c.tenant_id IS NULL AND c.resource_level='PLATFORM') OR (c.tenant_id IS NOT NULL AND c.resource_level='TENANT')) ORDER BY c.tenant_id,c.id,r.id";
     Map<Long,List<Map<String,Object>>> scopes=new HashMap<>();Set<String> types=new TreeSet<>();int count=0,structural=0;
     try(Statement s=c.createStatement();ResultSet r=s.executeQuery(sql)) {
      while(r.next()) {
       Map<String,Object> row=new HashMap<>();for(int i=1;i<=r.getMetaData().getColumnCount();i++){Object v=r.getObject(i);row.put(r.getMetaData().getColumnLabel(i),v);if(v!=null)types.add(r.getMetaData().getColumnLabel(i)+":"+v.getClass().getSimpleName());}
       if(carrier.equals("menu") && ((Number)row.get("menu_type")).intValue()==0){structural++;continue;}
       Long tenant=row.get("tenant_id")==null?null:((Number)row.get("tenant_id")).longValue();scopes.computeIfAbsent(tenant,x->new ArrayList<>()).add(row);count++;
      }
     }
     // Checks actual JDBC decoding only; runtime operation registration is covered by separate catalog tests.
     int accepted=0,rejected=0;
     for(var e:scopes.entrySet()) {
       for(var row:e.getValue())try {NavigationRequirementRows.parse(List.of(row),e.getKey(),carrier+"_id","enabled",action->action!=null&&!action.isBlank());accepted++;} catch(org.springframework.security.access.AccessDeniedException failure){System.out.println("rejected row="+row);rejected++;}
     }
     System.out.println("pageOrActionAccepted="+accepted+", pageOrActionRejected="+rejected+", structuralRequirementsExcluded="+structural);
     System.out.println(carrier+": parsed="+count+", scopes="+scopes.size()+", jdbcTypes="+types);
    }
   } finally {c.rollback();System.out.println("readOnly=true; transaction=ROLLED_BACK; writes=0");}
  }
 }
}
