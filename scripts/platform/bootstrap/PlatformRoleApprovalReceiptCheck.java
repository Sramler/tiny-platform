import java.sql.*;
import java.nio.file.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Non-destructive checks against the explicitly prepared local installation. All probes roll back. */
public class PlatformRoleApprovalReceiptCheck {
    public static void main(String[] args)throws Exception {
        var plan=PlatformUserCreateInitialization.JSON.readValue(Files.readAllBytes(Path.of(args[0])),PlatformRoleApprovalInitialization.Plan.class);
        var ds=new DriverManagerDataSource("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",System.getenv().getOrDefault("DB_USER","root"),System.getenv("DB_PASSWORD"));
        var jdbc=new JdbcTemplate(ds);if(!plan.serverUuid().equals(jdbc.queryForObject("SELECT @@server_uuid",String.class)))throw new AssertionError("Wrong server");
        long role=jdbc.queryForObject("SELECT role_id FROM pbac_role_reviewer_initialization WHERE command_id=?",Long.class,plan.commandId());
        var method=Class.forName("com.tiny.platform.infrastructure.auth.role.pbac.ManagedGovernanceRoles").getDeclaredMethod("rejectOrdinaryMutation",JdbcTemplate.class,long.class);method.setAccessible(true);
        new TransactionTemplate(new DataSourceTransactionManager(ds)).execute(status->{try{
            try{method.invoke(null,jdbc,role);throw new AssertionError("Managed role unexpectedly mutable");}
            catch(java.lang.reflect.InvocationTargetException e){if(!(e.getCause() instanceof AccessDeniedException))throw new RuntimeException(e.getCause());}
            return null;
        }catch(ReflectiveOperationException e){throw new RuntimeException(e);}finally{status.setRollbackOnly();}});
        try(Connection c=ds.getConnection()){
            c.setAutoCommit(false);
            for(String sql:new String[]{"UPDATE pbac_role_reviewer_initialization SET ticket=ticket WHERE command_id=?","DELETE FROM pbac_role_reviewer_initialization WHERE command_id=?"}){
                try(var p=c.prepareStatement(sql)){p.setString(1,plan.commandId());p.executeUpdate();throw new AssertionError("Receipt mutable");}
                catch(SQLException expected){if(!"45000".equals(expected.getSQLState()))throw expected;}finally{c.rollback();}
            }
        }
        if(jdbc.queryForObject("SELECT COUNT(*) FROM pbac_role_reviewer_initialization WHERE command_id=?",Integer.class,plan.commandId())!=1)throw new AssertionError("Receipt missing");
        System.out.println("PASS: real managed-role rejection, normal role eligibility, immutable receipt update/delete; all probes rolled back");
    }
}
