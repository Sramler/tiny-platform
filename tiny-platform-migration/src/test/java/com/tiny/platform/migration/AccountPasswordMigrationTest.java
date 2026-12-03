package com.tiny.platform.migration;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AccountPasswordMigrationTest {
 @Test void autoCommitConnectionIsRejectedBeforeCredentialAccess() throws Exception {
  var connection=org.mockito.Mockito.mock(java.sql.Connection.class);
  org.mockito.Mockito.when(connection.getAutoCommit()).thenReturn(true);
  var database=org.mockito.Mockito.mock(liquibase.database.Database.class);
  org.mockito.Mockito.when(database.getConnection()).thenReturn(new liquibase.database.jvm.JdbcConnection(connection));
  org.mockito.Mockito.clearInvocations(connection);
  var failure=assertThrows(liquibase.exception.CustomChangeException.class,()->new AccountPasswordMigration().execute(database));
  assertTrue(failure.getMessage().contains("credential contents suppressed"));
  org.mockito.Mockito.verify(connection).getAutoCommit();
  org.mockito.Mockito.verifyNoMoreInteractions(connection);
 }
 @Test void realmChangesPreserveOwnerAndBusinessScope(){
  var owner=new Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")));
  var scope=new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new Text("PLATFORM"));
  var original=new All(List.of(owner,scope,new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new Text("PLATFORM"))));
  assertEquals(new All(List.of(owner,scope,new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new Text("GLOBAL")))),AccountPasswordMigration.accountRealm(original));
 }
 @Test void compatibilityBranchesCollapse(){
  var global=new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new Text("GLOBAL"));
  var value=AccountPasswordMigration.accountRealm(new Any(List.of(global,new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new Text("PLATFORM")))));
  assertEquals(new Any(List.of(global)),value);
 }
 @Test void negatedScopedCredentialStopsMigration(){assertThrows(IllegalStateException.class,()->AccountPasswordMigration.accountRealm(new Not(new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new Text("TENANT:1")))));}
 @Test void unrelatedConditionsStayUntouched(){var condition=new Not(new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),new Text("TENANT")));assertEquals(condition,AccountPasswordMigration.accountRealm(condition));}
}
