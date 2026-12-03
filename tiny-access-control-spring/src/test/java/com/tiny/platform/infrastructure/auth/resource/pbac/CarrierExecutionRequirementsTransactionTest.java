package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real service/validator/revision paths, with authenticated contexts and JDBC rows supplied by fixtures.
 * TransactionTemplate owns the boundary; these tests do not claim real-MySQL concurrency coverage. */
class CarrierExecutionRequirementsTransactionTest {
    private static final long ID=22004;
    private static final String RESET_PATH="/platform/identities/{userId}/password-reset";
    private static final String VIEW_PATH="/sys/api-endpoints/{id}";
    private static final Map<Long,String> ACTIONS=Map.of(1L,"platform:identity:password:read",2L,"platform:identity:password:reset",3L,"access:api-endpoint:view");

    @Test void publicClearCannotRemoveARealCompositePrerequisite() throws Exception {
        var f=new Fixture(true);
        var error=assertThrows(IllegalArgumentException.class,()->f.service.requirements(CarrierKind.API_ENDPOINT,ID,new ResourceRequirements("4",List.of())));
        assertTrue(error.getMessage().contains("实际执行检查不一致"));
        assertEquals(1,f.jdbc.executionReads);assertEquals(2,f.atoms.size());
        assertTrue(f.jdbc.businessWrites.isEmpty());assertTrue(f.audit.isEmpty());
        assertEquals(1,f.transactions.rollbacks);assertEquals(0,f.transactions.commits);
    }

    @Test void deletingTheOwnerCleansItsDeclarationsButStillChecksEveryOldAtom() throws Exception {
        var f=new Fixture(true);
        f.service.delete(CarrierKind.API_ENDPOINT,ID);
        assertEquals(0,f.jdbc.executionReads,"A deleted endpoint need not retain a runnable requirement expression");
        assertEquals(Set.of("1","2"),new HashSet<>(f.atoms));assertEquals(1,f.secondaryChanges);
        assertTrue(f.jdbc.businessWrites.stream().anyMatch(sql->sql.contains("requirements_revision=requirements_revision+1")));
        assertTrue(f.jdbc.businessWrites.stream().anyMatch(sql->sql.startsWith("DELETE FROM api_endpoint_permission_requirement")));
        assertTrue(f.jdbc.businessWrites.stream().anyMatch(sql->sql.startsWith("DELETE FROM api_endpoint WHERE")));
        assertEquals(2,f.audit.size());assertEquals(1,f.transactions.commits);assertEquals(0,f.transactions.rollbacks);
    }

    @Test void deletingOwnerCannotBypassItsIndependentRequirementsChangeAuthority() throws Exception {
        var f=new Fixture(true);f.denySecondary=true;
        assertThrows(AccessDeniedException.class,()->f.service.delete(CarrierKind.API_ENDPOINT,ID));
        assertEquals(1,f.secondaryChanges);assertTrue(f.jdbc.businessWrites.isEmpty());assertTrue(f.audit.isEmpty());
        assertEquals(1,f.transactions.rollbacks);assertEquals(0,f.transactions.commits);
    }

    @Test void deletingOwnerCannotBypassAnOldPermissionAtomRejection() throws Exception {
        var f=new Fixture(true);f.denyAtom=true;
        assertThrows(AccessDeniedException.class,()->f.service.delete(CarrierKind.API_ENDPOINT,ID));
        assertFalse(f.atoms.isEmpty());assertTrue(f.jdbc.businessWrites.isEmpty());assertTrue(f.audit.isEmpty());
        assertEquals(1,f.transactions.rollbacks);assertEquals(0,f.transactions.commits);
    }

    @Test void changingTheRouteChecksTheNewMappingAndRollsBackBeforeMutationAudit() throws Exception {
        var f=new Fixture(false);
        var before=new HashMap<>(f.jdbc.row);
        var error=assertThrows(IllegalArgumentException.class,()->f.service.update(CarrierKind.API_ENDPOINT,ID,
            new CarrierCommands.ApiEndpoint("test-endpoint","Reset",RESET_PATH,"POST",true)));
        assertTrue(error.getMessage().contains("实际执行检查不一致"));
        assertEquals("identity.global.password.reset",f.jdbc.lastExecutionPoint);
        assertTrue(f.jdbc.businessWrites.stream().anyMatch(sql->sql.startsWith("UPDATE api_endpoint SET name=")),"The new mapping is read after its SQL update");
        assertEquals(before,f.jdbc.row,"Fixture state is restored by the owning rollback callback");
        assertTrue(f.audit.isEmpty());assertEquals(1,f.transactions.rollbacks);assertEquals(0,f.transactions.commits);
    }

    @Test void titleOnlyEditDoesNotReinterpretHistoricalRequirements() throws Exception {
        var f=new Fixture(true);
        f.service.update(CarrierKind.API_ENDPOINT,ID,new CarrierCommands.ApiEndpoint("test-endpoint","New title",RESET_PATH,"POST",true));
        assertEquals(0,f.jdbc.executionReads);assertEquals("New title",f.jdbc.row.get("title"));
        assertEquals(1,f.audit.size());assertEquals(1,f.transactions.commits);assertEquals(0,f.transactions.rollbacks);
    }

    private static final class Fixture {
        final OperationRegistry registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        final Rows jdbc;final Transactions transactions;final CarrierTransaction authorization=mock(CarrierTransaction.class);
        final List<String> audit=new ArrayList<>(),atoms=new ArrayList<>();final PbacCarrierAdministration service;
        boolean denySecondary,denyAtom;int secondaryChanges;
        @SuppressWarnings("unchecked") Fixture(boolean composite) throws Exception {
            jdbc=new Rows(composite);transactions=new Transactions(jdbc);
            var tx=new TransactionTemplate(transactions);
            when(authorization.execute(eq(CarrierKind.API_ENDPOINT),anyBoolean(),anyString(),any())).thenAnswer(invocation->{
                boolean requirements=invocation.getArgument(1);String verb=invocation.getArgument(2);
                Function<CarrierTransaction.Context,Object> callback=invocation.getArgument(3);
                return tx.execute(status->callback.apply(context(requirements,verb)));
            });
            when(authorization.withAction(any(),eq(CarrierKind.API_ENDPOINT),eq(true),eq("change"),any())).thenAnswer(invocation->{
                secondaryChanges++;if(denySecondary)throw new AccessDeniedException("Independent requirement change denied");
                Function<CarrierTransaction.Context,Object> callback=invocation.getArgument(4);return callback.apply(context(true,"change"));
            });
            when(authorization.registeredAction(anyString())).thenReturn(true);
            doAnswer(invocation->{
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                Map<String,Object> before=invocation.getArgument(3);
                if("REQUIREMENT".equals(before.get("projectionKind"))){atoms.add(before.get("requiredPermissionId").toString());if(denyAtom)throw new AccessDeniedException("Permission atom denied");}
                return null;
            }).when(authorization).authorize(any(),anyString(),anyString(),anyMap(),anyMap());
            var carriers=mock(CarrierRows.class);
            when(carriers.row(any(),eq(ID))).thenAnswer(ignored->CarrierRows.aggregate(new HashMap<>(jdbc.row),jdbc.requirements));
            when(carriers.requirements(any(),eq(ID))).thenAnswer(ignored->List.copyOf(jdbc.requirements));
            CarrierHttpBindingOwnership bindings=new CarrierHttpBindingOwnership(){
                @Override public void requireBusinessBinding(String method,String uri,String scope){assertEquals("PLATFORM",scope);assertTrue(uri.equals(RESET_PATH)||uri.equals(VIEW_PATH));}
                @Override public HttpResourceView describe(String method,String uri,String scope){
                    String point=point(method);var operation=registry.requireExecutionPoint(point);
                    var attributes=new HttpResourceView.OperationAttributes("REGISTERED",point,operation.action(),operation.resourceType(),List.of(),"DIRECT_ENTRY_ONLY");
                    var variant=new HttpResourceView.Variant("test-binding",method,uri,"PLATFORM",null,point,null,null,null,attributes);
                    return new HttpResourceView("REGISTERED","test-binding","PLATFORM",null,point,null,null,true,List.of(variant));
                }
            };
            service=new PbacCarrierAdministration(mock(DataSource.class),transactions,mock(JdbcPolicyReleaseStore.class),registry,
                Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),new ObjectMapper(),ignored->{},
                (tenant,actor,kind,action,epoch,before,after)->audit.add(action),(tenant,actor,reason)->{},bindings);
            field(service,"jdbc",jdbc);field(service,"authorization",authorization);field(service,"rows",carriers);
        }
        CarrierTransaction.Context context(boolean requirements,String verb){return new CarrierTransaction.Context(registry,1481,null,CarrierKind.API_ENDPOINT,requirements,verb,
            new PolicyRelease(17,List.of(),List.of()),null,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),List.of(),Map.of(),Instant.MAX);}
    }

    private static String point(String method){return "POST".equals(method)?"identity.global.password.reset":"api-endpoint.view";}
    private static void field(Object target,String name,Object value)throws Exception{var field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);}
    private static Map<String,Object> requirement(long permission){return Map.of("permission_id",permission,"requirement_group",0,"negated",false);}

    private static final class Rows extends JdbcTemplate {
        Map<String,Object> row=new HashMap<>();List<Map<String,Object>> requirements;final List<String> businessWrites=new ArrayList<>();
        int executionReads;String lastExecutionPoint;
        Rows(boolean composite){row.putAll(Map.of("id",Long.toString(ID),"creatorId","1481","name","test-endpoint","title","Original title","uri",composite?RESET_PATH:VIEW_PATH,"method",composite?"POST":"GET","enabled",true));requirements=composite?List.of(requirement(1),requirement(2)):List.of(requirement(3));}
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args){
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            if(sql.startsWith("SELECT method,uri"))return List.of(Map.of("method",row.get("method"),"uri",row.get("uri")));
            if(sql.startsWith("SELECT permission_code,permission_name"))return List.of(Map.of("permission_code",ACTIONS.get(((Number)args[0]).longValue()),"permission_name","Test permission","enabled",true));
            if(sql.startsWith("SELECT b.id")){executionReads++;lastExecutionPoint=point(row.get("method").toString());return List.of(Map.of("binding_id",1L,"execution_point",lastExecutionPoint));}
            if(sql.startsWith("SELECT requirement_group"))return requirements;
            if(sql.startsWith("SELECT id,permission_code")){var values=new ArrayList<Map<String,Object>>();for(int i=0;i<args.length-1;i++)values.add(Map.of("id",args[i],"permission_code",ACTIONS.get(((Number)args[i]).longValue())));return values;}
            if(sql.startsWith("SELECT * FROM api_endpoint FORCE INDEX")||sql.startsWith("SELECT api_endpoint_id FROM"))return List.of();
            throw new AssertionError("Unexpected JDBC query: "+sql);
        }
        @Override public <T>List<T> queryForList(String sql,Class<T> type,Object... args){
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            if(sql.startsWith("SELECT requirements_revision"))return List.of(type.cast(4L));
            if(sql.startsWith("SELECT action FROM resource_operation_lock"))return List.of(type.cast(args[1]));
            throw new AssertionError("Unexpected typed query: "+sql);
        }
        @Override public int update(String sql,Object... args){
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            if(sql.startsWith("INSERT IGNORE INTO resource_operation_lock"))return 1;
            businessWrites.add(sql);
            if(sql.startsWith("UPDATE api_endpoint SET name=")){
                String[] columns=sql.substring(sql.indexOf(" SET ")+5,sql.indexOf(" WHERE ")).split(",");
                for(int i=0;i<columns.length;i++){String column=columns[i].substring(0,columns[i].indexOf('='));if(Set.of("name","title","uri","method","enabled").contains(column))row.put(column,args[i]);}
            }
            if(sql.startsWith("DELETE FROM api_endpoint_permission_requirement"))requirements=List.of();
            return 1;
        }
    }
    private static final class Transactions extends AbstractPlatformTransactionManager {
        final Rows jdbc;int commits,rollbacks;Map<String,Object> before;List<Map<String,Object>> requirementsBefore;
        Transactions(Rows jdbc){this.jdbc=jdbc;}
        @Override protected Object doGetTransaction(){return new Object();}
        @Override protected void doBegin(Object transaction,TransactionDefinition definition){before=new HashMap<>(jdbc.row);requirementsBefore=jdbc.requirements;}
        @Override protected void doCommit(DefaultTransactionStatus status){commits++;}
        @Override protected void doRollback(DefaultTransactionStatus status){rollbacks++;jdbc.row=new HashMap<>(before);jdbc.requirements=requirementsBefore;}
    }
}
