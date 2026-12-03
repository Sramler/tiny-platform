package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuNavigation;
import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
/** Real source/strong-fence fixture; deliberately not a complete App or actual controller receipt. */
final class NativeStructuralNavigationMySqlIT extends PlatformApprovalPbacExecutionMySqlIT {
 private Object invoke(String name,Class<?>[] types,Object... args)throws Exception{var m=PlatformApprovalPbacExecutionMySqlIT.class.getDeclaredMethod(name,types);m.setAccessible(true);try{return m.invoke(this,args);}catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof Exception x)throw x;throw e;}}
 private Object field(String name)throws Exception{var f=PlatformApprovalPbacExecutionMySqlIT.class.getDeclaredField(name);f.setAccessible(true);return f.get(this);}
 private JdbcTemplate rows()throws Exception{return (JdbcTemplate)field("jdbc");}
 private PbacMenuNavigation navigation()throws Exception{return (PbacMenuNavigation)invoke("navigation",new Class<?>[]{});}
 private void fixtures(boolean tenant)throws Exception{
  invoke("enableMenuAdministration",new Class<?>[]{boolean.class},tenant);invoke("enableMenuNavigation",new Class<?>[]{boolean.class},tenant);
  JdbcTemplate db=rows();Long owner=tenant?21L:null;
  db.update("INSERT INTO menu(id,tenant_id,resource_level,name,title,path,icon,show_icon,sort,component,redirect,hidden,keep_alive,type,parent_id,enabled) VALUES(1001,?,?,'system','System','/system','',TRUE,0,'untrusted-code','/denied',FALSE,TRUE,0,NULL,TRUE),(1002,?,?,'middle','Middle','/system/middle','',FALSE,0,'','',FALSE,FALSE,0,1001,TRUE),(1003,?,?,'leaf','Allowed leaf','/system/middle/leaf','',FALSE,0,'/views/allowed','',FALSE,FALSE,1,1002,TRUE),(1004,?,?,'unused','Unused','/unused','',FALSE,0,'','',FALSE,FALSE,0,NULL,TRUE)",owner,tenant?"TENANT":"PLATFORM",owner,tenant?"TENANT":"PLATFORM",owner,tenant?"TENANT":"PLATFORM",owner,tenant?"TENANT":"PLATFORM");
  db.update("INSERT INTO permission(id,permission_code,enabled,normalized_tenant_id) VALUES(999,'system:entry:view',TRUE,?)",tenant?21:0);
  db.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated) VALUES(?,1001,0,0,999,FALSE)",owner);
  long permission=db.queryForObject("SELECT id FROM permission WHERE permission_code='access:menu:read' AND normalized_tenant_id=?",Long.class,tenant?21:0);
  db.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated) VALUES(?,1003,0,0,?,FALSE)",owner,permission);
  long rp=db.queryForObject("SELECT id FROM role_permission WHERE permission_id=880",Long.class);
  db.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=?","{\"kind\":\"equal\",\"attribute\":{\"namespace\":\"RESOURCE\",\"name\":\"id\"},\"expected\":{\"kind\":\"text\",\"value\":\"1003\"}}",rp);
 }
 @Test void tenantCurrentAllowedLeafGetsOnlyStructuralAncestorAndRevocationDropsWholeBranch()throws Exception{
  fixtures(true);var result=navigation().read();assertEquals(1,result.menus().size());var root=result.menus().getFirst();assertEquals(1001,root.id());assertEquals(MenuView.ProjectionKind.STRUCTURAL_ANCESTOR,root.projectionKind());assertEquals("",root.component());assertEquals("",root.redirect());assertFalse(root.keepAlive());assertNull(root.createdBy());assertEquals(1003,root.children().getFirst().children().getFirst().id());
  rows().update("DELETE rp FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='access:menu:read' AND rp.normalized_tenant_id=21");assertTrue(navigation().read().menus().isEmpty());
 }
 @Test void platformExplicitDirectoryDenyNeverPromotesAllowedLeaf()throws Exception{
  fixtures(false);assertEquals(1,navigation().read().menus().size());invoke("menuDeny",new Class<?>[]{String.class,String.class,String.class,PolicyModel.Condition.class},"deny-parent","navigation:menu:read","menu-navigation",new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("1001")));assertTrue(navigation().read().menus().isEmpty());
 }
 @Test void hiddenAncestorAndAuditFailureCannotLeakStructuralOrphan()throws Exception{
  fixtures(false);rows().update("UPDATE menu SET hidden=TRUE WHERE id=1002");assertTrue(navigation().read().menus().isEmpty());rows().update("UPDATE menu SET hidden=FALSE WHERE id=1002");
  var source=(javax.sql.DataSource)field("source");var manager=(org.springframework.transaction.PlatformTransactionManager)field("manager");var policies=(com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore)field("policies");var registry=(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry)field("registry");var clock=(java.time.Clock)field("clock");
  var failing=new PbacMenuNavigation(source,manager,policies,registry,clock,java.time.ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),record->{if(record.decision().reason().startsWith("STRUCTURAL_ANCESTOR"))throw new IllegalStateException("structural-audit-down");});
  assertThrows(IllegalStateException.class,failing::read);
 }
}
