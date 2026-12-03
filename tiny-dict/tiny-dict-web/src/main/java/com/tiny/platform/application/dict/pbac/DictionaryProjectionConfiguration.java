package com.tiny.platform.application.dict.pbac;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
@Configuration(proxyBeanMethods=false)
public class DictionaryProjectionConfiguration {
    // Wrapper bean deliberately does not replace Boot's primary DataSource.
    @Bean(destroyMethod="close") public DictionaryProjectionPool dictionaryProjectionPool(DataSource primary,
            @Value("${tiny.dict.current-read-pool.maximum-size:4}") int size,
            @Value("${tiny.dict.current-read-pool.connection-timeout-ms:3000}") long timeout){return new DictionaryProjectionPool(primary,size,timeout);}
}
