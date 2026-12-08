package com.tiny.platform.authorization.contracts;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;

/** Module-owned executable points and trusted fact types; customer authorization comes from persistence. */
public final class ExportOperationContracts implements ExecutionContractProvider {
    /** Workload principal used for test-data generation delegation and its resource description. */
    public static final String DEMO_GENERATOR = "demo-generator";

    @Override public Collection<ExecutionContract.Module> modules() {
        var schema1 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"afterHash"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"beforeHash"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"billable"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"departmentId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"productCode"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRevision"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"selectedCount"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema2 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"inputHash"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"physicalEpoch"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"workload"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema3 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"authorityExpired"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"inputHash"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"physicalEpoch"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"retentionExpired"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"workload"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema4 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"dataset"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"field"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema5 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"displayName"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"username"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema6 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"billable"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"departmentId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"productCode"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema7 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"displayName"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userCode"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"username"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema8 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"taskId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var retryAttributes=new HashMap<PolicyModel.Attribute,AttributeSchema.Type>();
        retryAttributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT);
        retryAttributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),AttributeSchema.Type.TEXT);
        for(String field:List.of("id","tenantId","revision","dispatchRevision","status","inputHash","productCode"))retryAttributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,field),AttributeSchema.Type.TEXT);
        retryAttributes.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"selectedCount"),AttributeSchema.Type.INTEGER);
        var result = new ArrayList<ExecutionContract.Module>();
        result.add(new ExecutionContract.Module("native-demo-generation-control",List.of(new ExecutionContract("native-demo-generation-control",Set.of("demo.generation.retry.platform"),new AttributeSchema(retryAttributes)),new ExecutionContract("native-demo-generation-control",Set.of("demo.generation.retry.tenant"),new AttributeSchema(retryAttributes)))));

        result.add(new ExecutionContract.Module("native-demo-usage", List.of(
                new ExecutionContract("native-demo-usage-dataset", Set.of("demo.usage.native.platform.list"), schema1),
                new ExecutionContract("native-demo-usage-row", Set.of("demo.usage.native.platform.read"), schema1, com.tiny.platform.infrastructure.export.core.NativeDemoUsageFields.readCapabilities()),
                new ExecutionContract("native-demo-usage-row", Set.of("demo.usage.native.platform.create","demo.usage.native.platform.create.commit","demo.usage.native.platform.create.prepare","demo.usage.native.platform.create.result"), schema1, com.tiny.platform.infrastructure.export.core.NativeDemoUsageFields.createCapabilities()),
                new ExecutionContract("native-demo-usage-row", Set.of("demo.usage.native.platform.update","demo.usage.native.platform.update.commit","demo.usage.native.platform.update.prepare","demo.usage.native.platform.update.result"), schema1, com.tiny.platform.infrastructure.export.core.NativeDemoUsageFields.editCapabilities()),
                new ExecutionContract("native-demo-usage-row", Set.of("demo.usage.native.platform.delete","demo.usage.native.platform.delete.commit","demo.usage.native.platform.delete.prepare"), schema1),
                new ExecutionContract("native-demo-usage-dataset", Set.of("demo.usage.native.platform.generate","demo.usage.native.platform.generate.commit","demo.usage.native.platform.generate.prepare","demo.usage.native.platform.generate.status"), schema1),
                new ExecutionContract("native-demo-usage-dataset", Set.of("demo.usage.native.platform.clear","demo.usage.native.platform.clear.commit","demo.usage.native.platform.clear.prepare"), schema1),
                new ExecutionContract("native-demo-usage-dataset", Set.of("demo.usage.native.tenant.list"), schema1),
                new ExecutionContract("native-demo-usage-row", Set.of("demo.usage.native.tenant.read"), schema1, com.tiny.platform.infrastructure.export.core.NativeDemoUsageFields.readCapabilities()),
                new ExecutionContract("native-demo-usage-row", Set.of("demo.usage.native.tenant.create","demo.usage.native.tenant.create.commit","demo.usage.native.tenant.create.prepare","demo.usage.native.tenant.create.result"), schema1, com.tiny.platform.infrastructure.export.core.NativeDemoUsageFields.createCapabilities()),
                new ExecutionContract("native-demo-usage-row", Set.of("demo.usage.native.tenant.update","demo.usage.native.tenant.update.commit","demo.usage.native.tenant.update.prepare","demo.usage.native.tenant.update.result"), schema1, com.tiny.platform.infrastructure.export.core.NativeDemoUsageFields.editCapabilities()),
                new ExecutionContract("native-demo-usage-row", Set.of("demo.usage.native.tenant.delete","demo.usage.native.tenant.delete.commit","demo.usage.native.tenant.delete.prepare"), schema1),
                new ExecutionContract("native-demo-usage-dataset", Set.of("demo.usage.native.tenant.generate","demo.usage.native.tenant.generate.commit","demo.usage.native.tenant.generate.prepare","demo.usage.native.tenant.generate.status"), schema1),
                new ExecutionContract("native-demo-usage-dataset", Set.of("demo.usage.native.tenant.clear","demo.usage.native.tenant.clear.commit","demo.usage.native.tenant.clear.prepare"), schema1)
            )));
        result.add(new ExecutionContract.Module("native-demo-generation-cleanup", List.of(
                new ExecutionContract("native-demo-generation-cleanup", Set.of("demo.generation.technical.tenant.cleanup"), schema2),
                new ExecutionContract("native-demo-generation-cleanup", Set.of("demo.generation.technical.platform.cleanup"), schema2),
                new ExecutionContract("native-demo-generation-cleanup", Set.of("demo.generation.technical.tenant.fail"), schema2),
                new ExecutionContract("native-demo-generation-cleanup", Set.of("demo.generation.technical.platform.fail"), schema2),
                new ExecutionContract("native-demo-generation-cleanup", Set.of("demo.generation.technical.tenant.expire"), schema2),
                new ExecutionContract("native-demo-generation-cleanup", Set.of("demo.generation.technical.platform.expire"), schema2)
            )));
        result.add(new ExecutionContract.Module("native-export-technical", List.of(
                new ExecutionContract("native-export-technical", Set.of("export.technical.platform.fail"), schema3),
                new ExecutionContract("native-export-technical", Set.of("export.technical.platform.expire"), schema3),
                new ExecutionContract("native-export-technical", Set.of("export.technical.platform.retire"), schema3),
                new ExecutionContract("native-export-technical", Set.of("export.technical.platform.cleanup"), schema3),
                new ExecutionContract("native-export-technical", Set.of("export.technical.tenant.fail"), schema3),
                new ExecutionContract("native-export-technical", Set.of("export.technical.tenant.expire"), schema3),
                new ExecutionContract("native-export-technical", Set.of("export.technical.tenant.retire"), schema3),
                new ExecutionContract("native-export-technical", Set.of("export.technical.tenant.cleanup"), schema3)
            )));
        result.add(new ExecutionContract.Module("native-export", List.of(
                new ExecutionContract("native-export-job", Set.of("export.native.platform.submit","export.native.platform.submit.commit","export.native.platform.submit.prepare"), schema4),
                new ExecutionContract("native-export-job", Set.of("export.native.platform.execute"), schema4),
                new ExecutionContract("native-export-job", Set.of("export.native.platform.publish"), schema4),
                new ExecutionContract("native-export-job", Set.of("export.native.platform.download"), schema4),
                new ExecutionContract("native-export-job", Set.of("export.native.platform.field"), schema4),
                new ExecutionContract("native-export-user", Set.of("export.native.platform.user-row"), schema5),
                new ExecutionContract("native-export-usage", Set.of("export.native.platform.usage-row"), schema6),
                new ExecutionContract("native-export-job", Set.of("export.native.tenant.submit","export.native.tenant.submit.commit","export.native.tenant.submit.prepare"), schema4),
                new ExecutionContract("native-export-job", Set.of("export.native.tenant.execute"), schema4),
                new ExecutionContract("native-export-job", Set.of("export.native.tenant.publish"), schema4),
                new ExecutionContract("native-export-job", Set.of("export.native.tenant.download"), schema4),
                new ExecutionContract("native-export-job", Set.of("export.native.tenant.field"), schema4),
                new ExecutionContract("native-export-user", Set.of("export.native.tenant.user-row"), schema7),
                new ExecutionContract("native-export-usage", Set.of("export.native.tenant.usage-row"), schema6)
            )));
        result.add(new ExecutionContract.Module("export-task-query", List.of(
                new ExecutionContract("export-task", Set.of("tenant.export.task.list"), schema8),
                new ExecutionContract("export-task", Set.of("tenant.export.task.read"), schema8),
                new ExecutionContract("export-task", Set.of("platform.export.task.list"), schema8),
                new ExecutionContract("export-task", Set.of("platform.export.task.read"), schema8)
            )));
        return result.stream().map(module -> new ExecutionContract.Module(module.id(), module.operations().stream().map(this::reviewedHttpChecks).toList())).toList();
    }
    /** Actual public dispatch: branch predicates are server-resolved and do not grant supporting actions. */
    private ExecutionContract reviewedHttpChecks(ExecutionContract contract) {
        for (String scope : List.of("platform", "tenant")) {
            String demo = "demo.usage.native." + scope + ".";
            for (String verb : List.of("read", "update", "generate.status", "create.prepare", "create.commit",
                    "update.prepare", "update.commit", "create.result", "update.result", "delete.prepare", "delete.commit")) {
                String entry = demo + verb;
                if (contract.executionPoints().contains(entry)) contract = contract.withPrimaryChecks(entry);
            }
            String list = demo + "list";
            if (contract.executionPoints().contains(list)) contract = contract.withPrimaryChecks(list)
                .withConditionalChecks(list, "view", "The validated list purpose is absent or view", List.of(Set.of(list, demo + "read")))
                .withConditionalChecks(list, "edit", "The validated list purpose is edit", List.of(Set.of(list, demo + "update")));
            for (String stage : List.of("prepare", "commit")) {
                String clear = demo + "clear." + stage, generate = demo + "generate." + stage;
                if (contract.executionPoints().contains(clear)) contract = contract.withEntryChecks(clear, List.of(Set.of(clear, demo + "delete")));
                if (contract.executionPoints().contains(generate)) contract = contract.withEntryChecks(generate, List.of(Set.of(generate, demo + "create")));
            }
            String submitGeneration = demo + "generate.commit";
            if (contract.executionPoints().contains(submitGeneration)) {
                contract = contract.withWorkloadDependency(new ExecutionContract.WorkloadDependency(
                    submitGeneration, DEMO_GENERATOR, "测试数据生成服务", ExecutionContract.WorkloadPhase.SUBMIT));
            }
            String export = "export.native." + scope + ".";
            for (String suffix : List.of("submit.prepare", "submit.commit", "download")) {
                String entry = export + suffix;
                if (!contract.executionPoints().contains(entry)) continue;
                var base = new HashSet<String>(Set.of(entry, export + "field"));
                boolean submit = suffix.startsWith("submit.");
                if (submit) { base.add(export + "execute"); base.add(export + "publish"); }
                contract = contract.withEntryChecks(entry, List.of(Set.copyOf(base)));
                if (submit) { var sync = new HashSet<>(base); sync.add(export + "download");
                    contract = contract.withConditionalChecks(entry, "synchronous-download", "The validated original submission mode is SYNC", List.of(Set.copyOf(sync))); }
                for (String dataset : List.of("user", "usage")) {
                    var datasetChecks = new HashSet<>(base); datasetChecks.add(export + dataset + "-row");
                    contract = contract.withConditionalChecks(entry, dataset + "-dataset", "At least one validated request or persisted job sheet uses the " + dataset + " dataset; all applicable sheet checks are required", List.of(Set.copyOf(datasetChecks)));
                }
            }
            for (String verb : List.of("list", "read")) {
                String entry = scope + ".export.task." + verb;
                if (contract.executionPoints().contains(entry)) contract = contract.withPrimaryChecks(entry);
            }
        }
        return contract;
    }

}
