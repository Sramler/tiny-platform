package com.tiny.platform.application.dict.pbac;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;

/** Independent current-read capacity; never borrows from the owner's transaction pool. */
public final class DictionaryProjectionPool implements AutoCloseable {
    private final HikariDataSource pool;
    DictionaryProjectionPool(DataSource primary,int size,long timeout){
        if(!(primary instanceof HikariDataSource configured)||configured.getJdbcUrl()==null)throw new IllegalStateException("Dictionary projection requires configured Hikari JDBC datasource");
        if(size<1||size>16||timeout<250||timeout>10000)throw new IllegalArgumentException("Invalid dictionary current-read pool bounds");
        var config=new HikariConfig();config.setPoolName("dictionary-current-read");config.setJdbcUrl(configured.getJdbcUrl());config.setUsername(configured.getUsername());config.setPassword(configured.getPassword());
        if(configured.getDriverClassName()!=null)config.setDriverClassName(configured.getDriverClassName());
        config.setDataSourceProperties(configured.getDataSourceProperties());config.setConnectionInitSql(configured.getConnectionInitSql());config.setCatalog(configured.getCatalog());config.setSchema(configured.getSchema());
        config.setReadOnly(true);config.setTransactionIsolation("TRANSACTION_READ_COMMITTED");config.setAutoCommit(false);config.setMaximumPoolSize(size);config.setMinimumIdle(0);config.setConnectionTimeout(timeout);config.setValidationTimeout(Math.min(timeout,2000));config.setInitializationFailTimeout(-1);
        pool=new HikariDataSource(config);
    }
    public DataSource source(){return pool;}
    @Override public void close(){pool.close();}
}
