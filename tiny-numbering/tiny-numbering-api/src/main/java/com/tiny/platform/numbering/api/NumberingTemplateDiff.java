package com.tiny.platform.numbering.api;
import java.util.List;
public record NumberingTemplateDiff(String tenantId,int templateRules,int tenantRules,int missing,int changed,int extra,int conflicts,List<Entry> entries) {
    public NumberingTemplateDiff { entries=List.copyOf(entries); }
    public record Entry(String entryKey,String ruleCode,DiffType type,Integer templateVersion,Integer tenantVersion,String templateRuleId,String templateVersionId,String tenantRuleId) {}
    public enum DiffType { MISSING_IN_TENANT,CHANGED,EXTRA_IN_TENANT,CONFLICT,SOURCE_UNAVAILABLE }
}
