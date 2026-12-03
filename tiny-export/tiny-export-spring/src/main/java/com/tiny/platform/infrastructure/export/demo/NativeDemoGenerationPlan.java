package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import tools.jackson.databind.ObjectMapper;

/** Immutable forward generation definition: a position produces exactly one bounded typed row. */
final class NativeDemoGenerationPlan {
    static final String FORMAT="native-demo-generation-v3-canonical-32-row-batches";
    private final NativeDemoUsageCommands.Generate command;
    private final long firstId;
    private final ObjectMapper mapper;
    NativeDemoGenerationPlan(NativeDemoUsageCommands.Generate command,long firstId,ObjectMapper mapper){
        this.command=Objects.requireNonNull(command);this.mapper=Objects.requireNonNull(mapper);
        if(Math.multiplyExact((long)command.days(),command.rowsPerDay())>10000)throw new IllegalArgumentException("maxGeneratedRows=10000; narrow the explicit generation intent");
        if(firstId<=0)throw new IllegalArgumentException("Positive reserved row range required");this.firstId=firstId;
        Math.addExact(firstId,Math.subtractExact(expectedRows(),1));
        command.firstDate().plusDays(command.days()-1L);
    }
    static String definitionHash(){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest((FORMAT+":"+new TreeSet<>(NativeDemoUsageDefinition.fields())).getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    long expectedRows(){return Math.multiplyExact((long)command.days(),command.rowsPerDay());}
    long rowId(long position){check(position);return Math.addExact(firstId,position);}
    long lastId(){return rowId(expectedRows()-1);}
    NativeDemoUsageDefinition definition(long position){
        check(position);LocalDate date=command.firstDate().plusDays(position/command.rowsPerDay());
        long fixed=seed(position);BigDecimal quantity=BigDecimal.valueOf(1+Math.floorMod(fixed,10000),4);
        BigDecimal unitPrice=BigDecimal.valueOf(100+Math.floorMod(fixed>>>8,100000),2);
        BigDecimal amount=quantity.multiply(unitPrice).setScale(4,java.math.RoundingMode.HALF_EVEN);
        var values=new TreeMap<String,Object>();for(String field:NativeDemoUsageDefinition.fields())values.put(field,null);
        values.put("usageDate",date.toString());values.put("productCode",command.productCode());values.put("productName",command.productCode());
        values.put("planTier","STANDARD");values.put("unit","COUNT");values.put("usageQty",quantity);values.put("unitPrice",unitPrice);
        values.put("amount",amount);values.put("currency","CNY");values.put("billable",Boolean.TRUE);values.put("status","OK");
        values.put("description","Generated native usage");values.put("qualityScore",100);
        values.put("metadata",Map.of("generator",FORMAT,"position",position));
        return new NativeDemoUsageDefinition(values);
    }
    UUID batchCommand(long offset){if(offset<0||offset>=expectedRows()||offset%32!=0)throw new IllegalArgumentException("Fixed 32-row boundary required");return UUID.nameUUIDFromBytes((FORMAT+":"+command.commandId()+":"+offset).getBytes(StandardCharsets.UTF_8));}
    String inputHash(){return hash(Map.of("format",FORMAT,"command",command.commandId().toString(),"firstDate",command.firstDate().toString(),"days",command.days(),"rowsPerDay",command.rowsPerDay(),"productCode",command.productCode(),"firstId",Long.toString(firstId),"lastId",Long.toString(lastId())));}
    String rowHash(long position){return hash(Map.of("id",Long.toString(rowId(position)),"definition",definition(position).values(),"inputHash",inputHash()));}
    private long seed(long position){try{byte[] bytes=java.security.MessageDigest.getInstance("SHA-256").digest((FORMAT+":"+command.commandId()+":"+position).getBytes(StandardCharsets.UTF_8));return java.nio.ByteBuffer.wrap(bytes).getLong();}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private String hash(Object value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(canonical(value))));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static Object canonical(Object value){
        if(value instanceof Map<?,?> map){var sorted=new TreeMap<String,Object>();for(var entry:map.entrySet()){if(!(entry.getKey() instanceof String key))throw new IllegalArgumentException("Canonical generation map requires string keys");sorted.put(key,canonical(entry.getValue()));}return sorted;}
        if(value instanceof List<?> values)return values.stream().map(NativeDemoGenerationPlan::canonical).toList();
        return value;
    }
    private void check(long position){if(position<0||position>=expectedRows())throw new IllegalArgumentException("Position outside fixed native generation plan");}
}
