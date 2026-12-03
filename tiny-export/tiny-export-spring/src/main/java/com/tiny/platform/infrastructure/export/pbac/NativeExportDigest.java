package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.io.*;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

/** Typed, length-delimited receipts; never JSON stringify or locale-dependent value hashing. */
final class NativeExportDigest {
    private NativeExportDigest(){}
    static String row(String dataset,JdbcNativeExportRows.Row row){
        return hash(out->{text(out,dataset);out.writeLong(row.id());out.writeLong(row.revision());text(out,row.validUntil().toString());
            var facts=row.facts().entrySet().stream().sorted(Comparator.comparing(e->e.getKey().namespace()+":"+e.getKey().name())).toList();
            out.writeInt(facts.size());for(var fact:facts){text(out,fact.getKey().namespace().name());text(out,fact.getKey().name());
                if(fact.getValue() instanceof PolicyModel.Text value){out.writeByte(1);text(out,value.value());}
                else if(fact.getValue() instanceof PolicyModel.Flag value){out.writeByte(2);out.writeBoolean(value.value());}
                else if(fact.getValue() instanceof PolicyModel.IntegerValue value){out.writeByte(3);text(out,new BigInteger(value.value()).toString());}
                else throw new IllegalArgumentException("Unregistered native export fact value");
            }
            var selected=row.selected().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList();out.writeInt(selected.size());
            for(var field:selected){text(out,field.getKey());value(out,field.getValue());}
        });
    }
    static final class Manifest {
        private final MessageDigest digest=sha();private long rows;private int sheet=-1;private long position;private boolean finished;
        void append(int sheetNo,long rowPosition,long rowId,long revision,String rowHash){
            if(finished || sheetNo<0 || rowPosition<0 || rowId<1 || revision<1 || rowHash==null || !rowHash.matches("[a-f0-9]{64}")
                || sheetNo<sheet || sheetNo==sheet&&rowPosition!=position || sheetNo>sheet&&rowPosition!=0)throw new IllegalArgumentException("Ordered exact native manifest required");
            byte[] encoded=encode(out->{out.writeInt(sheetNo);out.writeLong(rowPosition);out.writeLong(rowId);out.writeLong(revision);text(out,rowHash);});
            digest.update(encoded);sheet=sheetNo;position=rowPosition+1;rows++;
        }
        long rows(){return rows;}
        String finish(){if(finished)throw new IllegalStateException("Manifest receipt already sealed");finished=true;digest.update(encode(out->out.writeLong(rows)));return HexFormat.of().formatHex(digest.digest());}
    }
    private static void value(DataOutputStream out,Object value)throws IOException{
        if(value==null){out.writeByte(0);return;}
        if(value instanceof String text){out.writeByte(1);text(out,text);return;}
        if(value instanceof Boolean flag){out.writeByte(2);out.writeBoolean(flag);return;}
        if(value instanceof Number number){out.writeByte(3);BigDecimal decimal;
            try{decimal=new BigDecimal(number.toString()).stripTrailingZeros();}catch(NumberFormatException invalid){throw new IllegalArgumentException("Finite native export number required",invalid);}
            text(out,decimal.toPlainString());return;
        }
        if(value instanceof LocalDate date){out.writeByte(4);text(out,date.toString());return;}
        if(value instanceof LocalDateTime datetime){out.writeByte(5);text(out,datetime.toString());return;}
        if(value instanceof LocalTime time){out.writeByte(6);text(out,time.toString());return;}
        throw new IllegalArgumentException("Explicit native export value type required");
    }
    @FunctionalInterface private interface Encoder{void write(DataOutputStream output)throws IOException;}
    private static void text(DataOutputStream out,String value)throws IOException{byte[] bytes=value.getBytes(StandardCharsets.UTF_8);if(bytes.length>131072)throw new IllegalArgumentException("Native receipt value budget exceeded");out.writeInt(bytes.length);out.write(bytes);}
    private static byte[] encode(Encoder encoder){try{var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)){encoder.write(out);}return bytes.toByteArray();}catch(IOException impossible){throw new UncheckedIOException(impossible);}}
    private static String hash(Encoder encoder){return HexFormat.of().formatHex(sha().digest(encode(encoder)));}
    private static MessageDigest sha(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
