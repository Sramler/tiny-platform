import java.nio.file.*;import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;
/** Diagnostic owned menu fixture; not full-master or cluster capacity acceptance. */
class OwnedNavigationProfile {
 public static void main(String[] args)throws Exception{
  if(args.length!=2)throw new IllegalArgumentException("Restricted carrier snapshot and source aggregation required");
  String db="tp_pbac_"+UUID.randomUUID().toString().replace("-","");
  String url="jdbc:mysql://"+System.getenv().getOrDefault("DB_HOST","127.0.0.1")+":"+System.getenv().getOrDefault("DB_PORT","3306")+"/";
  String opts="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
  String user=System.getenv().getOrDefault("DB_USER","root"),password=System.getenv("DB_PASSWORD");if(password==null)throw new IllegalArgumentException("Explicit owned database credentials required");
  var admin=new JdbcTemplate(new DriverManagerDataSource(url+opts,user,password));admin.execute("CREATE DATABASE `"+db+"`");
  try{
   var jdbc=new JdbcTemplate(new DriverManagerDataSource(url+db+opts,user,password));
   jdbc.execute("CREATE TABLE menu(id BIGINT NOT NULL PRIMARY KEY,tenant_id BIGINT NULL,parent_id BIGINT NULL,sort INT NOT NULL DEFAULT 0,type INT NOT NULL DEFAULT 1,INDEX idx_menu_tenant_parent_sort(tenant_id,parent_id,sort),INDEX idx_menu_type(type)) ENGINE=InnoDB");
   var input=JsonMapper.builder().build().readTree(Files.readAllBytes(Path.of(args[0])));var rows=input.path("relations").path("menu");if(!rows.isArray())rows=input.path("menu");if(!rows.isArray())throw new IllegalArgumentException("Explicit captured menu rows required");
   for(var row:rows)jdbc.update("INSERT INTO menu(id,tenant_id,parent_id,sort,type) VALUES (?,?,?,?,?)",row.path("id").asLong(),row.path("tenant_id").isNull()?null:row.path("tenant_id").asLong(),row.path("parent_id").isNull()?null:row.path("parent_id").asLong(),row.path("sort").asInt(),row.path("type").asInt());
   var process=new ProcessBuilder("java","-cp",System.getProperty("java.class.path"),"ActualNavigationSqlBudget",args[1]);process.environment().put("DB_NAME",db);if(process.inheritIO().start().waitFor()!=0)throw new AssertionError("Owned navigation profiler failed");
  }finally{admin.execute("DROP DATABASE `"+db+"`");}
 }
}
