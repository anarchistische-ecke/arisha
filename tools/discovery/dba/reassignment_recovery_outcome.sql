-- Install as a DBA with SQLCMD. Supply reviewed, SQL-escaped literal contents for
-- SourceDatabase, WriterLogin and EventFilePattern, then sign the procedure.
-- Re-sign after editing. Grant the recovery login only EXECUTE on this procedure.
USE [master];
GO
SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
GO

CREATE OR ALTER PROCEDURE dbo.ArishaReassignmentOutcome
    @transaction_id bigint,
    @context binary(16)
AS
BEGIN
    SET NOCOUNT ON;
    DECLARE @source_db_id int = DB_ID(N'$(SourceDatabase)');
    IF @transaction_id IS NULL OR @transaction_id <= 0 OR @context IS NULL OR @source_db_id IS NULL
        THROW 51024, 'Invalid reassignment recovery coordinate or source.', 1;

    DECLARE @marker varchar(32) = CONVERT(varchar(32), @context, 2);
    DECLARE @padded_marker varchar(256) = @marker + REPLICATE('0', 224);

    SELECT TOP (2)
        UPPER(fields.state) AS outcome,
        LOWER(CONVERT(varchar(64), HASHBYTES('SHA2_256',
            CONCAT(events.file_name, N'|', events.file_offset, N'|', events.event_data)), 2)) AS record_sha256
    FROM sys.fn_xe_file_target_read_file(N'$(EventFilePattern)', NULL, NULL, NULL) events
    CROSS APPLY (SELECT CONVERT(xml, events.event_data) AS event_xml) parsed
    CROSS APPLY (SELECT
        parsed.event_xml.value('(event/data[@name="transaction_state"]/text/text())[1]', 'varchar(16)') AS state,
        parsed.event_xml.value('(event/action[@name="context_info"]/value/text())[1]', 'varchar(257)') AS marker,
        parsed.event_xml.value('(event/data[@name="savepoint_name"]/value/text())[1]', 'nvarchar(128)') AS savepoint
    ) fields
    WHERE events.object_name = N'sql_transaction'
      AND parsed.event_xml.value('(event/data[@name="transaction_type"]/value/text())[1]', 'int') = 1
      AND parsed.event_xml.value('(event/data[@name="transaction_id"]/value/text())[1]', 'bigint') = @transaction_id
      AND parsed.event_xml.value('(event/action[@name="database_id"]/value/text())[1]', 'int') = @source_db_id
      AND parsed.event_xml.value('(event/action[@name="server_principal_name"]/value/text())[1]', 'nvarchar(128)')
          COLLATE Latin1_General_100_BIN2 = N'$(WriterLogin)' COLLATE Latin1_General_100_BIN2
      AND ((DATALENGTH(fields.marker) = 32 AND UPPER(fields.marker) COLLATE Latin1_General_100_BIN2 = @marker)
           OR (DATALENGTH(fields.marker) = 256 AND UPPER(fields.marker) COLLATE Latin1_General_100_BIN2 = @padded_marker))
      AND fields.state IN ('Commit', 'Rollback')
      AND ISNULL(DATALENGTH(fields.savepoint), 0) = 0;
END;
GO
