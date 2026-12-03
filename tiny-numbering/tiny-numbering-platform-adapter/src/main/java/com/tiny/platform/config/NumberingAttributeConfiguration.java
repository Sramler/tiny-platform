package com.tiny.platform.config;

import com.tiny.platform.numbering.core.NumberingAttributeResolver;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
public class NumberingAttributeConfiguration {
    @Bean
    public NumberingAttributeResolver numberingAttributeResolver(DataSource source) {
        var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        return (tenantId, authenticatedActorId, requested) -> {
            long tenant=positiveId(tenantId);
            if(!Set.of("tenantCode","userCode").containsAll(requested))
                throw new IllegalStateException("Authoritative workforce numbering attributes are not configured");
            var result=new HashMap<String,String>();
            if(requested.contains("tenantCode")){
                var codes=jdbc.queryForList("SELECT code FROM tenant WHERE id=? AND enabled=TRUE AND lifecycle_status='ACTIVE' FOR SHARE",String.class,tenant);
                if(codes.size()!=1)throw new IllegalStateException("Current tenant numbering code unavailable");
                result.put("tenantCode",codes.getFirst());
            }
            if(requested.contains("userCode")){
                long actor=positiveId(authenticatedActorId);
                var codes=jdbc.queryForList("SELECT u.user_code FROM `user` u JOIN tenant_user m ON m.user_id=u.id AND m.tenant_id=? AND m.status='ACTIVE' WHERE u.id=? AND u.enabled=TRUE FOR SHARE",String.class,tenant,actor);
                if(codes.size()!=1)throw new IllegalStateException("Current member numbering code unavailable");
                result.put("userCode",codes.getFirst());
            }
            return Map.copyOf(result);
        };
    }
    private static long positiveId(String value){
        if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new IllegalStateException("Stable numeric numbering identity required");
        try{return Long.parseLong(value);}catch(NumberFormatException invalid){throw new IllegalStateException("Stable numeric numbering identity required",invalid);}
    }
}
