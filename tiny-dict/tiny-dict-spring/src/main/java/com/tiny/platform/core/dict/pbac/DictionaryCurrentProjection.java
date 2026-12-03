package com.tiny.platform.core.dict.pbac;

import java.sql.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import javax.sql.rowset.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Committed projection read under the owner's RR source and exact-object locks. Never writes. */
final class DictionaryCurrentProjection {
    private final DataSource source;
    private final DataSource projection;
    DictionaryCurrentProjection(DataSource source,DataSource projection){this.source=Objects.requireNonNull(source);this.projection=Objects.requireNonNull(projection);if(source==projection)throw new IllegalArgumentException("Dedicated current-read datasource required");}
    record Snapshot(CachedRowSet rows,List<List<Object>> fingerprint) implements AutoCloseable {
        @Override public void close(){try{rows.close();}catch(SQLException ex){throw new IllegalStateException(ex);}}
    }
    <T> List<T> read(String sql,Map<String,Object> args,Consumer<CachedRowSet> lock,RowMapper<T> mapping){
        if(!TransactionSynchronizationManager.isActualTransactionActive() || !TransactionSynchronizationManager.hasResource(source))
            throw new IllegalStateException("Current dictionary projection requires its owned source-fenced transaction");
        try(var candidate=snapshot(sql,args)){
            lock.accept(candidate.rows);candidate.rows.beforeFirst();
            try(var current=snapshot(sql,args)){
                if(!candidate.fingerprint.equals(current.fingerprint))throw new AccessDeniedException("Dictionary projection changed during authorization; retry the entire request");
                var result=new ArrayList<T>();int index=0;while(current.rows.next())result.add(mapping.mapRow(typed(current.rows),index++));return result;
            }
        }catch(SQLException ex){throw new org.springframework.dao.DataAccessResourceFailureException("Dictionary current projection unavailable",ex);}
    }

    <T> org.springframework.data.domain.Page<T> page(String relation,String alias,String predicate,String order,Map<String,Object> args,
            org.springframework.data.domain.Pageable pageable,Consumer<CachedRowSet> lock,RowMapper<T> mapping){
        var parameters=new HashMap<String,Object>(args);parameters.put("projectionLimit",pageable.getPageSize());parameters.put("projectionOffset",pageable.getOffset());
        String sql="WITH filtered AS (SELECT "+alias+".* FROM "+relation+" WHERE "+predicate+"), page_rows AS (SELECT "+alias+".* FROM filtered "+alias+" ORDER BY "+order+" LIMIT :projectionLimit OFFSET :projectionOffset), "
            +"proof_row AS (SELECT "+alias+".* FROM filtered "+alias+" WHERE NOT EXISTS(SELECT 1 FROM page_rows) ORDER BY "+order+" LIMIT 1), "
            +"selected AS (SELECT page_rows.*,0 __proof FROM page_rows UNION ALL SELECT proof_row.*,1 __proof FROM proof_row), "
            +"totals AS (SELECT COUNT(*) __total FROM filtered) SELECT selected.*,totals.__total FROM totals LEFT JOIN selected ON TRUE ORDER BY "+order.replace(alias+".","selected.");
        long[] total={0};
        var rows=read(sql,parameters,lock,(rs,index)->{total[0]=rs.getLong("__total");if(rs.getObject("id")==null)return null;T value=mapping.mapRow(rs,index);return rs.getInt("__proof")==0?value:null;});
        return new org.springframework.data.domain.PageImpl<>(rows.stream().filter(Objects::nonNull).toList(),pageable,total[0]);
    }
    private Snapshot snapshot(String sql,Map<String,Object> args)throws SQLException{
        // Same protocol as JdbcCurrent*RoleGrantReader: independent committed read, owner retains locks.
        Connection acquired=projection.getConnection();
        if(DataSourceUtils.isConnectionTransactional(acquired,source))throw new IllegalStateException("Current projection requires an independent connection");
        try(Connection connection=acquired){
            connection.setReadOnly(true);connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);connection.setAutoCommit(false);
            try{
                var parsed=NamedParameterUtils.parseSqlStatement(sql);var parameters=new MapSqlParameterSource(args);
                String expanded=NamedParameterUtils.substituteNamedParameters(parsed,parameters);Object[] values=NamedParameterUtils.buildValueArray(parsed,parameters,null);
                var factory=new org.springframework.jdbc.core.PreparedStatementCreatorFactory(expanded,NamedParameterUtils.buildSqlParameterList(parsed,parameters));
                try(var statement=factory.newPreparedStatementCreator(Arrays.asList(values)).createPreparedStatement(connection)){
                    statement.setQueryTimeout(5);
                    try(var result=statement.executeQuery()){
                        var rows=RowSetProvider.newFactory().createCachedRowSet();rows.populate(result);
                        var fingerprint=new ArrayList<List<Object>>();int columns=rows.getMetaData().getColumnCount();
                        while(rows.next()){var row=new ArrayList<Object>();for(int c=1;c<=columns;c++){Object value=rows.getObject(c);row.add(value instanceof byte[] bytes?Base64.getEncoder().encodeToString(bytes):value);}fingerprint.add(row);}
                        rows.beforeFirst();return new Snapshot(rows,fingerprint);
                    }
                }
            }finally{connection.rollback();}
        }
    }
    // CachedRowSet implementations need not implement JDBC 4.1 typed getObject.
    private static ResultSet typed(CachedRowSet rows){
        return (ResultSet)java.lang.reflect.Proxy.newProxyInstance(ResultSet.class.getClassLoader(),new Class<?>[]{ResultSet.class},(proxy,method,args)->{
            if(method.getName().equals("getObject")&&args!=null&&args.length==2&&args[1] instanceof Class<?> type){
                Object value=args[0] instanceof String column?rows.getObject(column):rows.getObject((Integer)args[0]);
                if(value==null||type.isInstance(value))return value;
                if(type==java.time.LocalDateTime.class&&value instanceof Timestamp timestamp)return timestamp.toLocalDateTime();
                if(type==Long.class&&value instanceof Number number)return number.longValue();
                if(type==Integer.class&&value instanceof Number number)return number.intValue();
                throw new SQLException("Unsupported typed dictionary projection value: "+type.getSimpleName());
            }
            try{return method.invoke(rows,args);}catch(java.lang.reflect.InvocationTargetException ex){throw ex.getCause();}
        });
    }
    static SortedSet<Long> ids(CachedRowSet rows,String column){
        try{var result=new TreeSet<Long>();while(rows.next()){long id=rows.getLong(column);if(!rows.wasNull())result.add(id);}rows.beforeFirst();return result;}
        catch(SQLException ex){throw new IllegalStateException("Dictionary lock candidate invalid",ex);}
    }
}
