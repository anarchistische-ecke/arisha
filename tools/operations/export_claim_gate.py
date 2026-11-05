"""Hold only the two export admission fences in an owned isolated drill DB."""
from contextlib import contextmanager
import re
import subprocess
import time

from isolated_upgrade import require_isolated


@contextmanager
def hold_export_claims(drill):
    require_isolated(drill.name,drill.net)
    name='export-gate-'+drill.name
    if not re.fullmatch(r'export-gate-vzljot-restore-[a-f0-9]{12}',name):
        raise RuntimeError('Invalid isolated export gate identity')
    process=subprocess.Popen(['docker','exec','-e','PGAPPNAME='+name,drill.name,
        'psql','-X','-qAt','-v','ON_ERROR_STOP=1','-U','postgres','-d','vzljot_operations','-c',
        'SELECT pg_advisory_lock(7246031101); SELECT pg_advisory_lock(7246031103); SELECT pg_sleep(600);'],
        stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    try:
        deadline=time.monotonic()+15
        while True:
            count=drill.sql("SELECT count(*) FROM pg_locks l JOIN pg_stat_activity a USING(pid) "
                "WHERE a.application_name='"+name+"' AND a.datname=current_database() "
                "AND l.locktype='advisory' AND l.mode='ExclusiveLock' AND l.granted")
            if count=='2':break
            if process.poll() is not None or time.monotonic()>deadline:
                raise RuntimeError('Isolated export claim fences were not acquired')
            time.sleep(.1)
        yield {'inventoryKey':7246031103,'readingKey':7246031101,'fencesVerified':True}
    finally:
        # Terminate only this named connection inside the already confined DB.
        # This releases session locks even if the Docker exec client is lost.
        try:
            drill.sql("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE "
                "application_name='"+name+"' AND datname=current_database() AND pid<>pg_backend_pid()")
        finally:
            try:process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill();process.wait(timeout=5)
        if drill.sql("SELECT count(*) FROM pg_stat_activity WHERE application_name='"+name+"'")!='0':
            raise RuntimeError('Isolated export gate session survived cleanup')
