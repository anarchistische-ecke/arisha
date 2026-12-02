SET NOCOUNT ON;

WITH tables AS (
    SELECT t.object_id,t.name,t.temporal_type,t.is_memory_optimized,t.is_filetable
    FROM sys.tables t
    JOIN sys.schemas s ON s.schema_id=t.schema_id
    WHERE s.name=N'dbo' AND t.name IN (N'Equip',N'Node',N'NodeEquip',N'MeasureScheme',N'MeasureSchemeParam')
), triggers AS (
    SELECT tr.object_id,tr.parent_id,tr.name,tr.is_disabled,tr.is_instead_of_trigger,tr.is_not_for_replication,
        OBJECT_DEFINITION(tr.object_id) AS definition,m.uses_ansi_nulls,m.uses_quoted_identifier,m.execute_as_principal_id
    FROM sys.triggers tr
    JOIN tables t ON t.object_id=tr.parent_id
    LEFT JOIN sys.sql_modules m ON m.object_id=tr.object_id
    WHERE tr.parent_class=1
), payload AS (
    SELECT (
        SELECT CONVERT(nvarchar(128),SERVERPROPERTY('ProductVersion')) AS engine_version,
            CONVERT(nvarchar(128),SERVERPROPERTY('Collation')) AS server_collation,
            d.collation_name AS database_collation,d.compatibility_level,d.is_read_committed_snapshot_on,d.is_recursive_triggers_on,
            (SELECT t.name,t.temporal_type,t.is_memory_optimized,t.is_filetable,
                (SELECT c.name,SCHEMA_NAME(ty.schema_id) AS type_schema,ty.name AS type_name,
                    c.max_length,c.precision,c.scale,c.is_nullable,c.is_identity,c.is_computed,c.collation_name,
                    c.is_hidden,c.generated_always_type,cc.definition AS computed_definition,cc.is_persisted,
                    OBJECT_DEFINITION(c.default_object_id) AS default_definition,
                    CONVERT(nvarchar(128),ic.seed_value) AS identity_seed,
                    CONVERT(nvarchar(128),ic.increment_value) AS identity_increment
                 FROM sys.columns c JOIN sys.types ty ON ty.user_type_id=c.user_type_id
                 LEFT JOIN sys.computed_columns cc ON cc.object_id=c.object_id AND cc.column_id=c.column_id
                 LEFT JOIN sys.identity_columns ic ON ic.object_id=c.object_id AND ic.column_id=c.column_id
                 WHERE c.object_id=t.object_id ORDER BY c.column_id FOR JSON PATH, INCLUDE_NULL_VALUES) AS columns,
                (SELECT i.name,i.type_desc,i.is_unique,i.is_primary_key,i.is_unique_constraint,i.is_disabled,
                    i.is_hypothetical,i.ignore_dup_key,i.has_filter,i.filter_definition,
                    (SELECT c.name,ic.key_ordinal,ic.partition_ordinal,ic.is_descending_key,ic.is_included_column
                     FROM sys.index_columns ic
                     JOIN sys.columns c ON c.object_id=ic.object_id AND c.column_id=ic.column_id
                     WHERE ic.object_id=i.object_id AND ic.index_id=i.index_id ORDER BY ic.index_column_id
                     FOR JSON PATH, INCLUDE_NULL_VALUES) AS columns
                 FROM sys.indexes i WHERE i.object_id=t.object_id ORDER BY i.name
                 FOR JSON PATH, INCLUDE_NULL_VALUES) AS indexes,
                (SELECT cc.name,cc.definition,cc.is_disabled,cc.is_not_trusted,cc.is_not_for_replication
                 FROM sys.check_constraints cc WHERE cc.parent_object_id=t.object_id ORDER BY cc.name
                 FOR JSON PATH, INCLUDE_NULL_VALUES) AS checks,
                (SELECT tr.name,tr.is_disabled,tr.is_instead_of_trigger,tr.is_not_for_replication,tr.definition,
                    tr.uses_ansi_nulls,tr.uses_quoted_identifier,
                    CASE WHEN tr.execute_as_principal_id=-2 THEN N'OWNER'
                         ELSE USER_NAME(tr.execute_as_principal_id) END AS execution_principal,
                    (SELECT e.type_desc,e.is_first,e.is_last FROM sys.trigger_events e WHERE e.object_id=tr.object_id
                     ORDER BY e.type_desc FOR JSON PATH, INCLUDE_NULL_VALUES) AS events
                 FROM triggers tr WHERE tr.parent_id=t.object_id ORDER BY tr.name
                 FOR JSON PATH, INCLUDE_NULL_VALUES) AS triggers
             FROM tables t ORDER BY t.name FOR JSON PATH, INCLUDE_NULL_VALUES) AS tables,
            (SELECT fk.name,OBJECT_SCHEMA_NAME(fk.parent_object_id) AS parent_schema,
                OBJECT_NAME(fk.parent_object_id) AS parent_table,
                OBJECT_SCHEMA_NAME(fk.referenced_object_id) AS referenced_schema,
                OBJECT_NAME(fk.referenced_object_id) AS referenced_table,
                fk.delete_referential_action_desc,fk.update_referential_action_desc,fk.is_disabled,fk.is_not_trusted,
                fk.is_not_for_replication,
                (SELECT COL_NAME(fc.parent_object_id,fc.parent_column_id) AS parent_column,
                    COL_NAME(fc.referenced_object_id,fc.referenced_column_id) AS referenced_column
                 FROM sys.foreign_key_columns fc WHERE fc.constraint_object_id=fk.object_id
                 ORDER BY fc.constraint_column_id FOR JSON PATH, INCLUDE_NULL_VALUES) AS columns
             FROM sys.foreign_keys fk
             WHERE fk.parent_object_id IN (SELECT object_id FROM tables)
                OR fk.referenced_object_id IN (SELECT object_id FROM tables)
             ORDER BY OBJECT_SCHEMA_NAME(fk.parent_object_id),OBJECT_NAME(fk.parent_object_id),fk.name
             FOR JSON PATH, INCLUDE_NULL_VALUES) AS foreign_keys
        FROM sys.databases d WHERE d.database_id=DB_ID()
        FOR JSON PATH, INCLUDE_NULL_VALUES, WITHOUT_ARRAY_WRAPPER
    ) AS metadata
)
SELECT LOWER(CONVERT(varchar(64),HASHBYTES('SHA2_256',metadata),2)),
    CONVERT(bit,CASE WHEN (SELECT COUNT(*) FROM tables)=5
        AND NOT EXISTS (SELECT 1 FROM triggers WHERE definition IS NULL) THEN 1 ELSE 0 END),
    DB_NAME(),ORIGINAL_LOGIN(),@qualification_grants
FROM payload;
