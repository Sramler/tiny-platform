"""Capture only owned fixture carrier definitions after actual fullmaster migration."""
import json, os
from pathlib import Path
from mysql_transaction import MysqlTransaction
from navigation_conversion import capture_navigation
from authority_snapshot import COLUMNS

def export(output):
    database=os.environ['DB_NAME']
    if not database.startswith('tp_pbac_') or len(database)!=40:raise ValueError('Owned fixture database required')
    path=Path(output);path.parent.mkdir(mode=0o700,parents=True,exist_ok=True)
    if path.exists():raise ValueError('Fresh restricted artifact required')
    with MysqlTransaction(database) as tx:
        relations=capture_navigation(tx)
        columns=COLUMNS['permission'];fields=','.join("'%s',`%s`"%(c,c) for c in columns)
        relations['permission']=[json.loads(bytes.fromhex(row)) for row in tx.query('SELECT HEX(JSON_OBJECT('+fields+')) FROM permission ORDER BY id FOR SHARE')]
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w') as out:json.dump({'schemaVersion':2,'evidenceLevel':'ACTUAL_FULLMASTER_OWNED_SCHEMA_CARRIERS','relations':relations},out,indent=2)
    print('Owned fullmaster restricted carrier snapshot captured')

if __name__=='__main__':
    import sys
    export(sys.argv[1])
