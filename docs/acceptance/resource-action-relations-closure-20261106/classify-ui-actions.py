#!/usr/bin/env python3
"""Read-only classification evidence. Does not connect to or mutate a database.

Purposes are reviewed against named component workflows below, not inferred from
HTTP verbs. HTTP method is only used as a final compatibility assertion.
"""
import collections
import hashlib
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
OUT = Path(__file__).resolve().parent
BASE = ROOT / 'docs/acceptance/resource-action-relations-20261106/after/snapshot.json'
S = json.loads(BASE.read_text())
index = lambda kind: {r['id']: r for r in S if r['type'] == kind}
UI, API, MENU, PERMISSION = (index(k) for k in ('ui', 'api', 'menu', 'permission'))
OP = {r['point']: r['action'] for r in S if r['type'] == 'operation'}
BINDINGS = [r for r in S if r['type'] == 'binding']
REQ = collections.defaultdict(list)
for r in S:
    if r['type'] == 'req': REQ[r['kind'], r['owner']].append(r)

def normal(path): return re.sub(r'\{[^}]+\}', '{}', path)
def sha(path): return hashlib.sha256(path.read_bytes()).hexdigest()
def evidence(path, needle=None):
    path = path.split(':')[0]
    lines = (ROOT / path).read_text().splitlines()
    if needle:
        matches = [(i, line) for i, line in enumerate(lines, 1) if needle in line]
        assert matches, (path, needle)
        line, text = matches[0]
    else:
        line, text = next((i, x) for i, x in enumerate(lines, 1) if x.strip())
    return {'path': path, 'line': line, 'text': text, 'sha256': sha(ROOT / path)}

P = 'tiny-platform-ui/packages/'
A = P + 'access-control-ui/src/'
I = P + 'identity-ui/src/'
T = P + 'tenant-ui/src/'
W = 'tiny-workflow/tiny-workflow-ui/src/'
N = 'tiny-numbering/tiny-numbering-ui/src/'
Q = 'tiny-scheduling/tiny-scheduling-ui/src/'
D = P + 'dict-ui/src/'
E = P + 'export-ui/src/'

# Reviewed current call-chain anchors. Reused PLATFORM/TENANT components have
# different scope-specific transport adapters; the database mapping below still
# resolves each edge separately in its owner's actual scope.
FAMILIES = {
 '/system/menu': [(A+'pages/menu/Menu.vue','await createMenu'),(A+'pages/menu/Menu.vue','await loadData() //'),(A+'pages/menu/MenuForm.vue','await menuTreeAll()'),(A+'pages/resource/ResourceBusinessPermissions.vue','await replaceMenuRequirements')],
 '/system/resource/menus': [(A+'pages/menu/Menu.vue','await createMenu'),(A+'pages/resource/ApiDependencyEditor.vue','await saveApiDependencies'),(A+'pages/resource/MenuUsageReferences.vue','await saveMenuUsageReferences'),(A+'pages/resource/ResourceBusinessPermissions.vue','await replaceMenuRequirements')],
 '/system/resource/ui-actions': [(A+'pages/resource/CarrierManagement.vue','await editCarrier'),(A+'pages/resource/CarrierManagement.vue','await getCarrier'),(A+'pages/resource/ApiDependencyEditor.vue','await saveApiDependencies'),(A+'pages/resource/ResourceBusinessPermissions.vue','await replaceCarrierRequirements')],
 '/system/resource/api-endpoints': [(A+'pages/resource/CarrierManagement.vue','await editCarrier'),(A+'pages/resource/ApiDependents.vue','await getApiDependents'),(A+'pages/resource/OperationVerificationEditor.vue','await saveOperationVerification'),(A+'pages/resource/ResourceBusinessPermissions.vue','await replaceCarrierRequirements')],
 '/system/role': [(A+'pages/role/role.vue','await createRole'),(A+'pages/role/NavigationGrantEditor.vue','await writeRoleNavigationGrants'),(A+'pages/role/NavigationGrantEditor.vue','await getGrantCondition'),(A+'pages/role/role.vue','await changeRoleMembers')],
 '/system/datascope': [(A+'pages/datascope/DataScope.vue','await writeGrantConditions')],
 '/system/user': [(I+'pages/user/User.vue','await provisionUser'),(I+'pages/user/UserForm.vue','await getOrgList'),(I+'pages/user/UserForm.vue','await Promise.all([getUserById'),(I+'pages/user/TenantMemberships.vue','await changeTenantMembership')],
 '/system/tenant': [(T+'pages/tenant/Tenant.vue','await updateTenant'),(T+'pages/tenant/TenantCreateWizard.vue','await precheckTenantCreate'),(T+'pages/platform/tenants/TenantDetail.vue','await getTenantPermissionSummary'),(T+'pages/platform/tenants/TenantDetail.vue','await diffTenantPlatformTemplate')],
 '/system/org': [(T+'pages/org/Organization.vue','await getOrgTree'),(T+'pages/org/OrgForm.vue','await updateOrg'),(T+'pages/org/Organization.vue','await writeOrganizationAffiliation')],
 '/platform/users/governance': [(I+'pages/platform/users/components/PlatformUserGovernanceTab.vue','await provisionPlatformUser'),(I+'pages/platform/users/components/PlatformUserGovernanceTab.vue','await changePlatformUserRoles'),(I+'pages/platform/users/components/PlatformUserGovernanceTab.vue','await listPlatformRoleOptions')],
 '/platform/users/tenant-stewardship': [(I+'api/platform-tenant-user.ts','getPlatformTenantUserDetail')],
 '/platform/policies': [(A+'pages/platform/policies/PolicyProposals.vue','await api.propose'),(A+'pages/platform/policies/PolicyProposals.vue','await api.approve')],
 '/platform/role-assignment-requests': [(A+'pages/platform/role-assignment-requests/PlatformRoleApprovals.vue','await precheckPlatformRoleAssignmentRequest'),(A+'pages/platform/role-assignment-requests/PlatformRoleApprovals.vue','await submitPlatformRoleAssignmentRequest'),(A+'pages/platform/role-assignment-requests/PlatformRoleApprovals.vue','await listPlatformRoleOptions')],
 '/platform/role-constraints': [(A+'pages/platform/role-constraints/PlatformRoleConstraints.vue','await listPlatformRoleOptions'),(A+'pages/platform/role-constraints/PlatformRoleConstraints.vue','await createPlatformHierarchy'),(A+'pages/platform/role-constraints/PlatformRoleConstraints.vue','await deleteActions')],
 '/system/role/constraint': [(A+'pages/constraint/RoleConstraint.vue','await getAllRoles'),(A+'pages/constraint/RoleConstraint.vue','await createHierarchy'),(A+'pages/constraint/RoleConstraint.vue','await deleteActions')],
 '/platform/dicts': [(D+'pages/dict/dictType.vue','await createPlatformDictType'),(D+'pages/dict/dictItem.vue','await createPlatformDictItem'),(D+'pages/dict/dictItem.vue','await getPlatformVisibleDictTypes')],
 '/system/dict': [(D+'pages/dict/dictType.vue','await createDictType'),(D+'pages/dict/dictItem.vue','await createDictOverlay'),(D+'pages/dict/dictItem.vue','await getDictOverlayCandidates')],
 '/system/numbering': [(N+'pages/NumberingRuleManagement.vue','await listNumberingRuleVersions'),(N+'pages/NumberingRuleManagement.vue','await getStructuredNumberingRule'),(N+'pages/NumberingRuleManagement.vue','await publishNumberingRule'),(N+'pages/NumberingRuleManagement.vue','await deriveMissingNumberingTemplates')],
 '/profile/setting': [(I+'pages/Setting.vue','await writeSelfProfile'),(I+'pages/Setting.vue','await loadUserInfo()'),(I+'pages/Setting.vue','await uploadOwnAvatar'),(I+'pages/Setting.vue','await changeSelfPassword')],
 '/profile/center': [(I+'pages/Profile.vue','await readOwnAvatar'),(I+'pages/Profile.vue','/sys/users/current/login-history')],
 '/export/task': [(E+'pages/export/ExportTaskExamples.vue','await exportSync'),(E+'api/export.ts','await prepareExport'),(E+'api/export.ts','await request.get<Blob>')],
 '/export/testData': [(E+'api/export.ts','await prepareExport'),(E+'api/demoExportUsage.ts',None)],
 '/system/audit/authentication': [(P+'audit-ui/src/pages/audit/AuthenticationAudit.vue',None)],
 '/system/audit/authorization': [(P+'audit-ui/src/pages/audit/AuthorizationAudit.vue',None)],
 '/platform/process': [(W+'pages/modeling/ProcessDraftList.vue','await createTemplateDraft'),(W+'pages/modeling/ProcessDraftList.vue','await processModelApi.validateModel'),(W+'pages/Instance.vue','await instanceApi.cancellationPreview'),(W+'pages/Task.vue','await taskApi.completeTask')],
 '/process/modeling': [(W+'pages/modeling/ProcessDesigner.vue','await processModelApi.saveModel'),(W+'pages/modeling/ProcessDraftList.vue','await processModelApi.validateModel')],
 '/process/deployment': [(W+'pages/Deployment.vue','await deploymentApi.deployProcess')],
 '/process/definition': [(W+'pages/Definition.vue','await processApi.deleteProcessDefinition'),(W+'pages/Definition.vue','await executeConfirmedStart')],
 '/process/instance': [(W+'pages/Instance.vue','await instanceApi.cancellationPreview'),(W+'pages/Instance.vue','await instanceApi.cancelInstance')],
 '/process/task': [(W+'pages/Task.vue','await taskApi.claimTask'),(W+'pages/Task.vue','await taskApi.completeTask')],
 '/platform/scheduling': [(Q+'components/ChainEditor.vue','await Promise.all([listChainVersions'),(Q+'components/ChainEditor.vue','await updateChainViewport'),(Q+'pages/ChainHistory.vue','await triggerChainRunNode'),(Q+'components/ExecutionControlPanel.vue','await commandExecutionControl')],
 '/scheduling/chain': [(Q+'components/ChainEditor.vue','await Promise.all([listChainVersions'),(Q+'components/ChainEditor.vue','await updateChainViewport'),(Q+'components/ChainEditor.vue','await taskList')],
 '/scheduling/chain/history': [(Q+'pages/ChainHistory.vue','await getChainRunNodes'),(Q+'pages/ChainHistory.vue','await triggerChainRunNode'),(Q+'pages/ChainHistory.vue','await submitChainRunControl')],
 '/scheduling/task': [(Q+'api/scheduling.ts',None),(Q+'components/ExecutionControlPanel.vue','await commandExecutionControl')],
 '/scheduling/audit': [(Q+'api/scheduling.ts',None)],
}

MANIFESTS = []
for suffix in ('core','modules','support','presentation'):
    path = f'scripts/platform/resource-api-dependencies-{suffix}.json'
    for entry in json.loads((ROOT/path).read_text())['owners']:
        if entry['owner']['type'] == 'UI_ACTION': MANIFESTS.append((path, entry))

def declarations(owner, endpoint):
    found = []
    for path, entry in MANIFESTS:
        spec = entry['owner']
        if (spec['level']==owner['scope'] and spec['tenantId'] in (owner['tenant'],'*')
            and spec['pagePath']==owner['path'] and spec['actionKey']==owner['key']
            and spec['kind']==owner['kind']):
            for api in entry['apis']:
                if (api['method'],api['uri']) == (endpoint['method'],endpoint['path']):
                    found.append((path,entry,api))
    assert len(found)<=1
    if found: return found[0]
    k = owner['key']
    if owner['path']=='/system/user' and (k=='memberships' or k.startswith('tenant-membership-')): migration='499-tenant-membership-presentation.yaml'
    elif owner['id']==9504 and endpoint['path'].endswith('/viewport'): migration='502-existing-optional-gesture-dependencies.yaml'
    elif k in ('tenant-permission-summary','tenant-template-diff'): migration='503-tenant-detail-gestures.yaml'
    elif owner['path']=='/scheduling/task' and k.startswith('scheduling-execution-'): migration='504-tenant-execution-control-gestures.yaml'
    else: raise AssertionError(('No reviewed declaration',owner,endpoint))
    return ('tiny-platform-boot/src/main/resources/db/changelog/'+migration, {'evidence':[]}, {'method':endpoint['method'],'uri':endpoint['path']})

# The set is based on inspected handler call chains. Each entry names the
# collection whose read follows the specific mutation handler, not all GETs.
REFRESH = {
 '/platform/dicts': {'/platform/dict/types','/platform/dict/items'},
 '/system/dict': {'/dict/types','/dict/items'},
 '/system/tenant': {'/sys/tenants'}, '/system/user': {'/sys/users'},
 '/platform/users/governance': {'/platform/users'}, '/system/role': {'/sys/roles'},
 '/system/menu': {'/sys/menus'}, '/system/resource/menus': {'/sys/menus'},
 '/system/resource/ui-actions': {'/sys/ui-actions'},
 '/system/resource/api-endpoints': {'/sys/api-endpoints'},
 '/platform/policies': {'/platform/policies/proposals'},
 '/platform/role-assignment-requests': {'/platform/role-assignment-requests'},
 '/export/testData': {'/demo/export-usage'},
 '/system/audit/authorization': {'/platform/audit/authorization','/platform/audit/authorization/summary','/sys/audit/authorization','/sys/audit/authorization/summary'},
 '/platform/role-constraints': {f'/platform/role-constraints/{x}' for x in ('hierarchy','mutex','prerequisite','cardinality')},
 '/system/role/constraint': {f'/sys/role-constraints/{x}' for x in ('hierarchy','mutex','prerequisite','cardinality')},
}

def purpose(owner, endpoint, relation):
    page,k,path,method = owner['path'],owner['key'],endpoint['path'],endpoint['method']
    if owner['id'] in (9440,9445) and path=='/sys/permissions/options': return 'LEGACY','OBSOLETE_HTTP_DEPENDENCY','Menu creation now mounts MenuForm with definition-only submit; permission selection exists only in the separately opened business-permission editor.'
    if owner['id'] in (5793,5794) and method=='PUT' and path=='/sys/roles/{roleId}/permission-grants': return 'LEGACY','OBSOLETE_HTTP_DEPENDENCY','ResourceTransfer mounts NavigationGrantEditor; its sole write is writeRoleNavigationGrants. Internal grant-condition authorization still executes inside that command.'
    # Explicit prepare/preview workflows inspected in export.ts, demoExportUsage,
    # avatar APIs, TenantCreateWizard, approval precheck, Instance, ProcessDraftList.
    validations = ('/export/prepare/', '/demo/export-usage/prepare/')
    if path.startswith(validations) or path in ('/sys/tenants/precheck','/sys/users/current/avatar/prepare','/sys/users/current/avatar/delete-prepare','/platform/users/{id}/roles/precheck','/platform/role-assignment-requests/precheck','/process/instance/{instanceId}/cancellation-preview','/process/models/{id}/validate'):
        return 'VALIDATION','CONFIRMED','Explicit prepare/precheck/cancellation-preview/model validation in the current handler chain; original endpoint authorization remains mandatory.'
    # Explicit picker/reference sources, including selecting a target rule/version.
    references={'/sys/org/list','/sys/menus/tree/all','/sys/permissions/options','/sys/permissions','/platform/roles/options','/sys/roles/all','/sys/roles/{id}/member-candidates','/sys/users/{id}/role-candidates','/dict/types/{dictTypeId}/overlay-candidates'}
    if path in references or (page=='/system/tenant' and k=='create' and path in ('/process/definitions','/platform/tenant-baselines','/platform/tenant-baselines/{id}')) or (page=='/platform/role-assignment-requests' and k=='submit' and path=='/platform/users') or (k in ('scheduling-task-create','scheduling-task-update') and path in ('/sys/scheduling/executors','/platform/scheduling/executors')) or (k=='scheduling-chain-editor' and path in ('/sys/scheduling/tasks','/platform/scheduling/tasks')) or (k=='scheduling-chain-execute' and path.endswith('/versions')) or (page=='/system/numbering' and k in ('numbering-rule-update','numbering-rule-retire','numbering-rule-delete','numbering-rule-publish','numbering-rule-preview') and path=='/sys/numbering/rules/{ruleCode}/versions') or (k in ('item','overrides') and path in ('/platform/dict/types','/dict/types/current')):
        return 'REFERENCE_QUERY','CONFIRMED','Current component reads selectable parent, permission, role, user, executor, template or version candidates; it does not turn the referenced read into the editing action.'
    # Read endpoints serving edit forms can be required positive owner actions;
    # this does not make them the command that commits the user's mutation.
    reader = k in ('type','item','overrides','hierarchy','mutex','prerequisite','cardinality','violations','view','list-query','tenant-list-query','tenant-view','tenant-directory-view','identity-view','roles-view','approval-list','memberships','profile-base','profile-login-history','self-basic','self-password','self-security','process-definition','process-instance','process-task','process-model-drafts','process-model-design','scheduling-chain','scheduling-task','scheduling-logs','scheduling-history','scheduling-audit','scheduling-cluster') or any(k.endswith(x) for x in ('-read','-view','-detail','-versions','-preview','-export','-download','-dependents','-summary','-diff')) or k.startswith('numbering-detail-') or k in ('scheduling-task-runs','scheduling-task-run-log','scheduling-run-nodes','process-instance-tasks')
    if method in ('GET','HEAD'):
        if path in REFRESH.get(page,set()) and not reader:
            return 'REFRESH','CONFIRMED','Named mutation handler reloads this collection after its successful command; the collection retains its separate read action.'
        if reader:
            if relation=='INDEPENDENT_ACTION' and k not in ('profile-base','process-instance'):
                return 'AUXILIARY_READ','CONFIRMED','The detail/view gesture supplements its primary result with separately authorized related-object, role, approval, log or version information.'
            return 'EXECUTE','CONFIRMED','Explicit view/tab/query/download gesture reads its primary result in the current component.'
        return 'AUXILIARY_READ','CONFIRMED','Current editor/compound gesture reads existing state, revision, selected-object detail or current control state; endpoint authorization is retained separately.'
    return 'EXECUTE','CONFIRMED','Current gesture invokes this registered command (possibly one step of a compound gesture); mapping is DIRECT_ENTRY_ONLY and does not claim to enumerate internal PEPs.'

rows=[]
for edge in [r for r in S if r['type']=='edge' and r['kind']=='UI_ACTION']:
    owner,endpoint=UI[edge['owner']],API[edge['api']]
    assert owner['enabled'] and endpoint['enabled'] and owner['scope']==endpoint['scope'] and owner['tenant']==endpoint['tenant']
    matches=[b for b in BINDINGS if b['method']==endpoint['method'] and normal(b['path'])==normal(endpoint['path']) and b['scope'] in (owner['scope'],'PLATFORM_OR_TENANT')]
    assert len(matches)==1,(owner['id'],endpoint['id'],matches)
    point=matches[0]['platformPoint' if owner['scope']=='PLATFORM' else 'tenantPoint']
    action=OP[point]
    groups=collections.defaultdict(set)
    for r in REQ['UI_ACTION',owner['id']]:
        groups[r['group']]
        if not r['negated']: groups[r['group']].add(PERMISSION[r['permission']]['action'])
    mandatory=set.intersection(*groups.values()) if groups else set()
    relation='CURRENT_ACTION' if action in mandatory else 'INDEPENDENT_ACTION'
    manifest,entry,apiSpec=declarations(owner,endpoint)
    ev=[evidence(manifest)] + [evidence(p) for p in entry['evidence']] + [evidence(p,n) for p,n in FAMILIES[owner['path']]]
    # Additional specificity for UI definition edits that were separated from
    # permission editing in 505 and for the replacement role-save call chain.
    if owner['path']=='/system/menu': ev.extend([evidence(A+'pages/menu/Menu.vue','<MenuForm ref='),evidence(A+'pages/menu/Menu.vue','const submitData = { definition:')])
    if owner['path']=='/system/role': ev.extend([evidence(A+'pages/role/ResourceTransfer.vue','<NavigationGrantEditor'),evidence(A+'pages/role/NavigationGrantEditor.vue','import { getRoleNavigationGrants, writeRoleNavigationGrants')])
    ev=list({(x['path'],x['line']):x for x in ev}.values())
    use,status,reason=purpose(owner,endpoint,relation)
    notes=[]
    if endpoint['path']=='/scheduling/execution-log/{instanceId}/control' and endpoint['method']=='POST': notes.append('Payload-dependent execution pause/resume/terminate final checks remain independent of the HTTP directory entry (pause). Do not change source requirements or infer that pause authorizes the other payloads.')
    if edge['usage']=='OPTIONAL_GESTURE':
        assert endpoint['path'].endswith('/viewport') and relation=='INDEPENDENT_ACTION'
        notes.append('Managed optional viewport gesture: preserve usage, reference protection, independent policy and owner revision semantics; cannot be turned into a required display prerequisite.')
    if owner['path']=='/platform/dicts' and owner['key'] in ('dict-type-create','dict-type-delete','dict-item-create','dict-item-delete'): notes.append('Existing owner uses legacy dict:* requirement while HTTP scope maps platform:dict:*; preserve both, do not invent equivalence or broaden grants.')
    if status=='CONFIRMED' and use in ('REFERENCE_QUERY','AUXILIARY_READ','REFRESH'): assert endpoint['method'] in ('GET','HEAD')
    rows.append({'kind':'UI_ACTION','ownerId':owner['id'],'apiEndpointId':endpoint['id'],'usage':edge['usage'],'ownerScope':owner['scope'],'tenantId':owner['tenant'],'ownerIdentifier':owner['name'],'endpointIdentifier':endpoint['name'],'ownerDependencyRevision':owner['revision'],'pagePath':owner['path'],'actionKey':owner['key'],'ownerPresentationKind':owner['kind'],'method':endpoint['method'],'uri':endpoint['path'],'oldPurpose':'LEGACY','oldAuthorizationRelation':'INDEPENDENT_ACTION','oldBusinessAction':action,'oldFieldsEvidence':'505_AND_SNAPSHOT_REQUIRES_LIVE_DRIFT_PRECHECK','purpose':use,'authorizationRelation':relation,'action':action,'executionPoint':point,'mandatoryOwnerActions':sorted(mandatory),'ownerRequirements':REQ['UI_ACTION',owner['id']],'endpointRequirements':REQ['API',endpoint['id']],'classificationStatus':status,'sourceDeclaration':manifest,'sourceEvidence':ev,'reason':reason,'limitations':notes,'authorizationInvariant':'Classification does not mutate owner/API requirements, role grants, policies, fixed conditions or final object PEP. CURRENT is permitted only by the positive intersection of every owner alternative group.'})
assert len(rows)==863
summary={'edges':len(rows),'owners':len({x['ownerId'] for x in rows}),'classificationStatus':dict(collections.Counter(x['classificationStatus'] for x in rows)),'purpose':dict(collections.Counter(x['purpose'] for x in rows)),'authorizationRelation':dict(collections.Counter(x['authorizationRelation'] for x in rows)),'managedOptional':sum(x['usage']=='OPTIONAL_GESTURE' for x in rows),'declarations':dict(collections.Counter(x['sourceDeclaration'] for x in rows)),'scopeCounts':dict(collections.Counter(x['ownerScope'] for x in rows)),'currentWithNonMandatoryAction':sum(x['authorizationRelation']=='CURRENT_ACTION' and x['action'] not in x['mandatoryOwnerActions'] for x in rows),'staticEvidenceOnly':True,'liveMutationPerformed':False}
document={'schemaVersion':1,'baselinePath':str(BASE.relative_to(ROOT)),'baselineSha256':sha(BASE),'summary':summary,'rows':rows}
(OUT/'ui-action-classification.json').write_text(json.dumps(document,ensure_ascii=False,indent=2)+'\n')
(OUT/'ui-action-classification-summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2)+'\n')

def conjunction(parts):
    """Mirror NavigationRequirementGroups: keep AND/OR, denial and fixed facts."""
    combinations=[{}]
    for part in parts:
        if not part: continue
        groups=collections.defaultdict(list)
        for atom in part: groups[atom['group']].append(atom)
        next_rows=[]
        for prior in combinations:
            for _,atoms in sorted(groups.items()):
                combined=dict(prior)
                for atom in atoms:
                    identifier=atom['permission']; value=(bool(atom['negated']),atom.get('fixed'))
                    old=combined.get(identifier)
                    if old is not None and (old[0]!=value[0] or old[1] is not None and value[1] is not None and old[1]!=value[1]): break
                    if old is None or old[1] is None: combined[identifier]=value
                else:
                    if combined not in next_rows: next_rows.append(combined)
        assert len(next_rows)<=256
        combinations=next_rows
    return sorted([sorted((p,v[0],v[1]) for p,v in c.items()) for c in combinations],key=repr)

def closure(owner,mode):
    parts=[REQ['UI_ACTION',owner]]
    for row in rows:
        if row['ownerId']!=owner or row['usage']=='OPTIONAL_GESTURE': continue
        if mode=='archive' and row['classificationStatus']=='OBSOLETE_HTTP_DEPENDENCY': continue
        # Stable ID from the endpoint's mapped action and same-scope requirement
        # inventory, with strict ambiguity checks rather than code-prefix joins.
        actual=[p['id'] for p in S if p['type']=='permission' and p['action']==row['action'] and p['enabled']]
        # Snapshot permission rows omit tenant identity. Scope is recovered from
        # endpoint requirements if possible; otherwise all owner/API requirements
        # in this same scope establish the existing permission identity.
        required=[a['permission'] for a in row['endpointRequirements'] if PERMISSION[a['permission']]['action']==row['action']]
        if not required:
            scoped_owners={x['id'] for x in UI.values() if x['scope']==row['ownerScope'] and x['tenant']==row['tenantId']}
            scoped_apis={x['id'] for x in API.values() if x['scope']==row['ownerScope'] and x['tenant']==row['tenantId']}
            required=[a['permission'] for a in S if a['type']=='req' and ((a['kind']=='UI_ACTION' and a['owner'] in scoped_owners) or (a['kind']=='API' and a['owner'] in scoped_apis)) and PERMISSION[a['permission']]['action']==row['action']]
        required=set(required)
        assert len(required)==1,(row['ownerId'],row['apiEndpointId'],row['action'],required)
        permission=next(iter(required))
        if mode=='before' or row['authorizationRelation']=='INDEPENDENT_ACTION': parts.append([{'group':0,'permission':permission,'negated':False,'fixed':None}])
        parts.append(row['endpointRequirements'])
    return conjunction(parts)

proof=[]
for owner in sorted({x['ownerId'] for x in rows}):
    before,after,archived=(closure(owner,m) for m in ('before','classified','archive'))
    assert before==after,('Classification changes requirements',owner)
    canon=lambda x: hashlib.sha256(json.dumps(x,ensure_ascii=False,separators=(',',':')).encode()).hexdigest()
    proof.append({'ownerId':owner,'scope':UI[owner]['scope'],'tenantId':UI[owner]['tenant'],'classificationEquivalent':True,'beforeSha256':canon(before),'classifiedSha256':canon(after),'archiveEquivalent':after==archived,'archiveSha256':canon(archived),'beforeGroups':before if after!=archived else None,'archiveGroups':archived if after!=archived else None,'selectedByRoles':sorted({r['role'] for r in S if r['type']=='grant' and r['kind']=='UI_ACTION' and r['id']==owner})})
(OUT/'ui-action-requirements-equivalence.json').write_text(json.dumps({'schemaVersion':1,'source':'tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/navigation/NavigationRequirementGroups.java','classificationEquivalentOwners':len(proof),'archiveChangesOwners':[x['ownerId'] for x in proof if not x['archiveEquivalent']],'meaning':'Static exact DNF atoms (permission, negation, fixed condition). This does not assert final PBAC or existing users are authorized. Changes to display prerequisites caused by separately archiving obsolete edges are reported, not hidden as equivalence.','owners':proof},ensure_ascii=False,indent=2)+'\n')

obsolete=[]
role_backend='tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/'
for row in rows:
    if row['classificationStatus']!='OBSOLETE_HTTP_DEPENDENCY': continue
    menu=row['ownerId'] in (9440,9445)
    replacements=[x for x in rows if (menu and x['ownerId'] in (9444,9449) and x['ownerScope']==row['ownerScope'] and x['uri']==row['uri']) or (not menu and x['ownerId']==row['ownerId'] and 'navigation-grants' in x['uri'] and x['method']=='PUT')]
    assert len(replacements)==1
    replacement=replacements[0]
    proof_row=next(x for x in proof if x['ownerId']==row['ownerId'])
    removed=set(p[0] for group in proof_row['beforeGroups'] for p in group)-set(p[0] for group in proof_row['archiveGroups'] for p in group)
    if menu:
        anchors=[(A+'pages/menu/MenuForm.vue',"import { menuTreeAll, type MenuItem }"),(A+'pages/menu/Menu.vue','<MenuForm ref='),(A+'pages/menu/Menu.vue','const submitData = { definition:'),(A+'pages/menu/Menu.vue','<PageRelations ref='),(A+'pages/resource/PageRelations.vue','<ResourceBusinessPermissions'),(A+'pages/resource/ResourceBusinessPermissions.vue','<MenuRequirementsEditor'),(A+'pages/menu/MenuRequirementsEditor.vue','await getPermissionOptions')]
        chain='Create opens only MenuForm; MenuForm imports menuTreeAll and emits a definition-only submit. Icon/field helpers are local presentation. useMenuAuthorization/resourcePresentation only load navigation projection. MenuRequirementsEditor is mounted only through the separately opened requirements/relations drawers. Permission lookup belongs to the explicit requirements-change owner.'
    else:
        anchors=[(A+'pages/role/ResourceTransfer.vue','<NavigationGrantEditor'),(A+'pages/role/NavigationGrantEditor.vue','await writeRoleNavigationGrants'),(A+'pages/role/NavigationBusinessLinks.vue',"emit('stage'"),(A+'pages/role/GrantAuthorityLimitsEditor.vue',"emit('update:value'"),(A+'pages/role/PolicyConditionEditor.vue',"emit('update:modelValue'"),(A+'pages/role/GrantAuthorityLimitsEditor.vue','await getGrantCondition'),(A+'api/role.ts','return roleGrantWrite(() => request.put<NavigationGrantSnapshot>'),(role_backend+'RoleNavigationGrants.java','conditions.writeBatchInTransaction'),(role_backend+'JdbcGrantConditionCommands.java','Writable repeatable-read composition required'),(role_backend+'JdbcGrantConditionCommands.java','results.add(writeInternal'),(role_backend+'JdbcGrantConditionCommands.java','private View writeInternal')]
        chain='ResourceTransfer renders NavigationGrantEditor. Child editors only read attributes and emit local staged values; PolicyConditionNode is a recursive local condition editor. NavigationGrantEditor.save submits all staged businessConditions via writeRoleNavigationGrants. The old writeGrantConditions function remains used by the separate DataScope page, not this role-editor gesture. The composed backend command still calls writeBatchInTransaction and per-item writeInternal/current grant-condition PEP.'
    row['archiveConfirmed']=True
    row['archiveReason']=chain
    row['replacement']={k:replacement[k] for k in ('kind','ownerId','apiEndpointId','ownerScope','tenantId','method','uri','action')}
    row['archiveSourceEvidence']=[evidence(p,n) for p,n in anchors]
    row['projectionImpact']={'requirementAtomsRemoved':[{'permissionId':p,'action':PERMISSION[p]['action']} for p in sorted(removed)],'selectedByRoles':proof_row['selectedByRoles'],'currentSelectedRolesHaveRemovedAtoms':{str(r):all(any(x['type']=='rolePermission' and x['role']==r and x['permission']==p for x in S) for p in removed) for r in proof_row['selectedByRoles']},'equivalent':False,'finalBusinessAuthorizationChanged':False,'meaning':'Removes an obsolete HTTP presentation prerequisite only. Existing grants, owner/API requirements and actual command PEPs are unchanged. Does not claim the display predicate is unchanged.'}
    obsolete.append(row)
(OUT/'ui-action-obsolete-dependencies.json').write_text(json.dumps({'schemaVersion':1,'rows':obsolete,'archiveAuthorization':'Review evidence only; no database mutation performed by this script. Root task explicitly requested review for receipt-backed archival.'},ensure_ascii=False,indent=2)+'\n')
(OUT/'ui-action-classification.json').write_text(json.dumps(document,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(summary,ensure_ascii=False,indent=2))
