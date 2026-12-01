#!/usr/bin/env python3
"""Exercise guarded date updates on a disposable clone of the retained discovery volume."""
import argparse
from contextlib import contextmanager
from datetime import timedelta
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
import uuid

from compare_verification_client import compare_observations, normalize

SOURCE_NAME = 'vzljot-discovery-20260922'
SOURCE_DATABASE = 'VzljotDiscovery'
CLONE_DATABASE = 'VzljotVerificationRehearsal'
IMAGE = 'sha256:147ee765ff1db3b86ce6ec05908e51fd0dab2feda5dd85b2721f28c77ca305eb'
BACKUP_SHA256 = '0b97438dc1b79c257003f62b2fae0c0f8bca47cab9b57b2ed688acb05b309b38'
PASSWORD_NAME = 'MSSQL_SA_PASSWORD'
SQLCMD = 'SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" exec /opt/mssql-tools18/bin/sqlcmd "$@"'
PROBE = Path(__file__).with_name('verification_rehearsal.sql')
OBSERVATION = Path(__file__).parent/'dba'/'verification_edit_observation.sql'


def docker(*args, **options):
    return subprocess.run(['docker', *args], text=True, capture_output=True, timeout=options.pop('timeout', 30), **options)


def require(result, context, log=None):
    if result.returncode:
        if log is not None:
            log.write_text(result.stdout + result.stderr)
        raise RuntimeError(context)
    return result.stdout


def source_details(inspected):
    if (inspected['Name'] != '/' + SOURCE_NAME or inspected['State']['Status'] != 'exited' or
            inspected['State']['Running'] or inspected['Image'] != IMAGE or
            inspected['HostConfig']['NetworkMode'] != 'none' or inspected['HostConfig']['PortBindings']):
        raise ValueError('Expected the stopped, isolated pinned discovery container')
    volumes = [mount for mount in inspected['Mounts'] if mount.get('Destination') == '/var/opt/mssql']
    if len(volumes) != 1 or volumes[0].get('Type') != 'volume' or volumes[0].get('Name') != SOURCE_NAME:
        raise ValueError('Expected the original named discovery volume')
    passwords = [entry.partition('=')[2] for entry in inspected['Config']['Env']
                 if entry.startswith(PASSWORD_NAME + '=')]
    if len(passwords) != 1 or not passwords[0]:
        raise ValueError('Discovery SQL credential unavailable')
    return volumes[0]['Name'], passwords[0]


def inspect_source():
    response = json.loads(require(docker('inspect', SOURCE_NAME), 'Discovery container unavailable'))
    if len(response) != 1:
        raise ValueError('Expected one discovery container')
    volume, password = source_details(response[0])
    if require(docker('ps', '--filter', 'volume=' + volume, '--format', '{{.ID}}'), 'Cannot check discovery users').strip():
        raise ValueError('The discovery volume has a running user')
    return volume, password


def sql(container, database, statement, mode=None):
    variables = [] if mode is None else ['-v', 'CommitMode=' + str(mode)]
    return docker('exec', '-i', container, 'sh', '-c', SQLCMD, 'sqlcmd',
                  '-S', 'tcp:127.0.0.1,1433', '-U', 'sa', '-C', '-b', '-l', '5', '-t', '30',
                  '-d', database, '-w', '65535', '-y', '0', *variables, input=statement, timeout=40)


def read_json(result, label, output):
    return json.loads(require(result, label + ' failed', output/(label + '.log')).replace('\n', '').strip())


def prepare_database(container, output):
    require(sql(container, 'master', f"""
SET NOCOUNT ON;
IF DB_ID(N'{SOURCE_DATABASE}') IS NULL
 OR DATABASEPROPERTYEX(N'{SOURCE_DATABASE}', 'Updateability') <> 'READ_ONLY'
 OR DB_ID(N'{CLONE_DATABASE}') IS NOT NULL
    THROW 51015, 'Expected the original read-only database in the disposable clone.', 1;
ALTER DATABASE [{SOURCE_DATABASE}] SET READ_WRITE;
ALTER DATABASE [{SOURCE_DATABASE}] MODIFY NAME = [{CLONE_DATABASE}];
"""), 'Cannot prepare disposable database', output/'prepare.log')
    require(sql(container, CLONE_DATABASE, """
SET NOCOUNT ON;
EXEC sys.sp_addextendedproperty @name=N'ArishaDisposableVerification', @value=N'isolated-copy-v1';
"""), 'Cannot mark the disposable database', output/'marker.log')


def provision(container, output):
    prepare_database(container, output)
    require(sql(container, CLONE_DATABASE, """
SET NOCOUNT ON;
CREATE USER [arisha_verification_fixture] WITHOUT LOGIN;
GRANT SELECT ON OBJECT::dbo.Equip
    (Id,RowVersion,TimeLastChecking,TimeNextChecking,TimeLastEditUtc,UserIdLastEdit) TO [arisha_verification_fixture];
GRANT UPDATE ON OBJECT::dbo.Equip (TimeLastChecking,TimeNextChecking) TO [arisha_verification_fixture];
"""), 'Cannot provision least-privilege fixture principal', output/'permissions.log')
    return read_json(sql(container, CLONE_DATABASE, """
SET NOCOUNT ON;
SELECT compatibility_level AS compatibilityLevel, is_read_committed_snapshot_on AS readCommittedSnapshot,
  CONVERT(varchar(64), HASHBYTES('SHA2_256', OBJECT_DEFINITION(OBJECT_ID('dbo.EquipEdit'))), 2) AS equipEditSha256
FROM sys.databases WHERE database_id = DB_ID() FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
"""), 'metadata', output)


def validate(rollback, commit):
    for mode, evidence in ((False, rollback), (True, commit)):
        if (evidence.get('commitMode') is not mode or evidence.get('staleRows') != 0 or
                evidence.get('staleDateRows') != 0 or evidence.get('appliedRows') != 1 or
                evidence.get('markerVerified') is not True or evidence.get('verifiedAfterTransaction') is not True or
                any(type(evidence.get(flag)) is not bool for flag in
                    ('rowVersionChanged', 'editTimeChanged', 'editUserChanged'))):
            raise ValueError('Incomplete transaction evidence')


@contextmanager
def disposable_clone(output, prefix='arisha-verification'):
    original, password = inspect_source()
    clone = prefix + '-' + uuid.uuid4().hex[:12]
    copier = clone + '-copy'
    created = False
    try:
        require(docker('volume', 'create', '--label', 'arisha.disposable=verification', clone), 'Cannot create fixture volume')
        created = True
        require(docker('run', '--rm', '--name', copier, '--network', 'none', '--platform', 'linux/amd64',
                       '--user', '0', '--entrypoint', '/bin/sh',
                       '--mount', f'type=volume,source={original},target=/source,readonly',
                       '--mount', f'type=volume,source={clone},target=/copy,volume-nocopy',
                       IMAGE, '-c', 'cp -a /source/. /copy/', timeout=240), 'Cannot copy discovery volume',
                output/'copy.log')
        inspect_source()
        env = dict(os.environ, MSSQL_SA_PASSWORD=password)
        require(docker('run', '-d', '--rm', '--name', clone, '--network', 'none', '--platform', 'linux/amd64',
                       '--memory', '4g', '-e', 'ACCEPT_EULA=Y', '-e', 'MSSQL_PID=Developer',
                       '-e', 'MSSQL_MEMORY_LIMIT_MB=1600', '-e', PASSWORD_NAME,
                       '--mount', f'type=volume,source={clone},target=/var/opt/mssql,volume-nocopy',
                       IMAGE, env=env), 'Cannot start disposable SQL Server', output/'start.log')
        sandbox = json.loads(require(docker('inspect', clone), 'Cannot validate disposable server'))[0]
        if (sandbox['HostConfig']['NetworkMode'] != 'none' or sandbox['HostConfig']['PortBindings'] or
                [(mount['Name'], mount['Destination']) for mount in sandbox['Mounts']]
                != [(clone, '/var/opt/mssql')]):
            raise ValueError('Unexpected disposable network or mounts')

        deadline = time.monotonic() + 75
        while sql(clone, 'master', 'SET NOCOUNT ON; SELECT 1;').returncode:
            if time.monotonic() >= deadline:
                logs = docker('logs', clone)
                (output/'startup.log').write_text(logs.stdout + logs.stderr)
                raise RuntimeError('Disposable server did not become ready')
            time.sleep(1)

        yield clone
        inspect_source()
    finally:
        if created:
            docker('rm', '-f', copier, clone)
            require(docker('volume', 'rm', clone), 'Disposable SQL storage cleanup failed')



def rehearse(output):
    probe = PROBE.read_text()
    with disposable_clone(output) as clone:
        metadata = provision(clone, output)
        if not metadata.get('equipEditSha256'):
            raise ValueError('Expected the vendor EquipEdit trigger')
        observation = OBSERVATION.read_text()
        slot = 'DECLARE @DeviceId int = NULL;'
        if observation.count(slot) != 1:
            raise ValueError('Expected one device placeholder in the DBA observation')

        def observe(device_declaration):
            # Capture values in memory so the evidence directory contains only classifications.
            observed = require(sql(clone, CLONE_DATABASE, observation.replace(slot, device_declaration)),
                               'Read-only DBA observation did not return a single fixture row')
            return normalize(json.loads(observed.replace('\n', '').strip()))

        before = observe(
            "DECLARE @DeviceId int = (SELECT TOP (1) Id FROM dbo.Equip "
            "WHERE TimeNextChecking IS NOT NULL AND YEAR(TimeNextChecking) BETWEEN 1900 AND 2090 ORDER BY Id);"
        )
        rollback = read_json(sql(clone, CLONE_DATABASE, probe, mode=0), 'rollback', output)
        commit = read_json(sql(clone, CLONE_DATABASE, probe, mode=1), 'commit', output)
        validate(rollback, commit)
        after = observe(f"DECLARE @DeviceId int = {before['equipmentId']};")
        comparison = compare_observations(before, after, before['nextVerification'].date() + timedelta(days=1))
        if (not comparison['markerChanged'] or not comparison['markerIsEdit'] or not comparison['nextAtMidnight']
                or comparison['lastVerificationRule'] not in ('MOVED_PREVIOUS_NEXT', 'MATCHES_BOTH')):
            raise ValueError('Read-only pair disagrees with the disposable verification update')
        return {'kind': 'VZLJOT_VERIFICATION_DISPOSABLE_RESTORE', 'productionWriteApproved': False,
                'originalBackupSha256': BACKUP_SHA256, 'originalDiscoveryStopped': True,
                'network': 'none', 'sqlServerImage': IMAGE, 'metadata': metadata,
                'probeSha256': hashlib.sha256(probe.encode()).hexdigest(),
                'observationSha256': hashlib.sha256(observation.encode()).hexdigest(),
                'rollback': rollback, 'commit': commit, 'readOnlyObservationComparison': comparison}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    try:
        args.output.mkdir(mode=0o700, parents=True)
        result = rehearse(args.output)
        (args.output/'evidence.json').write_text(json.dumps(result, indent=2)+'\n')
    except (OSError, KeyError, ValueError, RuntimeError, subprocess.TimeoutExpired) as error:
        parser.error(str(error))
    print(json.dumps({key: result[key] for key in ('kind', 'productionWriteApproved', 'rollback', 'commit')}))


if __name__ == '__main__':
    raise SystemExit(main())
