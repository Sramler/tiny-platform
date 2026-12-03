package com.tiny.platform.boot.pbac;

import java.lang.reflect.*;
import java.sql.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/** Observes actual JDBC execution in the owned database; does not replace responses, locks or transactions. */
final class CountingOwnedJdbcDataSource extends DelegatingDataSource {
    private final AtomicLong statements;
    CountingOwnedJdbcDataSource(DataSource target,AtomicLong statements){super(target);this.statements=statements;}
    @Override public Connection getConnection()throws SQLException{return connection(super.getConnection());}
    @Override public Connection getConnection(String user,String password)throws SQLException{return connection(super.getConnection(user,password));}
    private Connection connection(Connection target){
        return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,args)->{
            Object result=invoke(target,method,args);
            if(result instanceof Statement statement)return statement(statement);
            return result;
        });
    }
    private Statement statement(Statement target){
        Class<?> type=target instanceof CallableStatement?CallableStatement.class:target instanceof PreparedStatement?PreparedStatement.class:Statement.class;
        return (Statement)Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(proxy,method,args)->{
            if(method.getName().startsWith("execute"))statements.incrementAndGet();
            return invoke(target,method,args);
        });
    }
    private static Object invoke(Object target,Method method,Object[] args)throws Throwable{
        try{return method.invoke(target,args);}catch(InvocationTargetException failure){throw failure.getCause();}
    }
}
