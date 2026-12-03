package com.tiny.platform.core.dict.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import java.sql.*;
import java.util.*;
/** Uses precisely the same trusted SQL projection and types as the row predicate. */
final class DictionaryReadFacts {
 private DictionaryReadFacts(){}
 static Map<PolicyModel.Attribute,PolicyModel.Value> read(ResultSet rs,SqlPolicyQueryCompiler.Bindings binding)throws SQLException{
  var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
  for(var entry:binding.columns().entrySet()){
   Object value=rs.getObject(entry.getValue().substring(2));if(value==null)continue;
   var type=binding.schema().attributes().get(entry.getKey());
   PolicyModel.Value typed=switch(type){
    case TEXT -> new PolicyModel.Text(value.toString());
    case FLAG -> new PolicyModel.Flag(flag(value));
    case INTEGER -> new PolicyModel.IntegerValue(((Number)value).longValue());
    default -> throw new IllegalStateException("Unsupported dictionary read fact");
   };facts.put(entry.getKey(),typed);
  }return facts;
 }
 private static boolean flag(Object value){
  if(value instanceof Boolean flag)return flag;
  if(value instanceof Number number){
   var exact=new java.math.BigDecimal(number.toString());
   if(exact.compareTo(java.math.BigDecimal.ZERO)==0)return false;
   if(exact.compareTo(java.math.BigDecimal.ONE)==0)return true;
  }
  throw new org.springframework.security.access.AccessDeniedException("Invalid dictionary boolean fact");
 }
}
