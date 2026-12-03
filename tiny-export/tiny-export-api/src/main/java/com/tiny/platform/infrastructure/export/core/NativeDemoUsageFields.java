package com.tiny.platform.infrastructure.export.core;
import java.util.*;
import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
/** Existing owned demo field schema shared by validation and executable field capabilities. */
public final class NativeDemoUsageFields {
 private NativeDemoUsageFields() {}
    public static final Map<String,Integer> TEXT=Map.ofEntries(
        Map.entry("productCode",64),Map.entry("productName",128),Map.entry("planTier",32),Map.entry("region",64),
        Map.entry("unit",32),Map.entry("currency",3),Map.entry("status",20),Map.entry("description",1024),
        Map.entry("priority",20),Map.entry("categoryPath",200),Map.entry("customerName",128),Map.entry("themeColor",7),
        Map.entry("apiKey",128),Map.entry("searchKeyword",128),Map.entry("paymentMethod",32),Map.entry("notes",4096));
    public static final Set<String> DECIMAL=Set.of("usageQty","unitPrice","amount","taxRate","discountPercentage","minValue","maxValue");
    public static final Set<String> DATES=Set.of("usageDate","startDate","endDate");
    public static final Set<String> TIMES=Set.of("usageTime","startTime","endTime");
    public static final Set<String> JSON=Set.of("metadata","tags","selectedFeatures","attachmentInfo");
    public static final Set<String> FIELDS;
    static {var names=new HashSet<>(TEXT.keySet());names.addAll(DECIMAL);names.addAll(DATES);names.addAll(TIMES);names.addAll(JSON);names.addAll(Set.of("qualityScore","departmentId","billable"));FIELDS=Set.copyOf(names);}

 public static FieldAccess.Capabilities createCapabilities(){return new FieldAccess.Capabilities(Set.of(),FIELDS);}
 public static FieldAccess.Capabilities readCapabilities(){return new FieldAccess.Capabilities(FIELDS,Set.of());}
 public static FieldAccess.Capabilities editCapabilities(){return new FieldAccess.Capabilities(FIELDS,FIELDS);}
}
