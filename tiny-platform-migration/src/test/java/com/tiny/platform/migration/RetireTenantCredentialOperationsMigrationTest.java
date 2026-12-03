package com.tiny.platform.migration;
import java.sql.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class RetireTenantCredentialOperationsMigrationTest {
 @Test void existingHttpBindingStopsRetirementBeforeAnyMutation()throws Exception{
  var c=mock(Connection.class);var s=mock(PreparedStatement.class);var r=mock(ResultSet.class);
  when(c.prepareStatement(anyString())).thenReturn(s);when(s.executeQuery()).thenReturn(r);when(r.next()).thenReturn(true);
  assertThrows(IllegalStateException.class,()->RetireTenantCredentialOperationsMigration.requireNoReferences(c,"system:user:credential:replace"));
  verify(s,never()).executeUpdate();verify(s).setString(1,"identity.tenant.password.replace");
  verify(c).prepareStatement("SELECT id,scope FROM api_resource_binding WHERE tenant_execution_point=? FOR UPDATE");
 }
 @Test void targetActionsCannotIncludeGlobalResetOrSelfService(){
  assertEquals(java.util.Set.of("system:user:credential:read","system:user:credential:replace"),RetireTenantCredentialOperationsMigration.ACTIONS);
 }
 @Test void platformScopeBindingIsCheckedIndependently()throws Exception{
  var c=mock(Connection.class);var tenant=mock(PreparedStatement.class);var platform=mock(PreparedStatement.class);var empty=mock(ResultSet.class);var occupied=mock(ResultSet.class);
  when(c.prepareStatement(contains("tenant_execution_point"))).thenReturn(tenant);
  when(c.prepareStatement(contains("platform_execution_point"))).thenReturn(platform);
  when(tenant.executeQuery()).thenReturn(empty);when(empty.next()).thenReturn(false);
  when(platform.executeQuery()).thenReturn(occupied);when(occupied.next()).thenReturn(true);
  assertThrows(IllegalStateException.class,()->RetireTenantCredentialOperationsMigration.requireNoReferences(c,"system:user:credential:read"));
  verify(platform).setString(1,"identity.tenant.password.read");verify(platform,never()).executeUpdate();
 }

}
