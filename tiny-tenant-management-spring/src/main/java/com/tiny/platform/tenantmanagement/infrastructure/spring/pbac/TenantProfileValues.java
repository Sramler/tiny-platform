package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import java.time.LocalDateTime;
import java.util.*;

/** Canonical strict input rules shared by the HTTP-independent profile command. */
final class TenantProfileValues {
    private TenantProfileValues() {}
    static final Map<String,String> COLUMNS=Map.ofEntries(
        Map.entry("code","code"),Map.entry("name","name"),Map.entry("domain","domain"),Map.entry("enabled","enabled"),
        Map.entry("planCode","plan_code"),Map.entry("expiresAt","expires_at"),Map.entry("maxUsers","max_users"),
        Map.entry("maxStorageGb","max_storage_gb"),Map.entry("contactName","contact_name"),
        Map.entry("contactEmail","contact_email"),Map.entry("contactPhone","contact_phone"),Map.entry("remark","remark"));
    private static final Map<String,Integer> LENGTHS=Map.of("code",64,"name",128,"domain",255,"planCode",64,"contactName",64,"contactEmail",128,"contactPhone",32,"remark",255);
    static Map<String,Object> normalize(Map<String,Object> input) {
        if(input==null||input.isEmpty()||!COLUMNS.keySet().containsAll(input.keySet()))throw new IllegalArgumentException("Explicit known profile fields required");
        var normalized=new TreeMap<String,Object>();
        input.forEach((name,value)->normalized.put(name,normalize(name,value)));
        return Collections.unmodifiableMap(normalized);
    }
    private static Object normalize(String name,Object value) {
        if(value==null){if(Set.of("code","name","enabled").contains(name))throw new IllegalArgumentException("Required profile field cannot be cleared");return null;}
        if(name.equals("enabled")){if(!(value instanceof Boolean))throw new IllegalArgumentException("Boolean enabled required");return value;}
        if(Set.of("maxUsers","maxStorageGb").contains(name)){
            if(!(value instanceof Integer||value instanceof Long))throw new IllegalArgumentException("Integral quota required");
            long number=((Number)value).longValue();if(number<0||number>Integer.MAX_VALUE)throw new IllegalArgumentException("Quota outside supported range");return (int)number;
        }
        if(!(value instanceof String text))throw new IllegalArgumentException("Text profile value required");
        text=text.trim();
        if(text.isEmpty()){if(Set.of("code","name").contains(name))throw new IllegalArgumentException("Required profile text cannot be blank");return null;}
        if(name.equals("expiresAt")){try{return LocalDateTime.parse(text);}catch(java.time.format.DateTimeParseException invalid){throw new IllegalArgumentException("ISO local expiry required");}}
        if(text.length()>LENGTHS.get(name)||text.chars().anyMatch(c->c==0||Character.isISOControl(c)))throw new IllegalArgumentException("Invalid profile text");
        if(name.equals("code")){text=text.toLowerCase(Locale.ROOT);if(!text.matches("[a-z0-9][a-z0-9-]{1,31}"))throw new IllegalArgumentException("Canonical tenant code required");}
        return text;
    }
}
