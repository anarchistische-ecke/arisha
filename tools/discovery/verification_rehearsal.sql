SET NOCOUNT ON;
SET XACT_ABORT ON;

IF '$(CommitMode)' NOT IN ('0', '1')
    THROW 51002, 'CommitMode must be 0 or 1.', 1;
DECLARE @Commit bit = CONVERT(bit, '$(CommitMode)');
DECLARE @Id int, @RowVersion int, @Target date;
DECLARE @OrigLastChecking datetime, @OrigNextChecking datetime, @OrigEditTime datetime;
DECLARE @OrigEditUser int;
DECLARE @PriorMarker nvarchar(max), @CurrentMarker nvarchar(max), @FinalMarker nvarchar(max);
DECLARE @StaleRows int = 0, @StaleDateRows int = 0, @AppliedRows int = 0;
DECLARE @RowVersionChanged bit = 0, @EditTimeChanged bit = 0, @EditUserChanged bit = 0;
DECLARE @MarkerVerified bit = 0, @VerifiedAfter bit = 0;
DECLARE @Impersonating bit = 0;
DECLARE @wrongVersion bigint;

BEGIN TRY
    IF DB_NAME() <> N'VzljotVerificationRehearsal'
        OR DATABASEPROPERTYEX(DB_NAME(), 'Updateability') <> 'READ_WRITE'
        THROW 51000, 'Unexpected database.', 1;
    IF (SELECT COUNT(*) FROM sys.extended_properties
        WHERE class = 0 AND name = N'ArishaDisposableVerification'
          AND CONVERT(nvarchar(max), value) = N'isolated-copy-v1') <> 1
        THROW 51001, 'Missing disposable-clone marker.', 1;
    BEGIN TRANSACTION;

    EXECUTE AS USER = N'arisha_verification_fixture';
    SET @Impersonating = 1;
    SELECT TOP (1)
        @Id = Id,
        @RowVersion = RowVersion,
        @OrigLastChecking = TimeLastChecking,
        @OrigNextChecking = TimeNextChecking,
        @OrigEditTime = TimeLastEditUtc,
        @OrigEditUser = UserIdLastEdit
    FROM dbo.Equip WITH (UPDLOCK, HOLDLOCK)
    WHERE TimeNextChecking IS NOT NULL
      AND YEAR(TimeNextChecking) BETWEEN 1900 AND 2090
    ORDER BY Id;

    REVERT;
    SET @Impersonating = 0;

    IF @Id IS NULL
        THROW 51003, 'No candidate Equip row.', 1;

    SET @Target = DATEADD(day, 1, CONVERT(date, @OrigNextChecking));
    SET @StaleRows = 0;
    SET @AppliedRows = 0;

    SELECT @PriorMarker = (
        SELECT Operation, SessionId, [Time], Properties
        FROM dbo.SystemDataEvent
        WHERE TableId = N'Equip' AND ObjectId = @Id
        FOR JSON PATH, WITHOUT_ARRAY_WRAPPER);

    EXECUTE AS USER = N'arisha_verification_fixture';
    SET @Impersonating = 1;

    IF COALESCE(HAS_PERMS_BY_NAME('dbo.Equip', 'OBJECT', 'UPDATE', 'TimeLastChecking', 'COLUMN'), -1) <> 1
        OR COALESCE(HAS_PERMS_BY_NAME('dbo.Equip', 'OBJECT', 'UPDATE', 'TimeNextChecking', 'COLUMN'), -1) <> 1
        OR COALESCE(HAS_PERMS_BY_NAME('dbo.Equip', 'OBJECT', 'UPDATE', 'RowVersion', 'COLUMN'), -1) <> 0
        OR COALESCE(HAS_PERMS_BY_NAME('dbo.Equip', 'OBJECT', 'UPDATE', 'Name', 'COLUMN'), -1) <> 0
        OR COALESCE(HAS_PERMS_BY_NAME('dbo.Equip', 'OBJECT', 'SELECT', 'Password', 'COLUMN'), -1) <> 0
        THROW 51004, 'Unexpected fixture permissions.', 1;

    SET @wrongVersion = CONVERT(bigint, @RowVersion) + 1;

    UPDATE dbo.Equip
    SET TimeLastChecking = COALESCE(TimeNextChecking, TimeLastChecking),
        TimeNextChecking = @Target
    WHERE Id = @Id AND RowVersion = @wrongVersion;
    SET @StaleRows = @@ROWCOUNT;
    IF @StaleRows <> 0
        THROW 51005, 'Stale-guard update was not blocked.', 1;

    UPDATE dbo.Equip
    SET TimeLastChecking = COALESCE(TimeNextChecking, TimeLastChecking),
        TimeNextChecking = @Target
    WHERE Id = @Id AND RowVersion = @RowVersion AND TimeNextChecking = @Target;
    SET @StaleDateRows = @@ROWCOUNT;
    IF @StaleDateRows <> 0
        THROW 51013, 'Stale-date update was not blocked.', 1;

    UPDATE dbo.Equip
    SET TimeLastChecking = COALESCE(TimeNextChecking, TimeLastChecking),
        TimeNextChecking = @Target
    WHERE Id = @Id
      AND RowVersion = @RowVersion
      AND ((TimeLastChecking = @OrigLastChecking) OR (TimeLastChecking IS NULL AND @OrigLastChecking IS NULL))
      AND ((TimeNextChecking = @OrigNextChecking) OR (TimeNextChecking IS NULL AND @OrigNextChecking IS NULL));
    SET @AppliedRows = @@ROWCOUNT;
    IF @AppliedRows <> 1
        THROW 51006, 'Guarded update did not apply exactly one row.', 1;

    REVERT;
    SET @Impersonating = 0;

    IF NOT EXISTS (SELECT 1 FROM dbo.Equip
        WHERE Id = @Id
          AND TimeLastChecking = ISNULL(@OrigNextChecking, @OrigLastChecking)
          AND TimeNextChecking = @Target)
        THROW 51007, 'In-transaction dates are incorrect.', 1;

    IF NOT EXISTS (SELECT 1 FROM dbo.SystemDataEvent
        WHERE TableId = N'Equip' AND ObjectId = @Id
          AND Operation = 1 AND SessionId = @@SPID)
        THROW 51008, 'SystemDataEvent marker not updated.', 1;
    SELECT @CurrentMarker = (
        SELECT Operation, SessionId, [Time], Properties
        FROM dbo.SystemDataEvent WHERE TableId = N'Equip' AND ObjectId = @Id
        FOR JSON PATH, WITHOUT_ARRAY_WRAPPER);
    IF NOT EXISTS (SELECT @CurrentMarker EXCEPT SELECT @PriorMarker)
        THROW 51014, 'Expected the target marker to change.', 1;
    SET @MarkerVerified = 1;

    SELECT @RowVersionChanged = CASE WHEN EXISTS (
        SELECT RowVersion FROM dbo.Equip WHERE Id = @Id
        EXCEPT SELECT @RowVersion) THEN 1 ELSE 0 END;
    SELECT @EditTimeChanged = CASE WHEN EXISTS (
        SELECT TimeLastEditUtc FROM dbo.Equip WHERE Id = @Id
        EXCEPT SELECT @OrigEditTime) THEN 1 ELSE 0 END;
    SELECT @EditUserChanged = CASE WHEN EXISTS (
        SELECT UserIdLastEdit FROM dbo.Equip WHERE Id = @Id
        EXCEPT SELECT @OrigEditUser) THEN 1 ELSE 0 END;

    IF @Commit = 0
    BEGIN
        ROLLBACK TRANSACTION;
        IF NOT EXISTS (SELECT 1 FROM dbo.Equip
            WHERE Id = @Id
              AND ((TimeLastChecking = @OrigLastChecking) OR (TimeLastChecking IS NULL AND @OrigLastChecking IS NULL))
              AND ((TimeNextChecking = @OrigNextChecking) OR (TimeNextChecking IS NULL AND @OrigNextChecking IS NULL)))
            THROW 51009, 'Rollback did not restore original dates.', 1;
        SELECT @FinalMarker = (
            SELECT Operation, SessionId, [Time], Properties
            FROM dbo.SystemDataEvent WHERE TableId = N'Equip' AND ObjectId = @Id
            FOR JSON PATH, WITHOUT_ARRAY_WRAPPER);
        IF EXISTS (SELECT @FinalMarker EXCEPT SELECT @PriorMarker)
            THROW 51010, 'Rollback did not restore marker.', 1;
        SET @VerifiedAfter = 1;
    END
    ELSE
    BEGIN
        COMMIT TRANSACTION;
        IF NOT EXISTS (SELECT 1 FROM dbo.Equip
            WHERE Id = @Id AND TimeLastChecking = ISNULL(@OrigNextChecking, @OrigLastChecking) AND TimeNextChecking = @Target)
            THROW 51011, 'Commit did not persist new dates.', 1;
        IF NOT EXISTS (SELECT 1 FROM dbo.SystemDataEvent
            WHERE TableId = N'Equip' AND ObjectId = @Id AND Operation = 1 AND SessionId = @@SPID)
            THROW 51012, 'Commit did not persist valid marker.', 1;
        SET @VerifiedAfter = 1;
    END

    SELECT @Commit AS commitMode, @StaleRows AS staleRows, @StaleDateRows AS staleDateRows, @AppliedRows AS appliedRows,
           @RowVersionChanged AS rowVersionChanged, @EditTimeChanged AS editTimeChanged,
           @EditUserChanged AS editUserChanged, @MarkerVerified AS markerVerified,
           @VerifiedAfter AS verifiedAfterTransaction
    FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
END TRY
BEGIN CATCH
    IF @Impersonating = 1 REVERT;
    IF XACT_STATE() <> 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
