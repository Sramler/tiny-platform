import com.tiny.platform.migration.AccountPasswordMigration;
import java.sql.*;
import liquibase.database.core.MySQLDatabase;
import liquibase.database.jvm.JdbcConnection;
/** Transactional real-dev migration rehearsal; temporary receipt is connection-local, never a new database. */
class AccountPasswordMigrationRollbackCheck {
 static String one(Connection c,String sql)throws Exception{try(var s=c.createStatement();var r=s.executeQuery(sql)){if(!r.next())throw new AssertionError("Missing row");return r.getString(1);}}
 public static void main(String[] args)throws Exception{
  try(Connection c=DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",System.getenv().getOrDefault("DB_USER","root"),System.getenv("DB_PASSWORD"))){
   if(!"0".equals(one(c,"SELECT COUNT(*) FROM information_schema.PROCESSLIST WHERE DB=DATABASE() AND ID<>CONNECTION_ID()")))throw new IllegalStateException("Stop writers first");
   String hashSql="SELECT SHA2(GROUP_CONCAT(CONCAT(id,':',realm_key,':',credential_generation,':',SHA2(authentication_configuration,256)) ORDER BY id SEPARATOR '|'),256) FROM user_auth_credential";
   try(var s=c.createStatement()){s.execute("SET SESSION group_concat_max_len=1000000");s.execute("CREATE TEMPORARY TABLE account_password_migration_receipt(credential_id BIGINT PRIMARY KEY,user_id BIGINT,previous_realm VARCHAR(64),previous_generation BIGINT,material_sha256 CHAR(64))");}
   String before=one(c,hashSql),epoch=one(c,"SELECT epoch FROM pbac_policy_head WHERE id=1"),conditions=one(c,"SELECT SHA2(GROUP_CONCAT(CONCAT(role_permission_id,':',revision,':',condition_document) ORDER BY role_permission_id SEPARATOR '|'),256) FROM pbac_grant_condition");
   c.setAutoCommit(false);try{
    var db=new MySQLDatabase();db.setConnection(new JdbcConnection(c));new AccountPasswordMigration().execute(db);
    if(!"0".equals(one(c,"SELECT COUNT(*) FROM user_auth_credential WHERE authentication_type IN ('PASSWORD','TOTP') AND realm_key<>'GLOBAL'")))throw new AssertionError("Scoped material remains");
   }finally{c.rollback();}
   if(!before.equals(one(c,hashSql))||!epoch.equals(one(c,"SELECT epoch FROM pbac_policy_head WHERE id=1"))||!conditions.equals(one(c,"SELECT SHA2(GROUP_CONCAT(CONCAT(role_permission_id,':',revision,':',condition_document) ORDER BY role_permission_id SEPARATOR '|'),256) FROM pbac_grant_condition")))throw new AssertionError("Rollback mismatch");
   c.rollback();System.out.println("PASS real tiny_web account migration and rollback: credentials/configuration/generations, sources and policy head preserved");
  }
 }
}
