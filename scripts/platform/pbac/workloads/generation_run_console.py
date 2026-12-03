"""Explicit-stage local acceptance console. Import/construct performs no network writes.
No CLI execute mode: operator supplies authenticated formal Sessions and new approval.
Every mutation is journaled before send; unknown results are never replayed.
"""
import datetime as dt
import importlib.util
import json
from pathlib import Path
import uuid
from generation_run_plan import digest, instant, CLOSED

ROOT = Path(__file__).resolve().parents[4]
SPEC = importlib.util.spec_from_file_location('historical_formal_helpers', ROOT / 'docs/acceptance/workload-source-governance-20261116/finite-20261117/formal_console.py')
LEGACY = importlib.util.module_from_spec(SPEC); SPEC.loader.exec_module(LEGACY)
require = LEGACY.require

class GenerationRun:
    def __init__(self, directory, plan, approval, sessions, clock=None):
        require(approval.get('status') == 'APPROVED' and approval.get('reference') and approval['reference'] not in CLOSED, 'Fresh explicit permission required')
        require(approval.get('planSha256') == digest(plan), 'Exact reviewed plan required')
        require(plan.get('authority') == 'NONE' and plan.get('maxJobs') == 1 and plan.get('maxRows') == 2 and plan.get('productCode') == LEGACY.CODE, 'Exact limited run')
        require(dt.timedelta(0) < instant(plan['endsAt'])-instant(plan['startsAt']) <= dt.timedelta(minutes=30), 'Fixed total window')
        require(set(sessions) == {'admin','reviewer'}, 'Separate authenticated formal sessions required')
        self.directory = Path(directory); self.directory.mkdir(parents=True, exist_ok=True)
        self.path = self.directory/'journal.json'
        self.path.touch(mode=0o600, exist_ok=False)
        self.sessions = sessions; self.now = clock or (lambda: dt.datetime.now(dt.timezone.utc))
        self.state = {'plan':plan,'approval':approval,'startsAt':plan['startsAt'],'endsAt':plan['endsAt'],
                      'generationCommandId':str(uuid.uuid4()),'events':[],'attempts':{}}
        self.persist()

    @classmethod
    def resume(cls,directory,sessions,clock=None):
        self=cls.__new__(cls);self.directory=Path(directory);self.path=self.directory/'journal.json'
        self.state=json.loads(self.path.read_text())
        approval=self.state['approval'];reviewed=self.state['plan']
        require(approval.get('status') == 'APPROVED' and approval.get('reference') not in CLOSED and approval.get('planSha256') == digest(reviewed),'Original exact permission changed')
        require(self.state['startsAt'] == reviewed['startsAt'] and self.state['endsAt'] == reviewed['endsAt'],'Original total window changed')
        require(set(sessions) == {'admin','reviewer'},'Separate formal sessions required')
        self.sessions=sessions;self.now=clock or (lambda:dt.datetime.now(dt.timezone.utc))
        return self

    def persist(self):
        import os
        temporary = self.path.with_suffix('.pending')
        with temporary.open('w') as stream:
            os.chmod(temporary,0o600);json.dump(self.state,stream,sort_keys=True);stream.flush();os.fsync(stream.fileno())
        os.replace(temporary,self.path)

    def _write(self,key,path,body,method='POST',cleanup=False):
        require(not self.state.get('unresolved'),'Unknown result: read original result, never replay')
        now=self.now()
        require(instant(self.state['startsAt']) <= now, 'Original total window not started')
        if now >= instant(self.state['endsAt']):
            # Only a pure, exact-source revocation may outlive the execution window.
            # This is transport eligibility, never a replacement for current backend PEP.
            source=self.state.get('source',{})
            revision=self.state.get('sourceCleanupRevision')
            require(cleanup and key == 'admin' and method == 'POST'
                    and path == '/platform/workload-sources/revoke'
                    and isinstance(body,dict)
                    and set(body) == {'sourceId','generation','expectedRevision','reason'}
                    and source.get('principalId') == 'demo-generator'
                    and source.get('sourceId') and body['sourceId'] == source['sourceId']
                    and str(body['generation']) == str(source.get('generation'))
                    and revision is not None and str(revision).isascii()
                    and str(revision).isdigit() and int(revision)>0
                    and str(body['expectedRevision']) == str(revision)
                    and isinstance(body['reason'],str) and body['reason'].strip(),
                    'Expired window permits only exact source revocation with current authority')
            self._require_data_cleanup()
        fingerprint=digest({'actor':key,'path':path,'body':body,'method':method})
        require(fingerprint not in self.state['attempts'],'Request already attempted; read original result')
        request={'actor':key,'path':path,'body':body,'method':method,'sha256':fingerprint}
        self.state['attempts'][fingerprint]=request;self.state['unresolved']=request;self.persist()
        status,result=self.sessions[key].call(path,body,method)
        self.state['events'].append({**request,'status':status,'response':result});self.persist()
        # Even 2xx remains unknown until its concrete phase validates the receipt.
        return status,result

    def _confirmed(self, status, predicate):
        require(status == 200 and predicate, 'Result not proven; preserve UNKNOWN')
        self.state.pop('unresolved',None);self.persist()

    def import_execution_assignment(self, role, assignment, approval_request):
        require(not self.state.get('executionAssignment'),'One execution source only')
        require(role.get('builtin') is False and approval_request.get('status') == 'APPLIED','Formal dedicated role and applied independent approval required')
        require(str(assignment.get('principalId')) == '1481' and str(assignment.get('roleId')) == str(role.get('id')), 'Exact execution assignment')
        require(assignment.get('scopeType') == 'PLATFORM' and assignment.get('scopeId') is None and assignment.get('principalType') == 'USER' and assignment.get('status') == 'ACTIVE' and str(approval_request.get('roleId')) == str(role.get('id')) and approval_request.get('actionType') == 'GRANT','Exact active platform grant')
        require(str(approval_request.get('reviewedBy')) == '3289' and str(approval_request.get('targetUserId')) == '1481', 'Independent reviewer and executor')
        require(instant(approval_request['requestedEndTime']) <= instant(self.state['endsAt']), 'No assignment beyond total window')
        self.state.update(executionRole=role,executionAssignment=assignment,executionApproval=approval_request);self.persist()

    def reserve(self, first_date):
        require(self.state.get('executionAssignment') and not self.state.get('reservationRequest'),'Execution assignment required; one reservation only')
        dt.date.fromisoformat(first_date)
        body={'commandId':self.state['generationCommandId'],'input':{'firstDate':first_date,'days':1,'rowsPerDay':2,'productCode':LEGACY.CODE},
              'expiresAt':self.state['endsAt'],'expectedActorId':'1481','expectedScopeType':'PLATFORM','expectedScopeId':None}
        self.state['reservationRequest']=body;self.persist()
        status,result=self._write('admin','/demo/export-usage/reserve/generate',body)
        self._adopt_reservation(status,result);return status,result

    def _adopt_reservation(self,status,result):
        p=result.get('plan',{}) if isinstance(result,dict) else {}
        valid=p.get('commandId') == self.state['generationCommandId'] and p.get('productCode') == LEGACY.CODE and str(p.get('expectedRows')) == '2'
        try:
            uuid.UUID(p['jobId']);valid=valid and int(p['lastRowId'])-int(p['firstRowId']) == 1 and instant(result['expiresAt']) == instant(self.state['endsAt'])
        except (KeyError,ValueError,TypeError):valid=False
        require(status == 200 and valid and result.get('status') in ('RESERVED','EXPIRED','CANCELLED','SUBMITTED'), 'Exact owned reservation required; preserve unknown')
        self.state['reservation']=result;self.state['prepared']=p;self.persist()
        unresolved=self.state.get('unresolved',{}).get('path','')
        if unresolved.endswith('/reserve/generate'): self._confirmed(status,True)
        return result

    def read_reservation(self):
        status,result=self.sessions['admin'].call('/demo/export-usage/reserve/generate/'+self.state['generationCommandId'])
        self._adopt_reservation(status,result)
        if result.get('preparation') and self.state.get('unresolved',{}).get('path','').endswith('/prepare/generate'):
            self._adopt_preparation(status,result['preparation'])
        # SUBMITTED alone does not prove commit receipt; never replay commit.
        return status,result

    def import_governance_and_source(self, provision_receipt, source, verified_manifest):
        require(self.state.get('reservation') and not self.state.get('source'),'Fix reservation first; one source only')
        require(provision_receipt.get('kind') == 'HUMAN_WORKLOAD_GOVERNANCE_V1' and provision_receipt.get('commandId') and provision_receipt.get('inputSha256'),'Immutable offline provision receipt required')
        require(verified_manifest.get('runPlanSha256') == digest(self.state['plan']) and verified_manifest.get('reservationPlanSha256') == digest(self.state['prepared']),'Independent evidence must bind this exact run and reservation')
        approved=verified_manifest.get('governancePlan',{})
        require(approved.get('commandId') == provision_receipt['commandId'] and approved.get('inputSha256') == provision_receipt['inputSha256'],'Explicit reviewed governance plan binding required')
        entries=provision_receipt.get('entries',[])
        require(len(entries) == 2 and {str(e['subjectId']) for e in entries} == {'1481','3289'} and len({str(e['roleId']) for e in entries}) == 2 and len({str(e['assignmentId']) for e in entries}) == 2,'Exact independent governance subjects and fresh sources')
        require(digest(entries) == approved.get('receiptEntriesSha256'),'Independently verified immutable entry manifest required')
        require(digest(source) == verified_manifest.get('serviceSourceSha256'),'Exact independently reviewed service source receipt required')
        require(source.get('principalId') == 'demo-generator' and source.get('sourceId') and source.get('generation'),'Exact formal source required')
        require(instant(source['endsAt']) <= instant(self.state['endsAt']),'Source cannot extend total window')
        # This is evidence import, NOT an authorization proof. Current backend PEP remains mandatory.
        self.state.update(governanceReceipt=provision_receipt,source=source,verifiedManifest=verified_manifest);self.persist()

    def first_prepare(self):
        require(self.state.get('source') and not self.state.get('prepareRequest'),'Source and first preparation required')
        require(self.state['reservation']['status'] == 'RESERVED' and self.now() < instant(self.state['reservation']['expiresAt']),'Original plan expired')
        body={k:v for k,v in self.state['reservationRequest'].items() if k != 'expiresAt'}
        self.state['prepareRequest']=body;self.persist()
        status,result=self._write('admin','/demo/export-usage/prepare/generate',body)
        self._adopt_preparation(status,result);return status,result

    def _adopt_preparation(self,status,result):
        require(status == 200 and isinstance(result,dict) and result.get('commandId') == self.state['generationCommandId'] and result.get('generationPlan') == self.state['prepared'] and result.get('verb') == 'generate' and self.now() < instant(result['expiresAt']) <= instant(self.state['endsAt']),'Exact original preparation required; retain UNKNOWN')
        self.state['prepareResponse']=result;self.persist()
        self._confirmed(status,True)

    def commit(self):
        p=self.state['prepareResponse'];require(self.now() < instant(p['expiresAt']),'Original preview expired; no replacement')
        status,result=self._write('admin','/demo/export-usage/commit/generate',{'commandId':p['commandId'],'previewId':p['previewId']})
        receipt=result.get('generation',{}) if isinstance(result,dict) else {}
        self._confirmed(200 if status == 202 else status,receipt.get('jobId') == self.state['prepared']['jobId'] and str(receipt.get('expectedRows')) == str(self.state['prepared']['expectedRows']) and result.get('mutation') is None)
        self.state['generationCommitResult']={'status':status,'response':result};self.persist();return status,result

    def read(self,key,path):
        require(path.startswith('/platform/workload-sources/'),'Scoped governance reads only')
        return self.sessions[key].call(path)

    # Reuse exact row-range/product/revision and sourceId/generation checks, not old grant setup.
    generation_status=LEGACY.Console.generation_status
    read_generated_row=LEGACY.Console.read_generated_row
    prepare_row_delete=LEGACY.Console.prepare_row_delete
    commit_row_delete=LEGACY.Console.commit_row_delete
    revoke_source=LEGACY.Console.revoke_source

    def prepare_row_delete(self,row_id):
        status,result=LEGACY.Console.prepare_row_delete(self,row_id)
        self._confirmed(status,True) # legacy method validated exact preview before returning
        return status,result

    def commit_row_delete(self,row_id):
        status,result=LEGACY.Console.commit_row_delete(self,row_id)
        self._confirmed(status,True) # legacy method validated exact affected IDs/revision
        return status,result

    def revoke_source(self):
        self._require_data_cleanup()
        # Preserve unknown until a subsequent exact source read proves revocation.
        return LEGACY.Console.revoke_source(self)

    def _require_data_cleanup(self):
        terminal=self.state.get('generationStatus',{}).get('status')
        if terminal in ('FAILED','EXPIRED'):
            require(self.state.get('failedCleanupObservation',{}).get('verified') is True,'Formal private row zero proof required before revoke')
        else:
            require(terminal == 'PUBLISHED','Resolve execution before revocation')
            p=self.state['prepared']
            for row in range(int(p['firstRowId']),int(p['lastRowId'])+1):
                require(self.state.get('deleteAttempts',{}).get(str(row),{}).get('commitResult',{}).get('status') == 200,'Clean exact rows before service revoke')

    def recover_commit(self):
        pending=self.state.get('unresolved',{})
        require(pending.get('path') == '/demo/export-usage/commit/generate','Only original commit recovery')
        status,reservation=self.read_reservation()
        require(status == 200 and reservation['status'] == 'SUBMITTED','Submission not proven; retain UNKNOWN')
        status,receipt=self.generation_status()
        require(status == 200 and str(receipt.get('expectedRows')) == str(self.state['prepared']['expectedRows']),'Exact original generation required')
        self.state['generationCommitResult']={'status':202,'response':{'generation':receipt,'mutation':None},'recoveredBy':'OWNED_RESERVATION_AND_GENERATION_GET'}
        self._confirmed(200,True)
        return status,receipt

    def read_source_revocation(self):
        source=self.state['source']
        status,result=self.sessions['admin'].call('/platform/workload-sources/workloads?targetScopeType=PLATFORM')
        require(status == 200,'Cannot prove revocation without authorized catalogue read')
        matches=[item for item in result['items'] if item['principalId'] == 'demo-generator']
        require(len(matches) == 1,'Exact workload required')
        current=matches[0].get('currentSource')
        # A different head does not establish that this original source was revoked.
        require(current and current['sourceId'] == source['sourceId'] and str(current['generation']) == str(source['generation']) and current['status'] == 'REVOKED','Exact source revocation not proven; retain UNKNOWN')
        self.state['sourceRevocationRead']=current
        if self.state.get('unresolved',{}).get('path') == '/platform/workload-sources/revoke': self._confirmed(200,True)
        self.persist();return status,current

    def observe_failed_cleanup(self):
        status,generation=self.generation_status()
        require(status == 200 and generation['status'] in ('FAILED','EXPIRED'),'Wait for formal technical terminal state; never force it')
        remaining=generation.get('privateRowsRemaining')
        valid=(isinstance(remaining,int) and not isinstance(remaining,bool) and remaining >= 0) or (isinstance(remaining,str) and remaining.isascii() and remaining.isdigit() and str(int(remaining)) == remaining)
        valid=valid and int(remaining) <= int(self.state['prepared']['expectedRows'])
        self.state['failedCleanupObservation']={'generation':generation,'verified':valid and int(remaining) == 0,'privateRowsRemaining':remaining}
        self.persist()
        require(valid and int(remaining) == 0,'Formal technical cleanup not proven zero; retain sources and evidence')
        return self.state['failedCleanupObservation']
