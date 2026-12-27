package com.tiny.platform.authorization.contracts;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;

/** Module-owned executable points and trusted fact types; customer authorization comes from persistence. */
public final class WorkflowOperationContracts implements ExecutionContractProvider {
    @Override public Collection<ExecutionContract.Module> modules() {
        var schema1 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"inputHash"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"submittedSubjectId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema2 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"delegatedWorkflowFamily"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assetKey"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assetType"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"payloadSha256"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedVersion"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema3 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"engine"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema4 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentSha256"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"source"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema5 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"source"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema6 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema7 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deploymentId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"resourceName"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema8 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"actorId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ended"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema9 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema10 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"taskId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assigneeId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"suspended"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"unassigned"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema11 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deployed"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelKey"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedContentSha256"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDescriptionSha256"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedName"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedSvgSha256"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema12 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"deployed"),AttributeSchema.Type.FLAG),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelId"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"modelKey"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var schema13 = new AttributeSchema(Map.ofEntries(Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedAuthenticationState"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedCredentialRealm"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedOriginalVerificationEpochSecond"),AttributeSchema.Type.INTEGER),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"trustedTotpRecency"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentSha256"),AttributeSchema.Type.TEXT),Map.entry(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT)));
        var result = new ArrayList<ExecutionContract.Module>();
        result.add(new ExecutionContract.Module("workflow-business", List.of(
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_config_change.approve"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_config_change.manage"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_config_change.start"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_connector_publish.approve"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_connector_publish.manage"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_connector_publish.start"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_permission_publish.approve"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_permission_publish.manage"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_permission_publish.start"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_role_baseline_change.approve"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_role_baseline_change.manage"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_role_baseline_change.start"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_template_publish.approve"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_template_publish.manage"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_template_publish.start"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_onboarding.approve"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_onboarding.manage"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_onboarding.start"), schema1)
                    .withEntryChecks("workflow-business.platform_tenant_onboarding.start", List.of(Set.of("workflow-business.platform_tenant_onboarding.start", "workflow-definition.start"))),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_plan_change.approve"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_plan_change.manage"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_plan_change.start"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_suspend_restore.approve"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_suspend_restore.manage"), schema1),
                new ExecutionContract("workflow-business-request", Set.of("workflow-business.platform_tenant_suspend_restore.start"), schema1),
                new ExecutionContract("workflow-governance-publication", Set.of("workflow-asset.configuration.publish"), schema2),
                new ExecutionContract("workflow-governance-publication", Set.of("workflow-asset.connector.publish"), schema2),
                new ExecutionContract("workflow-governance-publication", Set.of("workflow-asset.template.publish"), schema2)
            )));
        result.add(new ExecutionContract.Module("workflow-engine", List.of(
                new ExecutionContract("workflow-engine", Set.of("workflow-engine.read"), schema3).withPrimaryChecks()
            )));
        result.add(new ExecutionContract.Module("workflow-deployment", List.of(
                new ExecutionContract("workflow-deployment", Set.of("workflow-deployment.create"), schema4).withPrimaryChecks(),
                new ExecutionContract("workflow-deployment", Set.of("workflow-deployment.delete"), schema5).withPrimaryChecks(),
                new ExecutionContract("workflow-deployment", Set.of("workflow-deployment.list"), schema5).withPrimaryChecks()
            )));
        result.add(new ExecutionContract.Module("workflow-definition", List.of(
                new ExecutionContract("workflow-definition", Set.of("workflow-definition.delete"), schema6).withPrimaryChecks(),
                new ExecutionContract("workflow-definition", Set.of("workflow-definition.list"), schema6).withPrimaryChecks(),
                new ExecutionContract("workflow-definition-artifact", Set.of("workflow-definition.read-xml"), schema7).withPrimaryChecks(),
                familyChecks(new ExecutionContract("workflow-definition", Set.of("workflow-definition.start"), schema6),"workflow-definition.start","start",result)
            )));
        result.add(new ExecutionContract.Module("workflow-history", List.of(
                new ExecutionContract("workflow-history-instance", Set.of("workflow-history-instance.list"), schema8).withPrimaryChecks(),
                new ExecutionContract("workflow-history-task", Set.of("workflow-history-task.list"), schema8).withPrimaryChecks()
            )));
        result.add(new ExecutionContract.Module("workflow-instance", List.of(
                familyChecks(new ExecutionContract("workflow-instance", Set.of("workflow-instance.activate"), schema9),"workflow-instance.activate","manage",result),
                familyChecks(new ExecutionContract("workflow-instance", Set.of("workflow-instance.delete"), schema9),"workflow-instance.delete","manage",result),
                new ExecutionContract("workflow-instance", Set.of("workflow-instance.list"), schema9).withPrimaryChecks(),
                familyChecks(new ExecutionContract("workflow-instance", Set.of("workflow-instance.suspend"), schema9),"workflow-instance.suspend","manage",result)
            )));
        result.add(new ExecutionContract.Module("workflow-task", List.of(
                familyChecks(new ExecutionContract("workflow-task", Set.of("workflow-task.claim"), schema10),"workflow-task.claim","approve",result),
                completionChecks(new ExecutionContract("workflow-task", Set.of("workflow-task.complete"), schema10),result),
                new ExecutionContract("workflow-task", Set.of("workflow-task.list"), schema10).withPrimaryChecks(),
                // Independent lifecycle action: only the current assignee may return a claimed
                // task to the candidate pool. It carries no business-family approve branch.
                new ExecutionContract("workflow-task", Set.of("workflow-task.release"), schema10).withPrimaryChecks()
            )));
        result.add(new ExecutionContract.Module("workflow-model", List.of(
                new ExecutionContract("workflow-model", Set.of("workflow-model.create"), schema11).withPrimaryChecks(),
                new ExecutionContract("workflow-model", Set.of("workflow-model.delete"), schema12).withPrimaryChecks(),
                new ExecutionContract("workflow-model", Set.of("workflow-model.deploy"), schema12).withEntryChecks("workflow-model.deploy",List.of(Set.of("workflow-model.deploy","workflow-deployment.create"))),
                new ExecutionContract("workflow-model", Set.of("workflow-model.groups","workflow-model.list"), schema12).withPrimaryChecks(),
                new ExecutionContract("workflow-model", Set.of("workflow-model.read-content"), schema12).withPrimaryChecks(),
                new ExecutionContract("workflow-model", Set.of("workflow-model.update"), schema11).withPrimaryChecks(),
                new ExecutionContract("workflow-model", Set.of("workflow-model.validate"), schema12).withPrimaryChecks()
            )));
        result.add(new ExecutionContract.Module("workflow-content", List.of(
                new ExecutionContract("workflow-content", Set.of("workflow-content.normalize"), schema13).withPrimaryChecks(),
                new ExecutionContract("workflow-content", Set.of("workflow-content.validate"), schema13).withPrimaryChecks()
            )));
        return List.copyOf(result);
    }
    /** The engine resolves the deployed definition key under its lock; clients cannot pick these branches. */
    private static ExecutionContract familyChecks(ExecutionContract contract,String point,String phase,List<ExecutionContract.Module> installed) {
        var result=contract.withPrimaryChecks();
        var families=installed.stream().filter(module->module.id().equals("workflow-business"))
            .flatMap(module->module.operations().stream()).flatMap(operation->operation.executionPoints().stream())
            .filter(execution->execution.startsWith("workflow-business.")&&execution.endsWith("."+phase)).sorted().toList();
        for(String family:families) {
            String process=family.substring("workflow-business.".length(),family.length()-phase.length()-1);
            result=result.withConditionalChecks(point,process.replace('_','-'),
                "Locked deployed process key is "+process+"; current requester must pass its "+phase+" operation",
                List.of(Set.of(point,family)));
        }
        return result;
    }
    private static ExecutionContract completionChecks(ExecutionContract contract,List<ExecutionContract.Module> installed) {
        String point="workflow-task.complete";
        var result=familyChecks(contract,point,"approve",installed);
        // The same requester captures native claims only for an unapplied, approving business command.
        // Every matching condition applies; these alternatives are never combined as caller-selectable OR.
        result=completionBranch(result,"onboarding","platform_tenant_onboarding","approving an unapplied request",
            "tenant.provision.create","tenant.provision.baseline","tenant.provision.initial-admin");
        result=completionBranch(result,"tenant-plan","platform_tenant_plan_change","approving an unapplied request","platform-tenant.profile.update");
        result=completionBranch(result,"tenant-freeze","platform_tenant_suspend_restore","approving an unapplied request whose immutable action is freeze","platform-tenant.lifecycle.freeze");
        result=completionBranch(result,"tenant-unfreeze","platform_tenant_suspend_restore","approving an unapplied request whose immutable action is unfreeze","platform-tenant.lifecycle.unfreeze");
        result=completionBranch(result,"connector","platform_connector_publish","approving an unapplied request","workflow-asset.connector.publish");
        result=completionBranch(result,"template","platform_template_publish","approving an unapplied request","workflow-asset.template.publish");
        result=completionBranch(result,"configuration","platform_config_change","approving an unapplied request","workflow-asset.configuration.publish");
        result=completionBranch(result,"new-role","platform_role_baseline_change","approving an unapplied request with a new role definition","role.create");
        result=completionBranch(result,"changed-role","platform_role_baseline_change","approving an unapplied request with a changed existing role definition","role.update");
        result=completionBranch(result,"new-permission","platform_permission_publish","approving an unapplied request with a new permission definition","permission.definition.create");
        result=completionBranch(result,"changed-permission","platform_permission_publish","approving an unapplied request with a changed existing permission definition","permission.definition.update");
        for(String family:List.of("platform_role_baseline_change","platform_permission_publish")) {
            String name=family.equals("platform_role_baseline_change")?"role":"permission";
            result=completionBranch(result,name+"-grant",family,"approving an unapplied request with one or more explicit grant deltas",
                "role.permissions.change","role.permission.grant","role.grant-condition.write");
            result=completionBranch(result,name+"-revoke",family,"approving an unapplied request with one or more explicit revoke deltas",
                "role.permissions.change","role.permission.revoke","role.grant-condition.write");
        }
        return result;
    }
    private static ExecutionContract completionBranch(ExecutionContract contract,String name,String family,String condition,String... points) {
        var checks=new HashSet<>(Set.of("workflow-task.complete","workflow-business."+family+".approve"));checks.addAll(List.of(points));
        return contract.withConditionalChecks("workflow-task.complete","native-"+name,
            "Locked process key is "+family+" and "+condition,List.of(Set.copyOf(checks)));
    }

}
