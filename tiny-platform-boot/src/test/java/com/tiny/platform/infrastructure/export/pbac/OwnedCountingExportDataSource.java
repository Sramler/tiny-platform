package com.tiny.platform.infrastructure.export.pbac;
import java.lang.reflect.*;import java.sql.*;import java.util.*;import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
/** Test-only statement counter. Emits counts only, never SQL text or bind values. */
final class OwnedCountingExportDataSource extends org.springframework.jdbc.datasource.DriverManagerDataSource {
 final DataSource actual;final AtomicLong statements=new AtomicLong();final Map<String,AtomicLong> buckets=new java.util.concurrent.ConcurrentHashMap<>();
 OwnedCountingExportDataSource(DataSource actual){this.actual=actual;}
 void reset(){statements.set(0);buckets.clear();}
 Map<String,Long> counts(){var result=new TreeMap<String,Long>();buckets.forEach((k,v)->result.put(k,v.get()));return result;}
 public Connection getConnection()throws SQLException{return wrap(actual.getConnection());}
 public Connection getConnection(String user,String password)throws SQLException{return wrap(actual.getConnection(user,password));}
 Connection wrap(Connection connection){return(Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class[]{Connection.class},(p,m,a)->{Object result=call(m,connection,a);if(result instanceof Statement statement){String sql=a!=null&&a.length>0&&a[0] instanceof String text?text:"";Class<?> type=result instanceof CallableStatement?CallableStatement.class:result instanceof PreparedStatement?PreparedStatement.class:Statement.class;return Proxy.newProxyInstance(type.getClassLoader(),new Class[]{type},(sp,sm,sa)->{if(sm.getName().startsWith("execute")){statements.incrementAndGet();String query=sql.isEmpty()&&sa!=null&&sa.length>0&&sa[0] instanceof String text?text:sql;String lower=query.toLowerCase(java.util.Locale.ROOT);String bucket=lower.contains("pbac_workload_")?"workloadPip":lower.contains("pbac_delegation")?"delegation":lower.contains("role_assignment")||lower.contains("role_permission")?"userSourcePip":lower.contains("pbac_export_manifest")?"manifest":lower.contains("pbac_export_job")?"job":lower.contains("pbac_export_row_revision")||lower.contains("tenant_user")||lower.contains("user_scope_profile")?"rowOrCredentialPip":"other";buckets.computeIfAbsent(bucket,k->new AtomicLong()).incrementAndGet();}return call(sm,statement,sa);});}return result;});}
 static Object call(Method method,Object receiver,Object[] args)throws Throwable{try{return method.invoke(receiver,args);}catch(InvocationTargetException failure){throw failure.getCause();}}
}
