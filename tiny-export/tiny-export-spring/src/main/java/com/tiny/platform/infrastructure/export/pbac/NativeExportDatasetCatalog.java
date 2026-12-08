package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;

/** Every SQL identifier is code-owned. Scope profiles are read without any credential join or fallback. */
public final class NativeExportDatasetCatalog {
    private static final Set<String> PLATFORM_TEST_DATA_COLUMNS = Set.of(
            "id", "recordTenantId", "usageDate", "productCode", "productName", "usageQty", "unit",
            "amount", "currency", "billable", "status", "documentStatus", "priority", "qualityScore", "customerName");

    static boolean requiresFieldAuthorization(boolean platform, String dataset) {
        return !platform || !"demo_export_usage".equals(dataset);
    }

    public record Definition(String key,String resource,AttributeSchema schema,String from,String scopeColumn,
            String rowIdColumn,Map<PolicyModel.Attribute,String> factColumns,Map<String,String> fields,Set<String> filters) {
        public Definition {factColumns=Map.copyOf(factColumns);fields=Map.copyOf(fields);filters=Set.copyOf(filters);}
        /** Reader/epoch/typed encoding changes must advance this owned format contract. */
        String definitionHash(NativeExportDocuments documents){
            return definitionHash(documents,true);
        }
        String definitionHash(NativeExportDocuments documents, boolean includesDocumentStatus){
            var hashedFields = new TreeMap<>(fields);
            var hashedFilters = new TreeSet<>(filters);
            if (!includesDocumentStatus) {
                hashedFields.remove("documentStatus");
                hashedFilters.remove("documentStatus");
            }
            var attributes=new TreeMap<String,String>();schema.attributes().forEach((a,t)->attributes.put(a.namespace().name()+":"+a.name(),t.name()));
            var facts=new TreeMap<String,String>();factColumns.forEach((a,column)->facts.put(a.namespace().name()+":"+a.name(),column));
            return documents.hash(Map.of("format","native-export-row-format-v1","dataset",key,"resource",resource,"from",from,"scopeColumn",scopeColumn,"rowIdColumn",rowIdColumn,"facts",facts,"fields",hashedFields,"filters",List.copyOf(hashedFilters),"schema",attributes));
        }
        public void validate(com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet sheet){
            if(!key.equals(sheet.dataset()) || !fields.keySet().containsAll(sheet.fields()))throw new IllegalArgumentException("Selected field unavailable in exact export scope");
            if(!filters.containsAll(sheet.filters().keySet()) || !sheet.options().isEmpty())throw new IllegalArgumentException("Unknown dataset filter or export option");
            if(sheet.filters().containsKey("__leafFields") || sheet.filters().containsKey("tenantId") || sheet.filters().containsKey("activeTenantId"))throw new IllegalArgumentException("Scope and selected fields are server-owned");
        }
    }
    static boolean usesDocumentStatus(com.tiny.platform.infrastructure.export.core.NativeExportRequest.Sheet sheet) {
        return sheet.fields().contains("documentStatus") || sheet.filters().containsKey("documentStatus");
    }

    public Definition require(String dataset,boolean platform){return switch(dataset){case "user"->user(platform);case "demo_export_usage"->usage(platform);default->throw new IllegalArgumentException("Unregistered native dataset");};}
    private Definition user(boolean platform){
        var fields=new LinkedHashMap<String,String>();fields.put("id","u.id");fields.put("username","u.username");fields.put("displayName","p.display_name");fields.put("email","p.email");fields.put("phone","p.phone");
        if(platform){fields.put("enabled","u.enabled");fields.put("accountNonExpired","u.account_non_expired");fields.put("accountNonLocked","u.account_non_locked");fields.put("credentialsNonExpired","u.credentials_non_expired");fields.put("lastLoginAt","u.last_login_at");fields.put("userCode","u.user_code");}
        else {fields.put("membershipStatus","m.status");fields.put("membershipId","m.id");fields.put("userCode","u.user_code");fields.put("effectiveActive","(m.status='ACTIVE' AND m.joined_at<=:nativeObserved AND (m.left_at IS NULL OR m.left_at>:nativeObserved) AND u.enabled=1 AND u.account_non_expired=1 AND u.account_non_locked=1 AND u.credentials_non_expired=1)");}
        var facts=new LinkedHashMap<PolicyModel.Attribute,String>();facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("id"))))),"u.id");facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId"))))),platform?"anchor.tenant_id":"m.tenant_id");facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("username"))))),"u.username");facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("displayName"))))),"p.display_name");facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("membershipStatus"))))),platform?"anchor.member_state":"m.status");if(platform)facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("enabled"))))),"u.enabled");else {facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("membershipId"))))),"m.id");facts.put(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("userCode"))))),"u.user_code");}
        String from=platform
            ? "`user` u LEFT JOIN user_scope_profile p ON p.user_id=u.id AND p.scope_key='PLATFORM' CROSS JOIN (SELECT NULL AS tenant_id,'PLATFORM' AS member_state) anchor"
            // Match the tenant member query's hard boundary before count, paging and exact manifest reads.
            // An allowing export policy cannot resurrect an inactive/expired membership or missing profile.
            : "tenant_user m STRAIGHT_JOIN `user` u ON m.user_id=u.id JOIN user_scope_profile p ON p.user_id=u.id AND p.tenant_id=m.tenant_id AND BINARY p.scope_type=BINARY 'TENANT' AND BINARY m.status=BINARY 'ACTIVE' AND m.joined_at<=:nativeObserved AND (m.left_at IS NULL OR m.left_at>:nativeObserved)";
        return new Definition("user",("native-export-user"),platform?(OperationContracts.requireExecutionPoint("export.native.platform.user-row").attributeSchema()):(OperationContracts.requireExecutionPoint("export.native.tenant.user-row").attributeSchema()),from,platform?"anchor.tenant_id":"m.tenant_id",platform?"u.id":"m.user_id",facts,fields,Set.of("username","displayName","__mode","__page","__pageSize"));
    }
    private Definition usage(boolean platform){
        var fields=new LinkedHashMap<String,String>();
        for(String field:List.of("id","usageDate","productCode","productName","planTier","region","usageQty","unit","unitPrice","amount","currency","taxRate","billable","status","metadata","description","priority","tags","usageTime","qualityScore","discountPercentage","categoryPath","departmentId","customerName","themeColor","apiKey","searchKeyword","startDate","endDate","selectedFeatures","minValue","maxValue","startTime","endTime","paymentMethod","notes","attachmentInfo","createdAt"))fields.put(field,"r."+(field.equals("billable")?"is_billable":snake(field)));
        fields.put("recordTenantId","r.tenant_id");
        fields.put("documentStatus","r.document_status");
        if (platform) fields.keySet().retainAll(PLATFORM_TEST_DATA_COLUMNS);
        var facts=Map.of(((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("id"))))),"r.id",((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("tenantId"))))),"r.native_owner_key",((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("departmentId"))))),"r.department_id",((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("status"))))),"r.status",((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("productCode"))))),"r.product_code",((new PolicyModel.Attribute((PolicyModel.Namespace.RESOURCE),(("billable"))))),"r.is_billable");
        // The administrative PLATFORM dataset is an explicit different action; ordinary TENANT grants never reach it.
        String visible="(SELECT visible_row.*,COALESCE(CAST(visible_row.tenant_id AS CHAR),'platform') AS native_owner_key FROM demo_export_usage visible_row WHERE visible_row.deleted_at IS NULL AND (visible_row.generation_id IS NULL OR EXISTS (SELECT 1 FROM native_demo_usage_generation publication WHERE publication.id=visible_row.generation_id AND publication.status='PUBLISHED'))) r";String from=platform?visible+" CROSS JOIN (SELECT NULL AS tenant_id) anchor":visible;
        return new Definition("demo_export_usage",("native-export-usage"),(OperationContracts.requireExecutionPoint(platform?"export.native.platform.usage-row":"export.native.tenant.usage-row").attributeSchema()),from,platform?"anchor.tenant_id":"r.tenant_id","r.id",facts,fields,platform?Set.of("billable","recordTenantId","productCode","status","documentStatus","__mode","__page","__pageSize"):Set.of("billable","productCode","status","documentStatus","__mode","__page","__pageSize"));
    }
    private static String snake(String source){return source.replaceAll("([a-z0-9])([A-Z])","$1_$2").toLowerCase(Locale.ROOT);}
}
