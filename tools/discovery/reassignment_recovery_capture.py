"""Capture SQL Server transaction evidence on the isolated rehearsal instances."""

from run_verification_rehearsal import read_json, require, sql

EVENT_FILE = '/var/opt/mssql/log/arisha_recovery_probe'
SESSION_OPTIONS = 'SET NOCOUNT ON; SET QUOTED_IDENTIFIER ON;\n'


def _query(clone, statement):
    return sql(clone, 'master', SESSION_OPTIONS + statement)


def start_capture(clone, database_id, principal, output, *, restart_probe=False):
    principal_literal = principal.replace("'", "''")
    settings = 'INFINITE, STARTUP_STATE=ON' if restart_probe else '1 SECONDS'
    require(_query(clone, f"""
CREATE EVENT SESSION [arisha_recovery_probe] ON SERVER
 ADD EVENT sqlserver.sql_transaction(
  ACTION(sqlserver.context_info, sqlserver.database_id, sqlserver.server_principal_name)
  WHERE ([sqlserver].[database_id]=({int(database_id)}) AND [transaction_type]=(1)
         AND [sqlserver].[server_principal_name]=N'{principal_literal}'))
 ADD TARGET package0.event_file(SET filename=N'{EVENT_FILE}.xel', max_file_size=(5), max_rollover_files=(2))
 WITH (MAX_DISPATCH_LATENCY={settings}, EVENT_RETENTION_MODE=NO_EVENT_LOSS);
ALTER EVENT SESSION [arisha_recovery_probe] ON SERVER STATE=START;
"""), 'Cannot start transaction capture', output/'capture.log')


def read_capture(clone, output):
    health = read_json(_query(clone, """
SELECT s.dropped_event_count AS droppedEventCount, s.dropped_buffer_count AS droppedBufferCount,
       t.bytes_written AS bytesWritten
FROM sys.dm_xe_sessions s JOIN sys.dm_xe_session_targets t ON t.event_session_address=s.address
WHERE s.name='arisha_recovery_probe' AND t.target_name='event_file' FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
"""), 'session-health', output)
    records = read_json(_query(clone, f"""
WITH events AS (
 SELECT CONVERT(xml,event_data) AS ev
 FROM sys.fn_xe_file_target_read_file('{EVENT_FILE}*.xel', NULL, NULL, NULL)
)
SELECT ev.value('(event/data[@name="transaction_id"]/value/text())[1]','bigint') AS transactionId,
 ev.value('(event/data[@name="transaction_state"]/text/text())[1]','nvarchar(16)') AS state,
 ev.value('(event/action[@name="context_info"]/value/text())[1]','nvarchar(300)') AS context,
 ev.value('(event/action[@name="server_principal_name"]/value/text())[1]','nvarchar(128)') AS principal,
 ev.value('(event/action[@name="database_id"]/value/text())[1]','int') AS databaseId,
 COALESCE(ev.value('(event/data[@name="savepoint_name"]/value/text())[1]','nvarchar(128)'),N'') AS savepoint
FROM events ORDER BY ev.value('(event/@timestamp)[1]','nvarchar(80)') FOR JSON PATH;
"""), 'events', output)
    return health, records


def terminal_state(records, *, transaction_id, context, database_id, principal):
    """Return a single correlated full-transaction outcome, or None."""
    context = context.lower().removeprefix('0x')
    accepted_contexts = (context, context.ljust(256, '0'))
    matches = [
        record['state']
        for record in records
        if record.get('transactionId') == transaction_id
        and (record.get('context') or '').lower().removeprefix('0x') in accepted_contexts
        and record.get('databaseId') == database_id
        and record.get('principal') == principal
        and record.get('state') in ('Commit', 'Rollback')
        and record.get('savepoint') == ''
    ]
    return matches[0] if len(matches) == 1 else None
