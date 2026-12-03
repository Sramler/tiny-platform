package com.tiny.platform.numbering.server;

import com.tiny.platform.migration.ApiDependencySemanticsMigration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Supplies an independently scoped review document to the unmodified 506 migration. */
final class NumberingReviewedDependencyFixture implements AutoCloseable {
    private static final String RESOURCE="com/tiny/platform/migration/506-api-dependency-classification.json";
    private final java.util.List<Path> written = new java.util.ArrayList<>();
    private int reviewedRows;

    void prepare(JdbcTemplate jdbc,Path testClasses)throws IOException {
        var identity=jdbc.queryForMap("SELECT DATABASE() db,@@server_uuid server_uuid");
        String database=(String)identity.get("db");
        if(database==null || !database.matches("tp_pbac_[a-f0-9]{32}")) {
            throw new IllegalStateException("Owned dependency fixture database required");
        }
        var mapper=new ObjectMapper();
        var review=mapper.createObjectNode().put("schemaVersion",1).put("database",database)
            .put("serverUuid",(String)identity.get("server_uuid"));
        var rows=review.putArray("rows");
        var seen=new HashSet<String>();
        try(var resource=ApiDependencySemanticsMigration.class.getResourceAsStream("/"+RESOURCE)) {
            if(resource==null) throw new IllegalStateException("Archived review document missing");
            for(var archived:mapper.readTree(resource).path("rows")) {
                if(archived.path("retire").asBoolean()) continue;
                String kind=archived.path("kind").asText(), key=archived.path("ownerName").asText();
                String purpose=archived.path("purpose").asText();
                boolean menu="MENU".equals(kind);
                boolean edit="AUXILIARY_READ".equals(purpose) && Set.of("menu-edit","ui-action-edit","api-endpoint-edit","identity-edit","tenant-edit").contains(key);
                boolean command="EXECUTE".equals(purpose) && Set.of("execution-pause","execution-resume","execution-terminate",
                    "scheduling-execution-pause","scheduling-execution-resume","scheduling-execution-terminate").contains(key);
                if(menu ? !"INDEPENDENT_ACTION".equals(archived.path("authorizationRelation").asText())
                    : !"UI_ACTION".equals(kind) || !(edit || command)) continue;
                Long tenant=archived.path("tenantId").isNull()?null:archived.path("tenantId").asLong();
                String table=menu?"menu":"ui_action", path=menu?"path":"page_path";
                String identityColumns=menu?"o.name AS ownerName,o.parent_id AS ownerParent,o.type AS ownerMenuType,NULL AS ownerUiParent,o.presentation AS ownerPresentation"
                    :"o.action_key AS ownerName,o.parent_menu_id AS ownerParent,NULL AS ownerMenuType,o.parent_ui_action_id AS ownerUiParent,o.presentation_kind AS ownerPresentation";
                String query="""
                    SELECT o.id AS ownerId,a.id AS apiEndpointId,%s,o.enabled AS ownerEnabled,
                           o.dependency_declared AS ownerDeclared,o.dependency_revision AS ownerDependencyRevision,
                           o.requirements_revision AS ownerRequirementsRevision,a.requirements_revision AS endpointRequirementsRevision,
                           a.enabled AS endpointEnabled
                    FROM %s_api_dependency d JOIN %s o ON o.id=d.%s_id JOIN api_endpoint a ON a.id=d.api_endpoint_id
                    WHERE o.tenant_id <=> ? AND a.tenant_id <=> o.tenant_id AND o.resource_level=? AND a.resource_level=o.resource_level
                      AND o.enabled AND a.enabled AND BINARY o.%s=BINARY ? AND a.method=? AND BINARY a.uri=BINARY ?
                      AND BINARY d.dependency_purpose=BINARY ? AND BINARY d.authorization_relation=BINARY ?
                      AND BINARY d.business_action=BINARY ? AND BINARY %s=BINARY ? %s
                    """.formatted(identityColumns,table,table,table,path,menu?"'REQUIRED'":"d.dependency_usage",
                        menu?"":"AND BINARY o.action_key=BINARY ?");
                var args=new java.util.ArrayList<Object>(java.util.Arrays.asList(tenant,archived.path("ownerScope").asText(),archived.path("ownerPath").asText(),
                    archived.path("method").asText(),archived.path("uri").asText(),archived.path("oldPurpose").asText(),
                    archived.path("oldAuthorizationRelation").asText(),archived.path("oldBusinessAction").asText(),archived.path("usage").asText()));
                if(!menu) args.add(key);
                var matches=jdbc.queryForList(query,args.toArray());
                if(matches.size()!=1) continue;
                var found=matches.getFirst();
                if(!seen.add(kind+":"+found.get("ownerId")+":"+found.get("apiEndpointId"))) continue;
                ObjectNode row=(ObjectNode)archived.deepCopy();
                for(var field:found.entrySet()) {
                    Object value=field.getValue();
                    row.set(field.getKey(),mapper.valueToTree(value instanceof Boolean flag?(flag?1:0):value));
                }
                rows.add(row);
            }
        }
        if(rows.isEmpty()) throw new IllegalStateException("No reviewed dependency matches the isolated baseline");
        write(testClasses.resolve(RESOURCE),mapper.writeValueAsBytes(review));
        reviewedRows=rows.size();
    }

    void prepareComposite(JdbcTemplate jdbc,Path testClasses)throws IOException {
        String resource="com/tiny/platform/migration/512-api-composite-execution-requirements.json";
        var mapper=new ObjectMapper();
        ObjectNode review;
        try(var source=ApiDependencySemanticsMigration.class.getResourceAsStream("/"+resource)) {
            if(source==null) throw new IllegalStateException("Archived composite review missing");
            review=(ObjectNode)mapper.readTree(source);
        }
        var identity=jdbc.queryForMap("SELECT DATABASE() db,@@server_uuid server_uuid");
        String database=(String)identity.get("db");
        if(database==null || !database.matches("tp_pbac_[a-f0-9]{32}")) {
            throw new IllegalStateException("Owned composite fixture database required");
        }
        var configuration=jdbc.queryForMap("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled");
        review.putObject("deployment").put("database",database).put("serverUuid",(String)identity.get("server_uuid"));
        review.set("configuration",mapper.valueToTree(configuration));
        var unmatched=new java.util.ArrayList<String>();
        for(var item:review.path("entries")) {
            ObjectNode entry=(ObjectNode)item;
            var before=(ObjectNode)entry.path("before");
            Long tenant=entry.path("tenant").isNull()?null:entry.path("tenant").asLong();
            if(tenant!=null && Set.of(3L,5L,6L,7L).contains(tenant)) {
                seedCompositeTenantBaseline(jdbc,entry,before,tenant);
            }
            var matches=jdbc.queryForList("""
                SELECT a.id endpoint,a.name name,a.required_permission_id primaryPermission,a.requirements_revision revision,r.id requirement,r.sort_order sort,r.permission_id permission
                FROM api_endpoint a JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=a.id
                    JOIN permission p ON p.id=r.permission_id AND p.tenant_id <=> a.tenant_id
                WHERE a.tenant_id <=> ? AND BINARY a.resource_level=BINARY ? AND a.method=?
                    AND BINARY a.uri=BINARY ? AND BINARY a.uri_shape=BINARY ?
                    AND a.enabled AND p.enabled AND r.tenant_id <=> a.tenant_id AND r.requirement_group=0
                    AND NOT r.negated AND (a.required_permission_id IS NULL OR a.required_permission_id=r.permission_id)
                    AND BINARY p.permission_code=BINARY ?
                """,tenant,entry.path("scope").asText(),entry.path("method").asText(),entry.path("uri").asText(),
                    entry.path("shape").asText(),before.path("action").asText());
            if(matches.size()!=1) {
                unmatched.add(entry.path("id").asLong()+" "+entry.path("scope").asText()+" "+tenant+" "+entry.path("name").asText());
                continue;
            }
            var match=matches.getFirst();
            entry.set("id",mapper.valueToTree(match.get("endpoint")));
            entry.set("name",mapper.valueToTree(match.get("name")));
            entry.set("revision",mapper.valueToTree(match.get("revision")));
            entry.set("primaryPermissionId",mapper.valueToTree(match.get("primaryPermission")));
            before.set("id",mapper.valueToTree(match.get("requirement")));
            before.set("endpoint",mapper.valueToTree(match.get("endpoint")));
            before.set("permissionId",mapper.valueToTree(match.get("permission")));
            before.set("sort",mapper.valueToTree(match.get("sort")));
            for(var itemAddition:entry.path("additions")) {
                var addition=(ObjectNode)itemAddition;
                var permission=jdbc.queryForObject("""
                    SELECT id FROM permission WHERE tenant_id <=> ? AND enabled AND BINARY permission_code=BINARY ?
                    """,Long.class,tenant,addition.path("action").asText());
                addition.set("permissionId",mapper.valueToTree(permission));
            }
        }
        if(!unmatched.isEmpty()) throw new IllegalStateException("Reviewed composite endpoints missing or ambiguous: "+unmatched);
        write(testClasses.resolve(resource),mapper.writeValueAsBytes(review));
    }

    private void seedCompositeTenantBaseline(JdbcTemplate jdbc,ObjectNode entry,ObjectNode before,long tenant) {
        String method=entry.path("method").asText(), uri=entry.path("uri").asText();
        var existing=jdbc.queryForList("""
            SELECT id,required_permission_id FROM api_endpoint
            WHERE tenant_id=? AND resource_level='TENANT' AND method=? AND BINARY uri=BINARY ?
            """,tenant,method,uri);
        if(existing.size()>1) return;
        long primary=ensureFixturePermission(jdbc,tenant,before.path("action").asText());
        for(var addition:entry.path("additions")) {
            ensureFixturePermission(jdbc,tenant,addition.path("action").asText());
        }
        if(existing.isEmpty()) jdbc.update("""
            INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,uri_shape,method,required_permission_id,requirements_revision,enabled)
            VALUES(?,'TENANT',?,?,?,?,?,?,?,TRUE)
            """,tenant,entry.path("name").asText(),entry.path("name").asText(),uri,entry.path("shape").asText(),method,
            entry.path("primaryPermissionId").isNull()?null:primary,entry.path("revision").asLong());
        long endpoint=jdbc.queryForObject("""
            SELECT id FROM api_endpoint WHERE tenant_id=? AND resource_level='TENANT' AND method=? AND BINARY uri=BINARY ?
            """,Long.class,tenant,method,uri);
        jdbc.update("""
            INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated)
            SELECT ?,?,0,?,?,FALSE
            WHERE NOT EXISTS (SELECT 1 FROM api_endpoint_permission_requirement WHERE api_endpoint_id=?)
              AND EXISTS (SELECT 1 FROM api_endpoint WHERE id=? AND (required_permission_id IS NULL OR required_permission_id=?))
            """,tenant,endpoint,before.path("sort").asInt(),primary,endpoint,endpoint,primary);
    }

    private long ensureFixturePermission(JdbcTemplate jdbc,long tenant,String action) {
        jdbc.update("""
            INSERT INTO permission(tenant_id,permission_code,permission_name,enabled)
            SELECT ?,?,?,TRUE
            WHERE NOT EXISTS (SELECT 1 FROM permission WHERE tenant_id=? AND BINARY permission_code=BINARY ?)
            """,tenant,action,action,tenant,action);
        return jdbc.queryForObject("SELECT id FROM permission WHERE tenant_id=? AND enabled AND BINARY permission_code=BINARY ?",
            Long.class,tenant,action);
    }

    void prepareDeploymentReviews(JdbcTemplate jdbc, Path testClasses) throws IOException {
        var deployment = jdbc.queryForMap("SELECT DATABASE() db,@@server_uuid server_uuid");
        String database = (String) deployment.get("db");
        if (database == null || !database.matches("tp_pbac_[a-f0-9]{32}")) {
            throw new IllegalStateException("Owned deployment review database required");
        }
        var mapper = new ObjectMapper();
        var reviews = java.util.Map.of(
            "513-scheduling-result-discard-configuration", "81bbf7a09ff32aa6b199ff865fdc6a978f952b4d0f372d7549098bc57996a886",
            "517-native-demo-command-result-configuration", "72165a302e917ec45bc0ca1d8ccde681835f45e3adb8cdf130f266e84da38181");
        for (var reviewed : reviews.entrySet()) {
            var document = mapper.createObjectNode().put("schemaVersion", 1)
                .put("migration", reviewed.getKey()).put("configurationDigest", reviewed.getValue())
                .put("database", database).put("serverUuid", (String) deployment.get("server_uuid"));
            write(testClasses.resolve("com/tiny/platform/migration/" + reviewed.getKey() + "-deployment-review.json"),
                mapper.writeValueAsBytes(document));
        }
    }

    private void write(Path target,byte[] content)throws IOException {
        Files.createDirectories(target.getParent());
        try(var output=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
            written.add(target);
            output.write(content);
        }
    }

    int reviewedRows(){return reviewedRows;}

    @Override public void close()throws IOException {
        for(var path:written) Files.deleteIfExists(path);
    }
}
