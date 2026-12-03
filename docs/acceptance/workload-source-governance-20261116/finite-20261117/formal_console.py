"""New approved one-job governance run. Import has no HTTP or database side effects.
Use from an operator REPL; credentials are supplied in memory, never journaled.
No arbitrary request method, SQL, existing-role writes, or account changes.
"""
import datetime as dt
import importlib.util
import hashlib
import json
from pathlib import Path
import uuid

HERE=Path(__file__).resolve().parent
HELPER=HERE.parents[1]/'authorization-product-review-20261105/http_session.py'
spec=importlib.util.spec_from_file_location('normal_session',HELPER)
module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
ACTORS={'admin':'1481','reviewer':'3289'}
PREFIX='platform:workload-source:'
CODE='RV20261031DEMOAUTH'

def require(value,message):
    if not value: raise ValueError(message)
def eq(name,value,namespace='RESOURCE'):
    return {'kind':'equal','attribute':{'namespace':namespace,'name':name},'expected':{'kind':'text','value':str(value)}}
def eq_integer(name,value):
    return {'kind':'equal','attribute':{'namespace':'RESOURCE','name':name},'expected':{'kind':'integer','value':str(value)}}
def allof(*conditions): return {'kind':'all','conditions':list(conditions)}

class Console:
    def __init__(self,directory=HERE,clock=None,session_factory=None):
        self.directory=Path(directory);require(not (self.directory/'journal.json').exists(),'Existing run requires explicit read-only recovery; do not overwrite or start again');self.now=clock or (lambda:dt.datetime.now(dt.timezone.utc))
        self.factory=session_factory or module.Session;self.sessions={}
        self.state={'roles':{},'requests':{},'assignments':{},'events':[],'started':False,'run':uuid.uuid4().hex[:12]}
    @staticmethod
    def approved_scope():
        return {'actors':ACTORS,'scopeType':'PLATFORM','principalId':'demo-generator','productCode':CODE,'maxMinutes':30,'maxJobs':1,'maxRows':2,'newRoles':2,'originalGenerate':True,'serviceActions':['platform:demo:usage:generate','platform:demo:usage:create','platform:demo:generation:fail','platform:demo:generation:expire','platform:demo:generation:cleanup'],'cleanup':True,'existingRolesUnchanged':True,'accountsUnchanged':True,'oldSourcesRemainClosed':True,'planOrigin':'FORMAL_PREPARE_RESPONSE'}
    @classmethod
    def new_approved_run(cls,directory,approval_file,clock=None,session_factory=None):
        directory=Path(directory);require(directory.resolve()!=HERE.resolve(),'New run requires a separate evidence directory')
        approval=json.loads(Path(approval_file).read_text())
        require(approval.get('status')=='APPROVED' and isinstance(approval.get('userApprovalReference'),str) and approval['userApprovalReference'].strip(),'Explicit new user approval required')
        require(approval.get('scope')==cls.approved_scope(),'Exact limited scope required; no inferred or extra authority')
        run_id=approval.get('runId');uuid.UUID(run_id)
        require(approval['userApprovalReference'] not in {'call_29585d25c23345d6b7d28c580dd0a0dc','call_47e5372e930147ddb913c584cd6f8148','call_d663f4db74a043aeaffe5b81255989d1'},'Closed historical approval cannot be reused')
        instance=cls(directory,clock,session_factory)
        instance.state.update(run=uuid.UUID(run_id).hex[:12],approvedRunId=run_id,newApproval=approval,approvalSha256=hashlib.sha256(json.dumps(approval,sort_keys=True).encode()).hexdigest(),generationBootstrap=True)
        instance.persist();return instance
    @classmethod
    def resume_approved_run(cls,directory,clock=None,session_factory=None):
        directory=Path(directory);state=json.loads((directory/'journal.json').read_text());approval=state.get('newApproval',{})
        require(approval.get('status')=='APPROVED' and approval.get('scope')==cls.approved_scope() and approval.get('runId')==state.get('approvedRunId'),'Exact approved run required')
        require(hashlib.sha256(json.dumps(approval,sort_keys=True).encode()).hexdigest()==state.get('approvalSha256'),'Original approval evidence changed')
        if state.get('started'):require(dt.datetime.fromisoformat(state['endsAt'])-dt.datetime.fromisoformat(state['startsAt'])==dt.timedelta(minutes=30),'Original deadline required')
        instance=cls.__new__(cls);instance.directory=directory;instance.now=clock or (lambda:dt.datetime.now(dt.timezone.utc));instance.factory=session_factory or module.Session;instance.sessions={};instance.state=state;return instance
    @classmethod
    def resume_generation_approval(cls,directory=HERE,approval_id=None,clock=None,session_factory=None):
        require(approval_id=='call_29585d25c23345d6b7d28c580dd0a0dc','Explicit supplemental permission required')
        directory=Path(directory);state=json.loads((directory/'journal.json').read_text())
        require(state.get('roles')=={'admin':'4254','reviewer':'4255'},'Only existing empty roles4254/4255')
        require(not state.get('started') and not state.get('assignments') and not state.get('requests') and not state.get('unresolved'),'Do not renew or adopt an active run')
        self=cls.__new__(cls);self.directory=directory;self.now=clock or (lambda:dt.datetime.now(dt.timezone.utc));self.factory=session_factory or module.Session;self.sessions={};self.state=state
        self.state['supplementalApproval']=approval_id;self.state['generationBootstrap']=True;self.persist();return self
    @classmethod
    def resume_exact_started(cls,directory=HERE,clock=None,session_factory=None):
        directory=Path(directory);state=json.loads((directory/'journal.json').read_text())
        require(state.get('roles')=={'admin':'4254','reviewer':'4255'} and state.get('started') and state.get('supplementalApproval')=='call_29585d25c23345d6b7d28c580dd0a0dc','Exact approved started journal required')
        require(state.get('startsAt') and state.get('endsAt') and state.get('generationCommandId'),'Original window/command required')
        require(dt.datetime.fromisoformat(state['endsAt'])-dt.datetime.fromisoformat(state['startsAt'])==dt.timedelta(minutes=30),'Original fixed window required')
        self=cls.__new__(cls);self.directory=directory;self.now=clock or (lambda:dt.datetime.now(dt.timezone.utc));self.factory=session_factory or module.Session;self.sessions={};self.state=state
        return self
    def allow_corrected_prepare(self,proof_file):
        proof=json.loads(Path(proof_file).read_text())
        require(self.state.get('prepareAttempted') and not self.state.get('prepareResponse') and not self.state.get('prepared'),'No successful preparation may be retried')
        require(proof.get('commandId')==self.state['generationCommandId'] and proof.get('preparedRows')==0 and proof.get('generationRows')==0 and proof.get('origin')=='READ_ONLY_DATABASE','Exact zero-row database evidence required')
        events=[e for e in self.state['events'] if e.get('path')=='/demo/export-usage/prepare/generate']
        require(events and events[-1]['status']==400 and not self.state.get('correctedPrepareAllowed'),'Only one DTO correction after confirmed400')
        self.state['correctedPrepareAllowed']=True;self.state['prepareAttempted']=False;self.state['correctionEvidence']=proof;self.persist()
    def assignment_path_report(self):
        # This console only supports the two explicitly approved actors. Structural eligibility
        # is a necessary check, never a substitute for current approval authorization.
        routes=[]
        for key,target in ACTORS.items():
            candidates=[actor for actor in ACTORS.values() if actor not in {ACTORS['admin'],target}]
            routes.append({'targetKey':key,'targetId':target,'requestedBy':ACTORS['admin'],'structuralCandidates':candidates,'status':'AUTHORIZATION_NOT_PROVEN' if candidates else 'NO_INDEPENDENT_ACTOR'})
        return {'routes':routes,'structurallyPossible':all(r['structuralCandidates'] for r in routes),'authorizationProven':False}
    def begin_generation(self,permission_id):
        report=self.assignment_path_report()
        require(report['structurallyPossible'],'Two-actor role-assignment route cannot initialize its own reviewer; use reviewed governance initialization before timing')
        require(self.state.get('generationBootstrap') and not self.state['started'],'Explicit supplement, one window only')
        require(set(self.state['roles'])==set(ACTORS) and len(set(self.state['roles'].values()))==2,'Two distinct new roles required')
        if self.state.get('approvedRunId'):
            approval=self.state.get('newApproval',{});require(approval.get('status')=='APPROVED' and approval.get('scope')==self.approved_scope(),'Explicit exact approval required')
            created={str(e.get('response',{}).get('id')) for e in self.state['events'] if e.get('path')=='/sys/roles' and e.get('status')==201}
            require(set(self.state['roles'].values())<=created,'Only roles formally created in this run')
        require(set(self.sessions)==set(ACTORS) and hasattr(self,'permissions'),'Independent sessions and formal preflight required')
        status,options=self.read('admin','/sys/permissions/options?keyword=platform:demo:usage:generate&limit=20')
        require(status==200 and any(str(r['id'])==str(permission_id) and r['permissionCode']=='platform:demo:usage:generate' for r in options),'Exact current generate permission required')
        for key,role in self.state['roles'].items():
            status,snap=self.read('admin','/sys/roles/'+role+'/navigation-grants');require(status==200 and not snap['selectedKeys'] and not snap['businessPermissionIds'],'Both adopted roles must still be empty')
        now=self.now().replace(microsecond=0);self.state.update(started=True,startsAt=now.isoformat(),endsAt=(now+dt.timedelta(minutes=30)).isoformat(),cleanupDeadline=(now+dt.timedelta(minutes=30)).isoformat(),cleanupStart=(now+dt.timedelta(minutes=25)).isoformat(),generatePermissionId=str(permission_id),generationCommandId=str(uuid.uuid4()))
        self.persist() # fixed before the first authorization write; failed saves do not restart it
        condition=allof(eq('id','1481','SUBJECT'),eq('productCode',CODE),{'kind':'compare','attribute':{'namespace':'RESOURCE','name':'selectedCount'},'operator':'LTE','expected':{'kind':'integer','value':'2'}})
        body={'commandId':str(uuid.uuid4()),'additions':[{'permissionId':str(permission_id),'expectedRevision':'ABSENT','conditionDocument':json.dumps(condition)}],'removePermissionIds':[]}
        status,result=self._write('admin','/sys/roles/'+self.state['roles']['admin']+'/permission-grants',body,'PUT')
        if status==200:self.state['generationGrantSaved']=True;self.persist()
        return status,result
    def prepare_generation(self,first_date,days=1,rows_per_day=2):
        require(self.state.get('generationGrantSaved') and not self.state.get('prepareAttempted'),'Exactly one new generation preparation')
        require(isinstance(days,int) and isinstance(rows_per_day,int) and 1<=days*rows_per_day<=2 and days>0 and rows_per_day>0,'At most two rows')
        require(self.state.get('approvalResults',{}).get('admin:GRANT',{}).get('status')=='APPLIED','Original admin generation assignment must be approved first')
        dt.date.fromisoformat(first_date)
        body={'commandId':self.state['generationCommandId'],'input':{'firstDate':first_date,'days':days,'rowsPerDay':rows_per_day,'productCode':CODE},'expectedActorId':'1481','expectedScopeType':'PLATFORM','expectedScopeId':None}
        self.state['prepareAttempted']=True;self.state['prepareRequest']=body;self.persist()
        status,result=self._write('admin','/demo/export-usage/prepare/generate',body)
        if status==200:self.state['prepareResponse']=result;self.persist()
        return status,result
    def commit_generation(self):
        prepared=self.state.get('prepared');response=self.state.get('prepareResponse')
        require(prepared and response and self.state.get('source'),'Prepared exact job and approved service source required')
        require(not self.state.get('generationCommitAttempted'),'One explicit commit attempt; reconcile any result before further action')
        require(prepared['commandId']==response['commandId']==self.state['generationCommandId'] and prepared['previewId']==response['previewId'],'Exact original preview and command')
        require(self.now()<dt.datetime.fromisoformat(response['expiresAt']),'Original preparation expired; no replacement task')
        proposal=self.state.get('proposal',{});require(proposal.get('startsAt') and self.now()>=dt.datetime.fromisoformat(proposal['startsAt']),'Approved source has not started')
        require(self.state['source']['sourceId']==proposal['sourceId'],'Exact approved source')
        self.state['generationCommitAttempted']=True;self.persist()
        status,result=self._write('admin','/demo/export-usage/commit/generate',{'previewId':response['previewId'],'commandId':response['commandId']})
        self.state['generationCommitResult']={'status':status,'response':result};self.persist()
        if 200<=status<300:
            receipt=result.get('generation') if isinstance(result,dict) else None
            valid=isinstance(receipt,dict) and result.get('mutation') is None
            try:
                expected=int(prepared['lastRowId'])-int(prepared['firstRowId'])+1
                valid=valid and receipt.get('jobId')==prepared['jobId'] and receipt.get('status') in ('PENDING','RUNNING','PUBLISHED')
                revision=receipt.get('revision')
                valid=valid and isinstance(revision,str) and revision.isascii() and revision.isdigit() and str(int(revision))==revision and int(revision)>0
                valid=valid and type(receipt.get('expectedRows')) is int and receipt['expectedRows']==expected
                valid=valid and type(receipt.get('stagedRows')) is int and 0<=receipt['stagedRows']<=expected
                until=dt.datetime.fromisoformat(receipt['authorityUntil'])
                valid=valid and until.tzinfo is not None and until<=dt.datetime.fromisoformat(self.state['endsAt'])
            except (KeyError,ValueError,TypeError,AttributeError):valid=False
            if not valid:
                self.state['unresolved']={'actor':'admin','path':'/demo/export-usage/commit/generate','reason':'Malformed successful generation receipt'};self.persist()
            require(valid,'Exact complete generation receipt required; reconcile without replay')
        return status,result
    def generation_status(self):
        prepared=self.state.get('prepared');require(prepared and 'admin' in self.sessions,'Exact prepared job and session required')
        status,result=self.sessions['admin'].call('/demo/export-usage/generate/'+prepared['jobId'])
        self.state.pop('generationStatus',None)
        if status==200:
            require(result.get('jobId')==prepared['jobId'] and str(result.get('expectedRows'))==str(prepared['expectedRows']),'Exact generation status')
            require(result.get('status') in ('PENDING','RUNNING','PUBLISHED','FAILED','EXPIRED') and str(result.get('revision','')).isdigit() and int(result['revision'])>0,'Canonical generation lifecycle')
            count=int(result['expectedRows']);staged=result.get('stagedRows');require(not isinstance(staged,bool) and str(staged).isdigit() and 0<=int(staged)<=count and (result['status']!='PUBLISHED' or int(staged)==count),'Consistent published row count')
            self.state['generationStatus']=result
        self.state.setdefault('generationReads',[]).append({'at':self.now().isoformat(),'status':status,'response':result});self.persist();return status,result
    def read_generated_row(self,row_id):
        row_id=str(row_id);p=self.state.get('prepared');require(p and row_id.isascii() and row_id.isdigit() and str(int(row_id))==row_id and int(p['firstRowId'])<=int(row_id)<=int(p['lastRowId']),'Only original prepared rows')
        status,row=self.sessions['admin'].call('/demo/export-usage/'+row_id)
        if status==200:
            require(row.get('id')==row_id and row.get('definition',{}).get('productCode')==CODE and isinstance(row.get('revision'),str) and row['revision'].isascii() and row['revision'].isdigit() and str(int(row['revision']))==row['revision'] and int(row['revision'])>0,'Exact current row and product')
            self.state.setdefault('generatedRows',{})[row_id]=row
        self.state.setdefault('rowReads',[]).append({'id':row_id,'status':status,'response':row});self.persist();return status,row
    def prepare_row_delete(self,row_id):
        row_id=str(row_id);require(self.state.get('generationStatus',{}).get('status')=='PUBLISHED','Ordinary deletion requires published generation')
        require(row_id not in self.state.get('deleteAttempts',{}),'No automatic delete preparation retry')
        status,row=self.read_generated_row(row_id);require(status==200,'Current actual row revision required')
        command=str(uuid.uuid4());body={'commandId':command,'input':{'targets':[{'id':row_id,'revision':row['revision']}]},'expectedActorId':'1481','expectedScopeType':'PLATFORM','expectedScopeId':None}
        self.state.setdefault('deleteAttempts',{})[row_id]={'request':body};self.persist()
        status,result=self._write('admin','/demo/export-usage/prepare/delete',body,cleanup=True)
        self.state['deleteAttempts'][row_id]['prepareResult']={'status':status,'response':result};self.persist()
        if status==200:
            valid=isinstance(result,dict) and result.get('commandId')==command and result.get('verb')=='delete'
            try:
                valid=valid and str(uuid.UUID(result['previewId']))==result['previewId'] and self.now()<dt.datetime.fromisoformat(result['expiresAt'])
                valid=valid and all(isinstance(result.get(k),str) and len(result[k])==64 and all(c in '0123456789abcdef' for c in result[k]) for k in ('inputHash','sourceHash'))
                valid=valid and isinstance(result.get('releaseEpoch'),str) and result['releaseEpoch'].isdigit() and str(int(result['releaseEpoch']))==result['releaseEpoch'] and int(result['releaseEpoch'])>0
            except (KeyError,ValueError,TypeError):valid=False
            if not valid:
                self.state['unresolved']={'actor':'admin','path':'/demo/export-usage/prepare/delete','reason':'Malformed successful preparation'};self.persist()
            require(valid,'Exact complete delete preview required')
        return status,result
    def commit_row_delete(self,row_id):
        item=self.state.get('deleteAttempts',{}).get(str(row_id),{});response=item.get('prepareResult',{})
        require(response.get('status')==200 and not item.get('commitAttempted'),'One explicit delete commit')
        preview=response['response'];require(self.now()<dt.datetime.fromisoformat(preview['expiresAt']),'Original delete preview expired')
        body={'commandId':item['request']['commandId'],'previewId':preview['previewId']};require(preview['commandId']==body['commandId'] and preview['verb']=='delete','Exact original delete preview')
        item['commitAttempted']=True;self.persist();status,result=self._write('admin','/demo/export-usage/commit/delete',body,cleanup=True)
        item['commitResult']={'status':status,'response':result};self.persist()
        if status==200:
            receipt=result.get('mutation') if isinstance(result,dict) else None
            valid=isinstance(receipt,dict) and result.get('generation') is None and receipt.get('commandId')==body['commandId'] and receipt.get('affectedIds')==[str(row_id)] and receipt.get('resultRevision')==str(int(item['request']['input']['targets'][0]['revision'])+1)
            if not valid:
                self.state['unresolved']={'actor':'admin','path':'/demo/export-usage/commit/delete','reason':'Malformed successful deletion receipt'};self.persist()
            require(valid,'Exact deletion receipt required; outcome unresolved')
        return status,result
    def bind_formal_generation_plan(self):
        """Bind only the original successful HTTP response; never accepts caller-supplied plan values."""
        require(self.state.get('generationBootstrap') and self.state.get('started') and 'prepared' not in self.state,'One prepared job; no deadline reset')
        response=self.state.get('prepareResponse',{});request=self.state.get('prepareRequest',{});plan=response.get('generationPlan')
        require(isinstance(plan,dict) and response.get('verb')=='generate','Formal generation summary required')
        command=self.state.get('generationCommandId')
        require(command and command==request.get('commandId')==response.get('commandId')==plan.get('commandId'),'Exact original command')
        original=request.get('input',{});count=original.get('days',0)*original.get('rowsPerDay',0)
        require(original.get('productCode')==plan.get('productCode')==CODE and 1<=count<=2 and not isinstance(plan.get('expectedRows'),bool) and str(plan.get('expectedRows'))==str(count),'Exact product and requested count')
        first=int(plan['firstRowId']);last=int(plan['lastRowId'])
        require(first>0 and str(first)==plan['firstRowId'] and str(last)==plan['lastRowId'] and last-first+1==count,'Exact canonical reserved rows')
        for digest in (response.get('inputHash'),response.get('sourceHash'),plan.get('inputHash'),plan.get('definitionHash')):
            require(isinstance(digest,str) and len(digest)==64 and all(c in '0123456789abcdef' for c in digest),'Exact formal digest')
        uuid.UUID(command);uuid.UUID(response['previewId']);uuid.UUID(plan['jobId'])
        require(self.now()<dt.datetime.fromisoformat(response['expiresAt']) and self.now()<dt.datetime.fromisoformat(self.state['endsAt']),'Original prepare/window expired')
        prepared=dict(plan,previewId=response['previewId'],expiresAt=response['expiresAt'],origin='FORMAL_PREPARE_RESPONSE',publicInputHash=response['inputHash'],sourceHash=response['sourceHash'],releaseEpoch=response['releaseEpoch'])
        self.state['prepared']=prepared;self.persist();return prepared
    def bind_prepared_generation(self,prepared):
        require(self.state.get('generationBootstrap') and self.state['started'] and 'prepared' not in self.state,'No deadline reset or second prepared job')
        response=self.state.get('prepareResponse');require(response and prepared['commandId']==response['commandId']==self.state['generationCommandId'] and prepared['previewId']==response['previewId'] and prepared['expiresAt']==response['expiresAt'],'Exact successful original preparation required')
        require(not self.state.get('approvedRunId'),'New runs bind only formal HTTP generationPlan')
        require(prepared['origin']=='READ_ONLY_DATABASE_OF_FORMAL_PREPARE' and prepared['productCode']==CODE and 1<=int(prepared['lastRowId'])-int(prepared['firstRowId'])+1<=2,'Exact DB-linked job and reserved rows')
        uuid.UUID(prepared['jobId']);require(len(prepared['inputHash'])==64 and self.now()<dt.datetime.fromisoformat(prepared['expiresAt']),'Original prepared definition still live')
        self.state['prepared']=dict(prepared);self.persist();return {'endsAt':self.state['endsAt'],'jobId':prepared['jobId']}
    def persist(self):
        self.directory.mkdir(parents=True,exist_ok=True)
        p=self.directory/'journal.json';t=p.with_suffix('.tmp')
        t.write_text(json.dumps(self.state,ensure_ascii=False,indent=2));t.replace(p)
    def login(self,key,username,password):
        require(key in ACTORS,'Only approved actors');session=self.factory(username,password)
        require(str(session.actor.get('userId',session.actor.get('id')))==ACTORS[key],'Wrong authenticated actor')
        require(session.actor.get('activeScopeType')=='PLATFORM' and session.actor.get('activeScopeId') is None,'PLATFORM required')
        self.sessions[key]=session;return {'actor':key,'id':ACTORS[key]}
    def read(self,key,path):
        require(key in self.sessions and path.startswith(('/sys/roles','/sys/permissions','/platform/role-assignment-requests','/platform/workload-sources')) and not '?' in path.split('/')[0],'Read outside governance')
        return self.sessions[key].call(path)
    def definition(self,key,enabled=True):
        require(key in ACTORS,'Only two dedicated roles')
        return {'name':'工作负载有限验收 '+key+' '+self.state['run'],'code':'RV_WORKLOAD_'+key.upper()+'_'+self.state['run'].upper(),'description':'One prepared job; no legacy reactivation','builtin':False,'enabled':enabled,'riskLevel':'LOW','approvalMode':'ONE_STEP'}
    def _write(self,key,path,body,method='POST',cleanup=False):
        require(key in self.sessions and not self.state.get('unresolved'),'Authenticate and reconcile any unresolved write first')
        if self.state['started']:
            if cleanup:self._guard_cleanup(key,path,body,method)
            else:require(self.now()<dt.datetime.fromisoformat(self.state['endsAt']),'Fixed write deadline passed')
        else: require(path=='/sys/roles' and method=='POST','Before timing only two empty roles can be created')
        self.state['unresolved']={'actor':key,'path':path,'method':method};self.persist()
        status,result=self.sessions[key].call(path,body,method)
        self.state['events'].append({'at':self.now().isoformat(),'actor':key,'path':path,'method':method,'status':status,'response':result})
        # Unknown transport outcome leaves unresolved guard set. A received response is journaled.
        if status<500:self.state.pop('unresolved')
        self.persist();return status,result
    def _guard_cleanup(self,key,path,body,method):
        # Cleanup remains possible after expiry, but it cannot create/extend any source.
        require(isinstance(body,dict),'Exact cleanup body required')
        require('requestedEndTime' not in body and 'endsAt' not in body and 'startsAt' not in body,'Cleanup must not renew authority')
        if path in ('/demo/export-usage/prepare/delete','/demo/export-usage/commit/delete'):
            require(key=='admin' and method=='POST','Only exact own-row delete cleanup')
            matches=[]
            for row_id,item in self.state.get('deleteAttempts',{}).items():
                p=self.state.get('prepared',{});require(int(p['firstRowId'])<=int(row_id)<=int(p['lastRowId']),'Original generated row range only')
                if path.endswith('/prepare/delete'):matches.append(body==item['request'])
                else:
                    preview=item.get('prepareResult',{}).get('response',{});matches.append(body=={'commandId':item['request']['commandId'],'previewId':preview.get('previewId')} and preview.get('verb')=='delete')
            require(sum(matches)==1,'Only one recorded exact delete command');return
        if path in ('/platform/role-assignment-requests','/platform/role-assignment-requests/precheck'):
            require(key=='admin' and method=='POST' and body.get('actionType')=='REVOKE','Only independent exact revocation requests')
            matches=[k for k,v in self.state['roles'].items() if body.get('roleIds')==[int(v)] and body.get('targetUserId')==int(ACTORS[k])]
            require(len(matches)==1 and body.get('assignmentTargets')==[self.state['assignments'].get(matches[0])],'Only this run original assignment')
            return
        if path.startswith('/platform/role-assignment-requests/') and path.endswith('/approve'):
            require(key=='reviewer' and method=='POST' and set(body)<= {'comment','activationReviewDigest'},'Independent revocation approval only')
            require(any(tag.endswith(':REVOKE') and path=='/platform/role-assignment-requests/'+str(r['id'])+'/approve' for tag,r in self.state['requests'].items()),'Only this run recorded revocation request')
            return
        if path=='/platform/workload-sources/revoke':
            source=self.state.get('source',{})
            require(key=='admin' and method=='POST' and set(body)=={'sourceId','generation','expectedRevision','reason'} and source and body['sourceId']==source['sourceId'] and body['generation']==source['generation'] and body['expectedRevision']==self.state.get('sourceCleanupRevision'),'Exact new service source only')
            return
        for rolekey,role in self.state['roles'].items():
            base='/sys/roles/'+role
            if path==base:
                require(key=='admin' and method=='PUT' and body==self.definition(rolekey,False),'Only disable new role without definition changes');return
            if path==base+'/permission-grants':
                verbs=('read','propose','revoke') if rolekey=='admin' else ('read','approve')
                expected={self.permissions[v] for v in verbs}
                if rolekey=='admin' and self.state.get('generatePermissionId'):expected.add(self.state['generatePermissionId'])
                require(key=='admin' and method=='PUT' and set(body)=={'commandId','additions','removePermissionIds'} and body['additions']==[] and set(body['removePermissionIds'])==expected,'Only remove exact approved new role permissions');return
            if path==base+'/navigation-grants':
                require(key=='admin' and method=='PUT' and set(body)=={'commandId','expectedRevision','catalogRevision','addKeys','removeKeys'} and body['addKeys']==[] and set(body['removeKeys'])==set(self.state.get('navigationCleanup',{}).get(rolekey,[])),'Only clear recorded current new role navigation');return
        raise ValueError('Cleanup endpoint or target is outside this run')
    def clear_navigation(self,key):
        role=self.state['roles'][key];status,snap=self.read('admin','/sys/roles/'+role+'/navigation-grants');require(status==200,'Read exact new role navigation')
        self.state.setdefault('navigationCleanup',{})[key]=list(snap['selectedKeys']);self.persist()
        return self._write('admin','/sys/roles/'+role+'/navigation-grants',{'commandId':str(uuid.uuid4()),'expectedRevision':snap['revision'],'catalogRevision':snap['catalogRevision'],'addKeys':[],'removeKeys':list(snap['selectedKeys'])},'PUT',True)
    def create_empty_role(self,key):
        require(not self.state['started'] and key not in self.state['roles'],'One new empty role per actor before timing')
        status,result=self._write('admin','/sys/roles',self.definition(key))
        require(status==201,'Role creation failed; inspect journal')
        rid=str(result['id']);self.state['roles'][key]=rid;self.persist()
        status,snap=self.read('admin','/sys/roles/'+rid+'/navigation-grants')
        require(status==200 and not snap['selectedKeys'] and not snap['businessPermissionIds'],'New role must be empty')
        return rid
    def start(self,prepared):
        require(not self.state.get('generationBootstrap'),'Supplemental mode starts only before original generate grant')
        require(not self.state['started'] and set(self.state['roles'])==set(ACTORS),'Exactly two empty roles required')
        require(set(self.sessions)==set(ACTORS),'Independent sessions required')
        require(prepared['productCode']==CODE and 1<=int(prepared['lastRowId'])-int(prepared['firstRowId'])+1<=2,'Exact product and at most two reserved rows')
        uuid.UUID(prepared['jobId']);require(len(prepared['inputHash'])==64,'Immutable prepared hash required')
        require(prepared.get('origin')=='READ_ONLY_DATABASE_OF_FORMAL_PREPARE','job/rows are not public HTTP response fields; record honest provenance')
        require(self.now()<dt.datetime.fromisoformat(prepared['expiresAt']),'Original prepared command expired; do not create another job')
        self.state['prepared']=dict(prepared);now=self.now().replace(microsecond=0)
        self.state.update(started=True,startsAt=now.isoformat(),endsAt=(now+dt.timedelta(minutes=30)).isoformat(),cleanupDeadline=(now+dt.timedelta(minutes=30)).isoformat(),cleanupStart=(now+dt.timedelta(minutes=25)).isoformat())
        self.persist();return {k:self.state[k] for k in ('startsAt','endsAt','cleanupDeadline')}
    def targets(self):
        p=self.state['prepared'];ids=range(int(p['firstRowId']),int(p['lastRowId'])+1)
        exactrows={'kind':'any','conditions':[eq('id',i) for i in ids]}
        result=[{'action':'platform:demo:usage:generate','resourceType':'native-demo-usage-dataset','condition':allof(eq('id',p['jobId']),eq('productCode',CODE),eq_integer('selectedCount',len(ids)))},
                {'action':'platform:demo:usage:create','resourceType':'native-demo-usage-row','condition':allof(exactrows,eq('productCode',CODE))}]
        for verb in ('fail','expire','cleanup'):
            result.append({'action':'platform:demo:generation:'+verb,'resourceType':'native-demo-generation-cleanup','condition':allof(eq('id',p['jobId']),eq('workload','demo-generator'),eq('inputHash',p['inputHash']))})
        return result
    def save_grants(self,key,permission_ids):
        verbs=('read','propose','revoke') if key=='admin' else ('read','approve')
        require(set(permission_ids)==set(verbs),'No additional permissions')
        require(hasattr(self,'permissions') and all(str(permission_ids[v])==self.permissions[v] for v in verbs),'Use exact formal-preflight permission IDs')
        additions=[]
        for verb in verbs:
            condition=allof(eq('id',ACTORS[key],'SUBJECT'),eq('principalId','demo-generator'))
            if verb in ('propose','approve'):
                condition=allof(condition,eq('targetScopeType','PLATFORM'),eq('targetScopeId','platform'),{'kind':'any','conditions':[eq('targetAction',t['action']) for t in self.targets()]})
            item={'permissionId':str(permission_ids[verb]),'expectedRevision':'ABSENT','conditionDocument':json.dumps(condition)}
            if verb in ('propose','approve'):item['grantLimitsDocument']=json.dumps({'mode':'BOUNDED','limits':self.targets()})
            additions.append(item)
        return self._write('admin','/sys/roles/'+self.state['roles'][key]+'/permission-grants',{'commandId':str(uuid.uuid4()),'additions':additions,'removePermissionIds':[]},'PUT')
    def assignment(self,key,verb,digest=None):
        require(verb in ('GRANT','REVOKE'),'Exact lifecycle action')
        body={'targetUserId':int(ACTORS[key]),'roleIds':[int(self.state['roles'][key])],'actionType':verb,'reason':'workload-one-job-'+self.state['run']}
        if verb=='GRANT':body['requestedEndTime']=self.state['endsAt']
        else:body['assignmentTargets']=[self.state['assignments'][key]]
        if digest:body['activationReviewDigest']=digest
        return body
    def precheck_assignment(self,key,verb,digest=None):
        return self._write('admin','/platform/role-assignment-requests/precheck',self.assignment(key,verb,digest),cleanup=verb=='REVOKE')
    def submit_assignment(self,key,verb,digest=None):
        tag=key+':'+verb;require(tag not in self.state['requests'],'No repeated grant request or renewal')
        status,result=self._write('admin','/platform/role-assignment-requests',self.assignment(key,verb,digest),cleanup=verb=='REVOKE')
        if status==200:
            require(len(result)==1,'Exactly one request');self.state['requests'][tag]=result[0];self.persist()
        return status,result
    def approve_assignment(self,key,verb,digest=None):
        request=self.state['requests'][key+':'+verb];rid=str(request['id']);body={'comment':'One prepared job; bounded expiry'}
        if digest:body['activationReviewDigest']=digest
        status,result=self._write('reviewer','/platform/role-assignment-requests/'+rid+'/approve',body,cleanup=verb=='REVOKE')
        if status==200:self.state.setdefault('approvalResults',{})[key+':'+verb]=result;self.persist()
        return status,result
    def bind_assignment(self,key,assignment):
        require(str(assignment['roleId'])==self.state['roles'][key] and set(assignment)=={'roleId','assignmentId','expectedRevision'},'Exact new assignment only')
        self.state['assignments'][key]=dict(assignment);self.persist()
    def clear_unassigned_reviewer(self,proof_file):
        proof=json.loads(Path(proof_file).read_text())
        role=self.state['roles'].get('reviewer');require(role and 'reviewer' not in self.state['assignments'] and 'reviewer:GRANT' not in self.state['requests'],'Only this run never-assigned reviewer role')
        require(proof.get('origin')=='READ_ONLY_DATABASE' and proof.get('database')=='tiny_web' and proof.get('serverUuid')=='dc67ad14-9914-11f0-8286-9863279b9310' and str(proof.get('roleId'))==role and str(proof.get('targetUserId'))=='3289' and proof.get('assignmentRows')==0 and proof.get('pendingOrAppliedRequests')==0,'Authoritative unassigned role proof required')
        require(dt.timedelta(0)<=self.now()-dt.datetime.fromisoformat(proof['capturedAt'])<dt.timedelta(minutes=5),'Fresh unassigned proof required')
        # The fresh authoritative DB proof establishes absence; member-list permission is not a cleanup prerequisite.
        require(self.permissions['read']=='22199' and self.permissions['approve']=='22201','Exact two reviewer grants')
        self.state['unassignedReviewerCleanupProof']=proof;self.persist()
        return self._write('admin','/sys/roles/'+role+'/permission-grants',{'commandId':str(uuid.uuid4()),'additions':[],'removePermissionIds':['22199','22201']},'PUT',True)
    def clear_role(self,key,permission_ids):
        require(self.state.get('approvalResults',{}).get(key+':REVOKE',{}).get('status')=='APPLIED','Exact revocation must be APPLIED before clearing')
        return self._write('admin','/sys/roles/'+self.state['roles'][key]+'/permission-grants',{'commandId':str(uuid.uuid4()),'additions':[],'removePermissionIds':sorted(set(str(v) for v in permission_ids)|({self.state['generatePermissionId']} if key=='admin' and self.state.get('generatePermissionId') else set()))},'PUT',True)
    def disable_role(self,key):
        return self._write('admin','/sys/roles/'+self.state['roles'][key],self.definition(key,False),'PUT',True)
    def preflight(self,path=HERE.parent/'formal-preflight.json'):
        data=json.loads(Path(path).read_text())
        require(all(data[k]['status']==200 for k in ('workloadPermissions','grantPermission','navigation','existingGrantAuthority')),'Formal preflight failed')
        limits=json.loads(data['existingGrantAuthority']['body']['grantLimitsDocument'])
        require(limits=={'mode':'UNRESTRICTED','limits':[]},'Current issuer cannot manufacture governance authority from a bounded ceiling')
        permissions={r['permissionCode'].removeprefix(PREFIX):str(r['id']) for r in data['workloadPermissions']['body'] if r['permissionCode'].startswith(PREFIX)}
        require(set(permissions)=={'read','propose','approve','revoke'},'Four exact registered actions required')
        self.permissions=permissions;self.catalog=data['navigation']['body'];return {'permissionIds':permissions,'issuerCeiling':'UNRESTRICTED','assignmentPath':self.assignment_path_report()}
    def save_navigation(self,key):
        role=self.state['roles'][key];status,snap=self.read('admin','/sys/roles/'+role+'/navigation-grants');require(status==200,'Read current own-role catalogue')
        nodes={n['key']:n for n in snap['nodes']};verbs=('propose','revoke') if key=='admin' else ('approve',)
        names={'workload-sources-tab'}|{'workload-source-'+v for v in verbs}
        selected={n['key'] for n in nodes.values() if n.get('actionKey') in names}
        require(len(selected)==len(names),'Exact new workload navigation nodes required')
        queue=list(selected)
        while queue:
            n=nodes[queue.pop()];parent=n.get('parentKey')
            if parent and parent not in selected:
                require(parent in nodes,'Complete current parent chain');selected.add(parent);queue.append(parent)
        require(not any('assignment' in nodes[k].get('path','') or 'assignment' in nodes[k].get('actionKey','') for k in selected),'Approval navigation is outside scope')
        body={'commandId':str(uuid.uuid4()),'expectedRevision':snap['revision'],'catalogRevision':snap['catalogRevision'],'addKeys':sorted(selected-set(snap['selectedKeys'])),'removeKeys':[]}
        return self._write('admin','/sys/roles/'+role+'/navigation-grants',body,'PUT')
    def propose_source(self,head_revision):
        require('proposal' not in self.state,'One proposal only; do not silently issue a replacement')
        body={'principalId':'demo-generator','expectedHeadRevision':int(head_revision),'startsAt':(self.now().replace(microsecond=0)+dt.timedelta(seconds=5)).isoformat(),'endsAt':self.state['endsAt'],
              'grants':[{'scopeType':'PLATFORM','scopeId':None,'action':t['action'],'resourceType':t['resourceType'],'conditionDocument':json.dumps(t['condition'])} for t in self.targets()]}
        status,result=self._write('admin','/platform/workload-sources/proposals',body)
        if status==200:self.state['proposal']=result;self.persist()
        return status,result
    def approve_source(self):
        p=self.state['proposal'];status,current=self.read('reviewer','/platform/workload-sources/proposals/'+p['proposalId']);require(status==200 and current['definitionSha256']==p['definitionSha256'],'Review exact immutable proposal')
        status,result=self._write('reviewer','/platform/workload-sources/proposals/'+p['proposalId']+'/approve',{'definitionSha256':p['definitionSha256'],'expectedHeadRevision':p['expectedHeadRevision']})
        if status==200:self.state['source']=result;self.persist()
        return status,result
    def revoke_source(self):
        s=self.state['source'];status,catalog=self.read('admin','/platform/workload-sources/workloads?targetScopeType=PLATFORM');require(status==200,'Read current source revision before exact revoke')
        matches=[item['currentSource'] for item in catalog['items'] if item['principalId']=='demo-generator' and item.get('currentSource') and item['currentSource']['sourceId']==s['sourceId'] and str(item['currentSource']['generation'])==str(s['generation'])]
        require(len(matches)==1 and matches[0]['status']=='ACTIVE','Only this run exact active source')
        revision=matches[0]['revision'];require(str(revision).isdigit() and int(revision)>0,'Exact current revision');self.state['sourceCleanupRevision']=revision;self.persist()
        return self._write('admin','/platform/workload-sources/revoke',{'sourceId':s['sourceId'],'generation':s['generation'],'expectedRevision':revision,'reason':'Dedicated one-job acceptance finished'},cleanup=True)
