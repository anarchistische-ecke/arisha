SET NOCOUNT ON;
SET XACT_ABORT ON;
SET LOCK_TIMEOUT 3000;

DECLARE @Mode varchar(32) = '__ARISHA_ATTACHMENT_SCENARIO__';
IF @Mode NOT IN ('ADD_ROLLBACK', 'ADD_COMMIT', 'REUSE_COMMIT',
                 'SCHEME_DEPENDENCY_BLOCKED', 'PARAMETER_DEPENDENCY_BLOCKED', 'STALE_BLOCKED')
    THROW 51100, 'Unexpected attachment scenario.', 1;
IF DB_NAME() <> N'VzljotVerificationRehearsal'
 OR DATABASEPROPERTYEX(DB_NAME(), 'Updateability') <> 'READ_WRITE'
 OR NOT EXISTS (SELECT 1 FROM sys.extended_properties
    WHERE class=0 AND name=N'ArishaDisposableVerification'
      AND CONVERT(nvarchar(max),value)=N'isolated-copy-v1')
    THROW 51101, 'Expected a marked disposable clone.', 1;

DECLARE @Device int, @Destination int, @InitialCount int, @TargetBefore int, @TargetDuring int, @TargetAfter int;
DECLARE @Inserted int=0, @Removed int=0, @DestinationCount int;
DECLARE @Impersonating bit=0, @LeastPrivilege bit=0, @TargetPreserved bit=0, @DeviceState bit=0;
DECLARE @Expected binary(32), @Current binary(32), @AfterDevice binary(32);
DECLARE @OtherBefore binary(32), @SchemesBefore binary(32), @ParamsBefore binary(32), @NodesBefore binary(32);
DECLARE @OtherVerified bit, @SchemesVerified bit, @ParamsVerified bit, @NodesVerified bit;
DECLARE @Outcome varchar(24);
DECLARE @SchemeReference bit=0, @ParameterReference bit=0;

DECLARE @DependencyFixture bit=CASE WHEN @Mode IN ('SCHEME_DEPENDENCY_BLOCKED', 'PARAMETER_DEPENDENCY_BLOCKED')
                                    THEN 1 ELSE 0 END;
IF @DependencyFixture=1
    SELECT TOP (1) @Device = candidate.EquipId
    FROM dbo.NodeEquip candidate
    CROSS APPLY (SELECT
        CASE WHEN EXISTS (SELECT 1 FROM dbo.NodeEquip link
            JOIN dbo.MeasureScheme s ON s.NodeEquipId=link.Id WHERE link.EquipId=candidate.EquipId)
            THEN 1 ELSE 0 END AS HasScheme,
        CASE WHEN EXISTS (SELECT 1 FROM dbo.NodeEquip link
            JOIN dbo.MeasureSchemeParam p ON p.NodeEquipId=link.Id WHERE link.EquipId=candidate.EquipId)
            THEN 1 ELSE 0 END AS HasParameter
    ) dependency
    WHERE (dependency.HasScheme=1 AND dependency.HasParameter=0 AND @Mode='SCHEME_DEPENDENCY_BLOCKED')
       OR (dependency.HasScheme=0 AND dependency.HasParameter=1 AND @Mode='PARAMETER_DEPENDENCY_BLOCKED')
    ORDER BY candidate.Id;
ELSE
    SELECT TOP (1) @Device = e.Id FROM dbo.Equip e
    WHERE (SELECT COUNT(*) FROM dbo.NodeEquip link WHERE link.EquipId=e.Id)<=1
      AND NOT EXISTS (SELECT 1 FROM dbo.NodeEquip link
          WHERE link.EquipId=e.Id AND (
              EXISTS (SELECT 1 FROM dbo.MeasureScheme s WHERE s.NodeEquipId=link.Id)
              OR EXISTS (SELECT 1 FROM dbo.MeasureSchemeParam p WHERE p.NodeEquipId=link.Id)))
    ORDER BY e.Id;

IF @Device IS NULL THROW 51102, 'Expected eligible attachment fixture equipment.', 1;

-- Seed superseded links on the disposable copy only. No scheme or node is created.
IF @DependencyFixture=0
BEGIN
    SET @InitialCount=(SELECT COUNT(*) FROM dbo.NodeEquip WHERE EquipId=@Device);
    INSERT dbo.NodeEquip (NodeId,EquipId)
        SELECT TOP (2-@InitialCount) n.Id,@Device FROM dbo.Node n
        WHERE NOT EXISTS (SELECT 1 FROM dbo.NodeEquip link WHERE link.NodeId=n.Id AND link.EquipId=@Device)
        ORDER BY n.Id;
    IF (SELECT COUNT(*) FROM dbo.NodeEquip WHERE EquipId=@Device)<>2
        THROW 51103, 'Expected exactly two superseded fixture links.', 1;
END;

SELECT TOP (1) @Destination=n.Id FROM dbo.Node n
WHERE NOT EXISTS (SELECT 1 FROM dbo.NodeEquip link WHERE link.NodeId=n.Id AND link.EquipId=@Device)
ORDER BY n.Id;
IF @Destination IS NULL THROW 51104, 'Expected an existing unused destination node.', 1;
IF @Mode='REUSE_COMMIT'
    INSERT dbo.NodeEquip (NodeId,EquipId) VALUES (@Destination,@Device);

SELECT @TargetBefore=Id FROM dbo.NodeEquip WHERE EquipId=@Device AND NodeId=@Destination;
SET @Expected=HASHBYTES('SHA2_256',(SELECT Id,NodeId FROM dbo.NodeEquip WHERE EquipId=@Device ORDER BY Id FOR JSON PATH));
SET @OtherBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.NodeEquip WHERE EquipId<>@Device ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES));
SET @SchemesBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.MeasureScheme ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES));
SET @ParamsBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.MeasureSchemeParam ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES));
SET @NodesBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.Node ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES));

BEGIN TRY
    BEGIN TRANSACTION;
    EXECUTE AS USER=N'arisha_attachment_fixture';
    SET @Impersonating=1;
    IF HAS_PERMS_BY_NAME('dbo.NodeEquip','OBJECT','INSERT')=1
       AND HAS_PERMS_BY_NAME('dbo.NodeEquip','OBJECT','DELETE')=1
       AND HAS_PERMS_BY_NAME('dbo.NodeEquip','OBJECT','UPDATE')=0
       AND HAS_PERMS_BY_NAME('dbo.Node','OBJECT','INSERT')=0
       AND HAS_PERMS_BY_NAME('dbo.MeasureScheme','OBJECT','DELETE')=0
       AND HAS_PERMS_BY_NAME('dbo.MeasureSchemeParam','OBJECT','UPDATE')=0
        SET @LeastPrivilege=1;
    IF @LeastPrivilege<>1 THROW 51108, 'Unexpected attachment fixture grants.', 1;

    IF NOT EXISTS (SELECT 1 FROM dbo.Node WITH (UPDLOCK,HOLDLOCK) WHERE Id=@Destination)
        THROW 51109, 'Destination node is unavailable.', 1;
    SET @Current=HASHBYTES('SHA2_256',(SELECT Id,NodeId FROM dbo.NodeEquip WITH (UPDLOCK,HOLDLOCK)
        WHERE EquipId=@Device ORDER BY Id FOR JSON PATH));

    IF @Current IS NULL OR @Current<>CASE WHEN @Mode='STALE_BLOCKED'
                                        THEN HASHBYTES('SHA2_256',N'other expected attachment state') ELSE @Expected END
        SET @Outcome='STALE_BLOCKED';
    ELSE
    BEGIN
        IF EXISTS (SELECT 1 FROM dbo.NodeEquip link JOIN dbo.MeasureScheme s WITH (UPDLOCK,HOLDLOCK)
            ON s.NodeEquipId=link.Id WHERE link.EquipId=@Device AND link.NodeId<>@Destination)
            SET @SchemeReference=1;
        IF EXISTS (SELECT 1 FROM dbo.NodeEquip link JOIN dbo.MeasureSchemeParam p WITH (UPDLOCK,HOLDLOCK)
            ON p.NodeEquipId=link.Id WHERE link.EquipId=@Device AND link.NodeId<>@Destination)
            SET @ParameterReference=1;
        IF @SchemeReference=1 OR @ParameterReference=1 SET @Outcome='DEPENDENCY_BLOCKED';
    END;
    IF @Outcome IS NULL
    BEGIN
        IF @Mode NOT IN ('ADD_ROLLBACK', 'ADD_COMMIT', 'REUSE_COMMIT')
            THROW 51105, 'Refusal scenario unexpectedly reached mutation.', 1;
        IF NOT EXISTS (SELECT 1 FROM dbo.NodeEquip WITH (UPDLOCK,HOLDLOCK)
            WHERE EquipId=@Device AND NodeId=@Destination)
        BEGIN
            INSERT dbo.NodeEquip (NodeId,EquipId) VALUES (@Destination,@Device);
            SET @Inserted=@@ROWCOUNT;
        END;
        DELETE FROM dbo.NodeEquip WHERE EquipId=@Device AND NodeId<>@Destination;
        SET @Removed=@@ROWCOUNT;
        IF (SELECT COUNT(*) FROM dbo.NodeEquip WHERE EquipId=@Device)<>1
           OR NOT EXISTS (SELECT 1 FROM dbo.NodeEquip WHERE EquipId=@Device AND NodeId=@Destination
               AND (@TargetBefore IS NULL OR Id=@TargetBefore))
            THROW 51106, 'Affected device does not have the verified destination.', 1;
        SELECT @TargetDuring=Id FROM dbo.NodeEquip WHERE EquipId=@Device AND NodeId=@Destination;
        SET @Outcome=CASE WHEN @Mode='ADD_ROLLBACK' THEN 'ROLLED_BACK' ELSE 'COMMITTED' END;
    END;

    REVERT;
    SET @Impersonating=0;
    SET @OtherVerified=CASE WHEN @OtherBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.NodeEquip
        WHERE EquipId<>@Device ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)) THEN 1 ELSE 0 END;
    SET @SchemesVerified=CASE WHEN @SchemesBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.MeasureScheme
        ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)) THEN 1 ELSE 0 END;
    SET @ParamsVerified=CASE WHEN @ParamsBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.MeasureSchemeParam
        ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)) THEN 1 ELSE 0 END;
    SET @NodesVerified=CASE WHEN @NodesBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.Node
        ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)) THEN 1 ELSE 0 END;
    IF @OtherVerified<>1 OR @SchemesVerified<>1 OR @ParamsVerified<>1 OR @NodesVerified<>1
        THROW 51107, 'Attachment attempt changed protected source rows.', 1;
    IF @Outcome='COMMITTED' COMMIT TRANSACTION;
    ELSE ROLLBACK TRANSACTION;

    SELECT @TargetAfter=Id FROM dbo.NodeEquip WHERE EquipId=@Device AND NodeId=@Destination;
    SET @DestinationCount=(SELECT COUNT(*) FROM dbo.NodeEquip WHERE EquipId=@Device AND NodeId=@Destination);
    SET @AfterDevice=HASHBYTES('SHA2_256',(SELECT Id,NodeId FROM dbo.NodeEquip WHERE EquipId=@Device ORDER BY Id FOR JSON PATH));
    SET @TargetPreserved=CASE WHEN @Outcome='COMMITTED' AND @TargetDuring=@TargetAfter THEN 1
        WHEN @Outcome<>'COMMITTED' AND (@TargetBefore=@TargetAfter OR (@TargetBefore IS NULL AND @TargetAfter IS NULL)) THEN 1
        ELSE 0 END;
    SET @DeviceState=CASE WHEN @Outcome='COMMITTED'
            AND (SELECT COUNT(*) FROM dbo.NodeEquip WHERE EquipId=@Device)=1 AND @DestinationCount=1 THEN 1
        WHEN @Outcome<>'COMMITTED' AND @Expected=@AfterDevice THEN 1 ELSE 0 END;
    SET @OtherVerified=CASE WHEN @OtherBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.NodeEquip
        WHERE EquipId<>@Device ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)) THEN 1 ELSE 0 END;
    SET @SchemesVerified=CASE WHEN @SchemesBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.MeasureScheme
        ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)) THEN 1 ELSE 0 END;
    SET @ParamsVerified=CASE WHEN @ParamsBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.MeasureSchemeParam
        ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)) THEN 1 ELSE 0 END;
    SET @NodesVerified=CASE WHEN @NodesBefore=HASHBYTES('SHA2_256',(SELECT * FROM dbo.Node
        ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)) THEN 1 ELSE 0 END;

    SELECT @Mode AS mode,@Outcome AS outcome,@Inserted AS inserted,@Removed AS removed,
        @DestinationCount AS destinationCount,@TargetPreserved AS targetIdentityPreserved,
        @DeviceState AS deviceStateVerified,@OtherVerified AS unrelatedAttachmentsPreserved,
        @SchemesVerified AS schemesPreserved,@ParamsVerified AS parametersPreserved,
        @NodesVerified AS nodesPreserved,@LeastPrivilege AS leastPrivilegeVerified,
        @SchemeReference AS dependentSchemeFound,@ParameterReference AS dependentParameterFound,
        CONVERT(bit,CASE WHEN @@TRANCOUNT=0 THEN 1 ELSE 0 END) AS verifiedAfterTransaction
    FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
END TRY
BEGIN CATCH
    IF @Impersonating=1 REVERT;
    IF @@TRANCOUNT>0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
