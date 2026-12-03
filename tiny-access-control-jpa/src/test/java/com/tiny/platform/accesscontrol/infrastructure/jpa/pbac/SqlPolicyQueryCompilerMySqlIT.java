package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** SQL predicates are compared against the real PDP, not a second mock evaluator. */
class SqlPolicyQueryCompilerMySqlIT {
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    private static final Scope TENANT = new Scope(ScopeKind.TENANT, "1");
    private static final Attribute SUBJECT = new Attribute(Namespace.SUBJECT, "id");
    private static final Attribute OWNER = new Attribute(Namespace.RESOURCE, "owner");
    private static final Attribute ENABLED = new Attribute(Namespace.RESOURCE, "enabled");
    private static final AttributeSchema SCHEMA = new AttributeSchema(Map.of(SUBJECT, AttributeSchema.Type.TEXT,
        OWNER, AttributeSchema.Type.TEXT, ENABLED, AttributeSchema.Type.FLAG));
    private final SqlPolicyQueryCompiler compiler = new SqlPolicyQueryCompiler();
    private final SqlPolicyQueryCompiler.Bindings bindings = new SqlPolicyQueryCompiler.Bindings("r.tenant_id",
        Map.of(OWNER, "r.owner", ENABLED, "r.enabled"), SCHEMA);
    private final Request query = new Request("alice", TENANT, TENANT, "example:record:read", "record", true,
        Map.of(SUBJECT, new Text("alice")), NOW);
    private JdbcTemplate admin;
    private NamedParameterJdbcTemplate jdbc;
    private String database;
    private final List<Row> rows = List.of(new Row(1, 1L, "alice", 1), new Row(2, 1L, "Alice", 1),
        new Row(3, 1L, "bob", 0), new Row(4, 1L, null, 1), new Row(5, 2L, "alice", 1),
        new Row(6, null, "alice", 1), new Row(7, 1L, " alice", 1), new Row(8, 1L, "alice ", 1),
        new Row(9, 1L, "", 0), new Row(10, 1L, "\talice", 1), new Row(11, 1L, "甲", null),
        new Row(12, 1L, "alice", 2), new Row(13, 1L, "\u00a0", 1), new Row(14, 1L, "x' OR 1=1", 1), new Row(15, 1L, "\u2003", 1),
        new Row(16, 1L, "\u2003alice", 1), new Row(17, 1L, "a \u2028", 1));

    @BeforeEach void setup() {
        String password = System.getenv("DB_PASSWORD");
        if (password == null || password.isBlank()) { throw new IllegalStateException("DB_PASSWORD required"); }
        String base = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306") + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&connectTimeout=5000&socketTimeout=10000";
        admin = new JdbcTemplate(new DriverManagerDataSource(base + options, env("DB_USER", "root"), password));
        String candidate = "tp_pbac_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE `" + candidate + "`"); database = candidate;
        var source = new DriverManagerDataSource(base + database + options, env("DB_USER", "root"), password);
        jdbc = new NamedParameterJdbcTemplate(source);
        jdbc.getJdbcTemplate().execute("CREATE TABLE record_fixture (id BIGINT PRIMARY KEY, tenant_id BIGINT, owner VARCHAR(128), enabled INT) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        for (var row : rows) { jdbc.getJdbcTemplate().update("INSERT INTO record_fixture VALUES (?,?,?,?)", row.id(), row.tenant(), row.owner(), row.enabled()); }
    }
    @AfterEach void cleanup() {
        if (database != null && database.matches("tp_pbac_[a-f0-9]{32}")) { admin.execute("DROP DATABASE `" + database + "`"); }
    }

    @Test void randomizedBooleanTreesHaveTheSameListCountAndPaginationAsObjectDecisions() {
        var random = new Random(41);
        for (int iteration = 0; iteration < 60; iteration++) {
            var grants = List.of(grant("source-a", randomCondition(random, 3)), grant("source-b", randomCondition(random, 3)));
            var policies = List.of(policy("allow-a", Effect.ALLOW, randomCondition(random, 3)),
                policy("allow-b", Effect.ALLOW, randomCondition(random, 2)), policy("deny", Effect.DENY, randomCondition(random, 2)));
            var constraints = List.of(new PlatformConstraint("platform", query.action(), "record", randomCondition(random, 2)));
            assertEquivalent(grants, policies, constraints);
        }
    }

    @Test void sourceConditionsRemainCorrelatedAndAnotherActionCannotExpandReadScope() {
        var foreign = new Grant("write", "source-write", "alice", TENANT, "example:record:write", "record",
            new Constant(true), NOW.minusSeconds(1), NOW.plusSeconds(60));
        var grants = List.of(grant("read-owned", new Same(SUBJECT, OWNER)), foreign);
        var allow = List.of(policy("allow", Effect.ALLOW, new Constant(true)));
        assertEquivalent(grants, allow, List.of());
        var plan = compiler.compile(query, grants, allow, List.of(), bindings, NOW.plusSeconds(30));
        assertEquals(List.of(1L, 12L), ids(plan));
    }

    @Test void denyAndUnknownBlockEvenWhenAnotherRuleAllows() {
        assertEquivalent(List.of(grant("all", new Constant(true))), List.of(
            policy("allow", Effect.ALLOW, new Constant(true)),
            policy("deny-owner", Effect.DENY, new Equal(OWNER, new Text("bob")))), List.of());
        assertEquivalent(List.of(grant("all", new Constant(true)), grant("unknown", new Equal(ENABLED, new Flag(true)))),
            List.of(policy("allow", Effect.ALLOW, new Constant(true))), List.of());
    }

    @Test void literalsAreBoundAndTextComparisonIsExactDespiteDatabaseCollation() {
        for (String owner : List.of("alice", "Alice", "甲", "\u00a0", "x' OR 1=1")) {
            assertEquivalent(List.of(grant("source", new Equal(OWNER, new Text(owner)))),
                List.of(policy("allow", Effect.ALLOW, new Constant(true))), List.of());
        }
    }

    @Test void plansExpireAtBothFutureGrantActivationAndActiveGrantExpiry() {
        var active = grant("active", new Constant(true));
        var future = new Grant("future", "future", "alice", TENANT, query.action(), "record", new Constant(true),
            NOW.plusSeconds(5), NOW.plusSeconds(10));
        var plan = compiler.compile(query, List.of(active, future), List.of(policy("allow", Effect.ALLOW, new Constant(true))),
            List.of(), bindings, NOW.plusSeconds(120));
        assertEquals(NOW.plusSeconds(5), plan.validUntil());
        assertThrows(IllegalStateException.class, () -> plan.requireFresh(NOW.plusSeconds(5)));
        assertEquals(NOW.plusSeconds(60), compiler.compile(query, List.of(active), List.of(), List.of(), bindings,
            NOW.plusSeconds(120)).validUntil());
    }

    @Test void largeFiniteScopesAndOtherSubjectsMatchRealRowDecisionsWithinExistingBudget() {
        var values=new ArrayList<Condition>();
        for(String value:List.of("alice","Alice","bob","甲","x' OR 1=1"))values.add(new Equal(OWNER,new Text(value)));
        for(int index=0;index<395;index++)values.add(new Equal(OWNER,new Text("owned-value-"+index)));
        var finite=new All(List.of(new Equal(SUBJECT,new Text("alice")),new Any(values)));
        var policies=new ArrayList<Policy>();policies.add(policy("current-subject",Effect.ALLOW,new Equal(SUBJECT,new Text("alice"))));
        for(int index=0;index<200;index++)policies.add(policy("other-subject-"+index,Effect.ALLOW,
            new All(List.of(new Equal(SUBJECT,new Text("other-subject-"+index)),new Any(values)))));
        assertEquivalent(List.of(grant("finite",finite)),policies,List.of());
        assertEquivalent(List.of(grant("finite",finite),grant("typed-flag",new Equal(ENABLED,new Flag(true)))),policies,List.of());
        var plan=compiler.compile(query,List.of(grant("finite",finite)),policies,List.of(),bindings,NOW.plusSeconds(30));
        assertTrue(plan.predicate().length()<=100_000);assertTrue(plan.parameters().size()<=10_000);
    }

    @Test void unreachableSubjectBranchesStillRejectInvalidOriginalConditions() {
        Condition otherSubject=new Equal(SUBJECT,new Text("someone-else"));
        var malformed=new All(List.of(otherSubject,new Equal(OWNER,new Text("\ud800"))));
        assertThrows(IllegalArgumentException.class,()->compiler.compile(query,List.of(grant("malformed",malformed)),List.of(),List.of(),bindings,NOW.plusSeconds(1)));
        var missing=new SqlPolicyQueryCompiler.Bindings("r.tenant_id",Map.of(),SCHEMA);
        assertThrows(IllegalArgumentException.class,()->compiler.compile(query,List.of(grant("missing",new All(List.of(otherSubject,new Equal(OWNER,new Text("alice")))))),List.of(),List.of(),missing,NOW.plusSeconds(1)));
        assertThrows(IllegalArgumentException.class,()->compiler.compile(query,List.of(grant("wrong-type",new All(List.of(otherSubject,new Equal(OWNER,new Flag(true)))))),List.of(),List.of(),bindings,NOW.plusSeconds(1)));
        var oversized=new ArrayList<Condition>();for(int index=0;index<513;index++)oversized.add(new Equal(OWNER,new Text("value-"+index)));
        assertThrows(IllegalArgumentException.class,()->compiler.compile(query,List.of(grant("oversized",new All(List.of(otherSubject,new Any(oversized))))),List.of(),List.of(),bindings,NOW.plusSeconds(1)));
    }

    @Test void unsupportedResolversObligationsAndSqlBindingsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SqlPolicyQueryCompiler.Bindings("r.tenant_id OR TRUE", Map.of(), SCHEMA));
        assertThrows(IllegalArgumentException.class, () -> new SqlPolicyQueryCompiler.Bindings("r.tenant_id", Map.of(SUBJECT, "r.owner"), SCHEMA));
        var missing = new SqlPolicyQueryCompiler.Bindings("r.tenant_id", Map.of(), SCHEMA);
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(query, List.of(grant("a", new Same(SUBJECT, OWNER))),
            List.of(), List.of(), missing, NOW.plusSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(query,
            List.of(grant("invalid-unicode", new Equal(OWNER, new Text("\ud800")))), List.of(), List.of(), bindings, NOW.plusSeconds(1)));
        var obligation = new Policy("obligation", TENANT, query.action(), "record", Effect.ALLOW, new Constant(true), Set.of("mask"));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(query, List.of(), List.of(obligation), List.of(), bindings, NOW.plusSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(query, List.of(grant("a", new Constant(true)), grant("a", new Constant(false))),
            List.of(), List.of(), bindings, NOW.plusSeconds(1)));
    }

    @Test void integerOrderingMatchesObjectDecisionsForBoundariesMalformedRowsAndNegation() {
        var amount=new Attribute(Namespace.RESOURCE,"amount");var ceiling=new Attribute(Namespace.RESOURCE,"ceiling");
        var numericSchema=new AttributeSchema(Map.of(SUBJECT,AttributeSchema.Type.TEXT,amount,AttributeSchema.Type.INTEGER,ceiling,AttributeSchema.Type.INTEGER));
        var numericBindings=new SqlPolicyQueryCompiler.Bindings("n.tenant_id",Map.of(amount,"n.amount",ceiling,"n.ceiling"),numericSchema);
        var values=java.util.Arrays.asList(null,"-9223372036854775808","-2","-1","0","1","2","10","9007199254740993","9223372036854775807",
            "9223372036854775808","-9223372036854775809","1.0","1e2","+1","01","-0"," 1","1\n","1 OR 1=1");
        jdbc.getJdbcTemplate().execute("CREATE TABLE numeric_fixture (id BIGINT PRIMARY KEY,tenant_id BIGINT,amount VARCHAR(64),ceiling VARCHAR(64))");
        for(int index=0;index<values.size();index++)jdbc.getJdbcTemplate().update("INSERT INTO numeric_fixture VALUES (?,1,?,?)",index,values.get(index),index%2==0?"1":"9007199254740993");
        var conditions=new ArrayList<Condition>();
        for(var operator:Comparison.values()) {
            for(long threshold:List.of(Long.MIN_VALUE,-1L,0L,1L,10L,9007199254740993L,Long.MAX_VALUE))conditions.add(new Compare(amount,operator,new IntegerValue(threshold)));
            conditions.add(new CompareAttributes(amount,operator,ceiling));
        }
        conditions.add(new Equal(amount,new IntegerValue(9007199254740993L)));
        conditions.add(new Same(amount,ceiling));
        conditions.add(new Not(new Compare(amount,Comparison.LT,new IntegerValue(0))));
        for(var condition:conditions)for(var effect:Effect.values()) {
            var grants=List.of(grant("numeric",new Constant(true)));
            var policies=effect==Effect.ALLOW?List.of(policy("numeric",effect,condition)):List.of(policy("all",Effect.ALLOW,new Constant(true)),policy("numeric-deny",effect,condition));
            var expected=new ArrayList<Long>();
            for(int index=0;index<values.size();index++) {
                var facts=new HashMap<>(query.facts());
                try {facts.put(amount,new IntegerValue(values.get(index)));}catch(IllegalArgumentException invalid){/* Missing trusted numeric fact. */}
                facts.put(ceiling,new IntegerValue(index%2==0?"1":"9007199254740993"));
                var object=new Request(query.subjectId(),TENANT,TENANT,query.action(),"record",true,facts,NOW);
                if(new PolicyDecisionPoint().evaluate(object,grants,policies,List.of(),Set.of()).outcome()==Outcome.ALLOW)expected.add((long)index);
            }
            var plan=compiler.compile(query,grants,policies,List.of(),numericBindings,NOW.plusSeconds(30));
            assertEquals(expected,jdbc.queryForList("SELECT n.id FROM numeric_fixture n WHERE "+plan.predicate()+" ORDER BY n.id",plan.parameters(),Long.class),condition+" "+effect);
            assertEquals(expected.size(),jdbc.queryForObject("SELECT COUNT(*) FROM numeric_fixture n WHERE "+plan.predicate(),plan.parameters(),Integer.class));
            assertEquals(expected.stream().skip(1).limit(2).toList(),jdbc.queryForList("SELECT n.id FROM numeric_fixture n WHERE "+plan.predicate()+" ORDER BY n.id LIMIT 2 OFFSET 1",plan.parameters(),Long.class));
        }
    }

    private void assertEquivalent(List<Grant> grants, List<Policy> policies, List<PlatformConstraint> constraints) {
        var expected = new ArrayList<Long>();
        for (var row : rows) {
            var facts = new HashMap<>(query.facts());
            if (row.owner() != null && !row.owner().isBlank() && row.owner().equals(row.owner().trim())) { facts.put(OWNER, new Text(row.owner())); }
            if (row.enabled() != null && (row.enabled() == 0 || row.enabled() == 1)) { facts.put(ENABLED, new Flag(row.enabled() == 1)); }
            var scope = row.tenant() == null ? new Scope(ScopeKind.PLATFORM, "platform") : new Scope(ScopeKind.TENANT, row.tenant().toString());
            var object = new Request(query.subjectId(), TENANT, scope, query.action(), "record", true, facts, NOW);
            if (new PolicyDecisionPoint().evaluate(object, grants, policies, constraints, Set.of()).outcome() == Outcome.ALLOW) { expected.add(row.id()); }
        }
        var plan = compiler.compile(query, grants, policies, constraints, bindings, NOW.plusSeconds(30));
        assertEquals(expected, ids(plan));
        assertEquals(expected.size(), jdbc.queryForObject("SELECT COUNT(*) FROM record_fixture r WHERE " + plan.predicate(), plan.parameters(), Integer.class));
        assertEquals(expected.stream().skip(1).limit(2).toList(), jdbc.queryForList("SELECT r.id FROM record_fixture r WHERE " + plan.predicate()
            + " ORDER BY r.id LIMIT 2 OFFSET 1", plan.parameters(), Long.class));
    }
    private List<Long> ids(SqlPolicyQueryCompiler.Plan plan) {
        return jdbc.queryForList("SELECT r.id FROM record_fixture r WHERE " + plan.predicate() + " ORDER BY r.id", plan.parameters(), Long.class);
    }
    private Grant grant(String id, Condition condition) {
        return new Grant(id, id, "alice", TENANT, query.action(), "record", condition, NOW.minusSeconds(1), NOW.plusSeconds(60));
    }
    private Policy policy(String id, Effect effect, Condition condition) {
        return new Policy(id, TENANT, query.action(), "record", effect, condition, Set.of());
    }
    private Condition randomCondition(Random random, int depth) {
        if (depth == 0) {
            return switch (random.nextInt(5)) {
                case 0 -> new Constant(random.nextBoolean()); case 1 -> new Same(SUBJECT, OWNER);
                case 2 -> new Equal(OWNER, new Text(random.nextBoolean() ? "alice" : "bob"));
                case 3 -> new Equal(ENABLED, new Flag(random.nextBoolean()));
                default -> new Not(new Equal(OWNER, new Text("甲")));
            };
        }
        return switch (random.nextInt(4)) {
            case 0 -> new All(List.of(randomCondition(random, depth - 1), randomCondition(random, depth - 1)));
            case 1 -> new Any(List.of(randomCondition(random, depth - 1), randomCondition(random, depth - 1)));
            case 2 -> new Not(randomCondition(random, depth - 1)); default -> randomCondition(random, 0);
        };
    }
    private static String env(String key, String fallback) { var value = System.getenv(key); return value == null || value.isBlank() ? fallback : value; }
    private record Row(long id, Long tenant, String owner, Integer enabled) {}
}
