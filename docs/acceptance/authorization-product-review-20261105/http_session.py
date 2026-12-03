"""Normal local Session+CSRF helper for explicitly authorized acceptance; no credential persistence."""
import urllib.request as u,urllib.parse as p,urllib.error as e,http.cookiejar,json
class NoRedirect(u.HTTPRedirectHandler):
 def redirect_request(self,*a,**k):return None
class Session:
 def __init__(self,username,password,tenant_code=None):
  self.base='http://localhost:9000';self.op=u.build_opener(u.ProxyHandler({}),u.HTTPCookieProcessor(http.cookiejar.CookieJar()),NoRedirect())
  csrf=json.load(self.op.open(self.base+'/csrf'))
  form={'username':username,'password':password,'authenticationProvider':'LOCAL','authenticationType':'PASSWORD','redirect':'/',csrf['parameterName']:csrf['token']}
  if tenant_code is not None:form['tenantCode']=tenant_code
  try:self.op.open(u.Request(self.base+'/auth/login',data=p.urlencode(form).encode()))
  except e.HTTPError as err:
   if err.code!=302 or p.urlsplit(err.headers.get('Location','')).path!='/':raise RuntimeError('Normal login incomplete; authentication must not be bypassed')
  status,self.actor=self.call('/sys/users/current');assert status==200
 def call(self,path,body=None,method=None):
  headers={'Accept':'application/json'}
  if body is not None or method in ('DELETE','POST','PUT','PATCH'):
   csrf=json.load(self.op.open(self.base+'/csrf'));headers[csrf['headerName']]=csrf['token'];headers['Content-Type']='application/json'
  try:
   r=self.op.open(u.Request(self.base+path,data=None if body is None else json.dumps(body).encode(),headers=headers,method=method),timeout=45)
   raw=r.read();return r.status,json.loads(raw) if raw else None
  except e.HTTPError as err:
   raw=err.read()
   try:detail=json.loads(raw)
   except Exception:detail={}
   return err.code,detail
