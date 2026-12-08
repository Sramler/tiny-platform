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
    static final String GENERATED_STATUS = "OK";
    static final boolean GENERATED_BILLABLE = true;
    private static final String DEFINITION_HASH = calculateDefinitionHash();
    private final NativeDemoUsageCommands.Generate command;
    private final long firstId;
    private final ObjectMapper mapper;
    private final String inputHash;
    NativeDemoGenerationPlan(NativeDemoUsageCommands.Generate command,long firstId,ObjectMapper mapper){
        this.command=Objects.requireNonNull(command);this.mapper=Objects.requireNonNull(mapper);
        if(firstId<=0)throw new IllegalArgumentException("Positive reserved row range required");this.firstId=firstId;
        Math.addExact(firstId,Math.subtractExact(expectedRows(),1));
        var input = new TreeMap<String,Object>(Map.of("format",FORMAT,"command",command.commandId().toString(),"firstDate",command.firstDate().toString(),"days",command.days(),"rowsPerDay",command.rowsPerDay(),"productCode",command.productCode(),"firstId",Long.toString(firstId),"lastId",Long.toString(lastId())));
        // Preserve original plan and delegation hashes for rows created before targetRows existed.
        if (command.targetRows() > 0) input.put("targetRows", command.targetRows());
        if (command.clearExisting()) input.put("clearExisting", true);
        this.inputHash = hash(input);
    }
    static String definitionHash() { return DEFINITION_HASH; }
    static final String GENERATE_ONLY_DEFINITION_HASH = java.util.HexFormat.of().formatHex(
            digest((DEFINITION_HASH + ":platform-generate-only").getBytes(StandardCharsets.UTF_8)));
    static String serverProductCode(UUID commandId) { return "DEMO-" + commandId; }
    boolean usesServerProductCode() { return command.productCode().equals(serverProductCode(command.commandId())); }
    String productCode() { return command.productCode(); }
    boolean clearExisting() { return command.clearExisting(); }
    private static byte[] digest(byte[] bytes) {
        try { return java.security.MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static String calculateDefinitionHash(){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest((FORMAT+":"+new TreeSet<>(NativeDemoUsageDefinition.fields())).getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    long expectedRows(){return command.expectedRows();}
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
        values.put("amount",amount);values.put("currency","CNY");values.put("billable",GENERATED_BILLABLE);values.put("status",GENERATED_STATUS);
        values.put("description","Generated native usage");values.put("qualityScore",100);
        values.put("metadata",Map.of("generator",FORMAT,"position",position));
        return new NativeDemoUsageDefinition(values);
    }
    UUID batchCommand(long offset){if(offset<0||offset>=expectedRows()||offset%32!=0)throw new IllegalArgumentException("Fixed 32-row boundary required");return UUID.nameUUIDFromBytes((FORMAT+":"+command.commandId()+":"+offset).getBytes(StandardCharsets.UTF_8));}
    String inputHash(){return inputHash;}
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
