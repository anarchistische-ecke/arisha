SET NOCOUNT ON;

-- This is a dedicated SQL login. The default public role and direct grants are
-- the only supported authorization paths for this source capability.
DECLARE @qualification_allowed TABLE (object_id int, column_id int, permission_name sysname);
INSERT @qualification_allowed
SELECT c.object_id,c.column_id,N'SELECT'
FROM sys.columns c
JOIN (VALUES
    (OBJECT_ID(N'dbo.Equip',N'U'),N'Id'),
    (OBJECT_ID(N'dbo.Node',N'U'),N'Id'),
    (OBJECT_ID(N'dbo.NodeEquip',N'U'),N'Id'),
    (OBJECT_ID(N'dbo.NodeEquip',N'U'),N'NodeId'),
    (OBJECT_ID(N'dbo.NodeEquip',N'U'),N'EquipId'),
    (OBJECT_ID(N'dbo.MeasureScheme',N'U'),N'NodeEquipId'),
    (OBJECT_ID(N'dbo.MeasureSchemeParam',N'U'),N'NodeEquipId')
) approved(object_id,column_name) ON approved.object_id=c.object_id AND approved.column_name COLLATE DATABASE_DEFAULT=c.name COLLATE DATABASE_DEFAULT;
INSERT @qualification_allowed VALUES
    (OBJECT_ID(N'dbo.NodeEquip',N'U'),0,N'INSERT'),
    (OBJECT_ID(N'dbo.NodeEquip',N'U'),0,N'DELETE');

DECLARE @qualification_grants bit=0;
IF CAST(DATABASEPROPERTYEX(DB_NAME(),N'Updateability') AS nvarchar(60))=N'READ_WRITE'
   AND SUSER_SNAME() COLLATE DATABASE_DEFAULT=ORIGINAL_LOGIN() COLLATE DATABASE_DEFAULT
   AND IS_SRVROLEMEMBER(N'sysadmin')=0
   AND IS_MEMBER(N'db_owner')=0
   AND EXISTS (SELECT 1 FROM sys.login_token WHERE type=N'SQL LOGIN' AND name COLLATE DATABASE_DEFAULT=ORIGINAL_LOGIN() COLLATE DATABASE_DEFAULT)
   AND NOT EXISTS (SELECT 1 FROM sys.login_token WHERE type=N'SERVER ROLE' AND name<>N'public')
   AND NOT EXISTS (SELECT 1 FROM sys.user_token WHERE type IN (N'ROLE',N'DATABASE ROLE',N'APPLICATION ROLE') AND name<>N'public')
   AND NOT EXISTS (
       SELECT 1 FROM sys.fn_my_permissions(NULL,N'SERVER')
       WHERE permission_name NOT IN (N'CONNECT SQL',N'VIEW ANY DATABASE'))
   AND NOT EXISTS (
       SELECT 1 FROM sys.server_permissions p
       JOIN sys.login_token token ON token.principal_id=p.grantee_principal_id
       WHERE p.state IN ('G','W')
           AND NOT (p.state='G' AND (
               (p.class_desc=N'SERVER' AND p.permission_name IN (N'CONNECT SQL',N'VIEW ANY DATABASE'))
               OR (p.class_desc=N'ENDPOINT' AND p.permission_name=N'CONNECT'))))
   AND NOT EXISTS (
       SELECT 1 FROM sys.fn_my_permissions(NULL,N'DATABASE')
       WHERE permission_name NOT IN (N'CONNECT',N'VIEW DEFINITION',N'VIEW SECURITY DEFINITION',N'VIEW PERFORMANCE DEFINITION',
           N'VIEW ANY COLUMN ENCRYPTION KEY DEFINITION',N'VIEW ANY COLUMN MASTER KEY DEFINITION'))
   AND HAS_PERMS_BY_NAME(DB_NAME(),N'DATABASE',N'VIEW DEFINITION')=1
   AND NOT EXISTS (SELECT 1 FROM sys.schemas s JOIN sys.user_token token ON token.principal_id=s.principal_id)
   AND NOT EXISTS (SELECT 1 FROM sys.objects o JOIN sys.user_token token ON token.principal_id=o.principal_id)
   AND NOT EXISTS (
       SELECT 1 FROM sys.database_permissions p
       JOIN sys.user_token token ON token.principal_id=p.grantee_principal_id
       LEFT JOIN sys.objects o ON o.object_id=p.major_id AND p.class=1
       LEFT JOIN sys.schemas s ON s.schema_id=o.schema_id
       WHERE p.state IN ('G','W')
         AND NOT (p.state='G' AND (
              (p.class=0 AND p.permission_name IN (N'CONNECT',N'VIEW DEFINITION',
                  N'VIEW ANY COLUMN ENCRYPTION KEY DEFINITION',N'VIEW ANY COLUMN MASTER KEY DEFINITION'))
              OR (p.class=1 AND EXISTS (
                  SELECT 1 FROM @qualification_allowed allowed
                  WHERE allowed.object_id=p.major_id AND allowed.column_id=p.minor_id
                      AND allowed.permission_name COLLATE DATABASE_DEFAULT=p.permission_name COLLATE DATABASE_DEFAULT))
              OR (token.name=N'public' AND p.class=1 AND p.major_id<0 AND p.minor_id=0
                    AND p.permission_name=N'SELECT')
              OR (token.name=N'public' AND p.class=1 AND p.minor_id=0 AND p.permission_name=N'EXECUTE'
                    AND o.object_id IS NOT NULL
                    AND COALESCE(HAS_PERMS_BY_NAME(QUOTENAME(s.name)+N'.'+QUOTENAME(o.name),N'OBJECT',N'EXECUTE'),1)=0))))
   AND (SELECT COUNT(*) FROM @qualification_allowed WHERE object_id IS NOT NULL)=9
   AND NOT EXISTS (
       SELECT 1 FROM @qualification_allowed a
       JOIN sys.objects o ON o.object_id=a.object_id
       JOIN sys.schemas s ON s.schema_id=o.schema_id
       LEFT JOIN sys.columns c ON c.object_id=a.object_id AND c.column_id=a.column_id
       WHERE COALESCE(CASE WHEN a.column_id=0 THEN
           HAS_PERMS_BY_NAME(QUOTENAME(s.name)+N'.'+QUOTENAME(o.name),N'OBJECT',a.permission_name)
         ELSE HAS_PERMS_BY_NAME(QUOTENAME(s.name)+N'.'+QUOTENAME(o.name),N'OBJECT',a.permission_name,c.name,N'COLUMN')
         END,0)<>1)
    SET @qualification_grants=1;
