package com.tiny.platform.core.dict.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.sql.ResultSet;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class DictionaryReadFactsTest {
 private final PolicyModel.Attribute enabled=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"typeEnabled");
 private SqlPolicyQueryCompiler.Bindings binding(){return new SqlPolicyQueryCompiler.Bindings("r.tenant_id",Map.of(enabled,"r.parent_enabled"),new AttributeSchema(Map.of(enabled,AttributeSchema.Type.FLAG)));}
 @Test void exactBooleansMatchSqlFacts()throws Exception{
  for(Object value:new Object[]{true,1,1L,new java.math.BigDecimal("1.0")}){var rs=mock(ResultSet.class);when(rs.getObject("parent_enabled")).thenReturn(value);assertEquals(new PolicyModel.Flag(true),DictionaryReadFacts.read(rs,binding()).get(enabled));}
  for(Object value:new Object[]{false,0,0L}){var rs=mock(ResultSet.class);when(rs.getObject("parent_enabled")).thenReturn(value);assertEquals(new PolicyModel.Flag(false),DictionaryReadFacts.read(rs,binding()).get(enabled));}
 }
 @Test void malformedParentFlagsCannotBecomeTrustedFacts()throws Exception{
  for(Object value:new Object[]{2,-1,256,new java.math.BigDecimal("1.5"),"true"}){var rs=mock(ResultSet.class);when(rs.getObject("parent_enabled")).thenReturn(value);assertThrows(AccessDeniedException.class,()->DictionaryReadFacts.read(rs,binding()));}
 }
 @Test void nullRemainsUnknownRatherThanFalse()throws Exception{var rs=mock(ResultSet.class);assertFalse(DictionaryReadFacts.read(rs,binding()).containsKey(enabled));}
}
