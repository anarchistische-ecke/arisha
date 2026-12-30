# Arisha staff and support guide

## Staff workflows

1. Open the service and sign in with your assigned account. Change a temporary
   password when prompted. On a shared computer, use **Выйти из системы** before
   leaving. The sign-in page links to service status. [Arisha](https://arisha.188-143-156-30.sslip.io/)
2. Use search, **Адреса и УУТЭ** or **Приборы** to find a record. Verify the address
   and calculator serial before acting. Distinct Vzljot attachments are shown
   separately. Use **Показания** from a device card for covered pilot records.
   The period end in the readings screen is exclusive and dates are Moscow
   time. Empty values and missing hours have different meanings. A historical
   reading period can be fetched recently.
3. Set the device filters or select the specific devices before exporting.
   Use the export jobs tray for background workbook jobs. Download the
   completed workbook from your job, and retain the filter or selection
   details if a result needs review.
4. Staff with edit access can update a confirmed УУТЭ operational profile and
   give the reason for the change. If the profile changed while you were
   editing, compare the new stored values with your draft before submitting
   again. Keep both versions available during the comparison.
5. In **Неисправности**, open the relevant address or equipment record, record
   the issue and set the priority and responsible person. Add work under
   **Журнал работ и комментарии**. Use the permitted status transitions and
   record the resolution before closing the issue. Check **История состояний**
   or **История** for the recorded change.
6. Report managers can choose **Фоновые задания → Тип задания → Сравнения TGK01**
   to check their manual and scheduled runs. Use **Готовы частично** to find
   incomplete reports. If you have download access, open **Скачать ZIP** and
   check the manifest for missing files. **Отменить** stops an active run.
   Browsing history works even when new comparisons are disabled.

Continue using the established workbook, Vzljot desktop and reporting
workflows for capabilities beyond the accepted Arisha scope. Consult the
readiness plan before treating a deployed pilot as a departmental replacement.
[Current readiness plan](16-readiness-and-completion-plan.md)

### Find units that need attention

In **Адреса и УУТЭ**, open **Дополнительные фильтры**. Combine ЖЭС or РСО
with **Состояние УУТЭ**, **Готовность к вводу**, **Состояние связи** and
**Неисправности**, then choose **Применить фильтры**. **Не указано** finds a
missing current value, including units without an operational profile. A
retired dictionary value remains searchable. Historical spreadsheet text
does not supply a current value.

**Есть открытые** includes open, planned, in-progress and blocked issues.
**Нет открытых** also includes units without issues. Choose an exact state to
find units with at least one such issue. Each unit appears once. Sort by
**Числу открытых неисправностей** and choose **По убыванию** to see the
largest open workloads first. Save the filters and order in **Личные
представления**. **Группы столбцов** controls the **Состояние и связь** group.

## Administrator workflows

- In account administration, assign the role for the person's duties. Use the
  account audit to verify creation, role changes and access revocation. Share
  temporary credentials privately and verify first-login password rotation.
  [Account administration and recovery](../deploy/HARDENING.md#account-administration-recovery-check)
- Use the controlled operational and issue dictionaries. Review whether an
  existing code is still in use before disabling it. Historical records keep
  their old values.
- Review **Интеграции** for the full inventory and pilot-reading lanes. Note each
  lane's mode, last successful refresh and current reason. Administrative
  operational monitoring shows the export queue and delivery attempts.
  [Staff refresh health](workspace/staff-refresh-health-2026-11-06.md)
- Apply only reviewed workbook bindings through the staged import workflow,
  with the retained source, row approvals, current FULL publication and backup
  checks. Record the import receipt and verify the resulting register and
  History. [Reviewed baseline import](workspace/reviewed-uute-baseline-import-2026-11-04.md)

## On-call diagnosis

| Symptom | First checks and escalation |
| --- | --- |
| Site or sign-in unavailable | Check the public status and readiness endpoint. On Linux, compare the application, proxy and PostgreSQL container health and inspect the private monitor for fixed codes. For a certificate error, verify the URL and certificate chain with the operator before using the service. |
| Inventory or readings stale | Check both refresh lanes, their last success and the current FULL owner epoch. A deliberate FULL pause may hold pilot reading publication until a matching FULL generation is available. If timeouts persist with active scheduling, correlate the sanitized failure time with the SQL Server and network owners. |
| Exports pending or failing | Check worker health, the failed job's safe reason and artifact-volume readiness. Preserve the job ID and time for the deployment operator. |
| Backup warning | Check the most recent Linux encrypted archive, checksum verification, available space and backup log. Before using a recovery point, confirm its evidence, restore scope and supported image. |
| Data differs from the workbook or desktop | Record the address/device or issue identifier, time range and view where shown. Escalate mapping or source questions with the restricted reconciliation evidence. Route conflicting profile or issue edits through the application's history and version-conflict workflow. |

Record the Moscow time, affected workflow, error code or correlation ID, and
the last known good result. Keep credentials and full worksheets out of general
support reports. Use the live operator and source-control runbooks to inspect
the deployment, exercise recovery and change runtime switches.
[Linux hardening and recovery](../deploy/HARDENING.md) ·
[FULL inventory control and rollback](../deploy/INVENTORY.md) ·
[Read-only pilot procedures](../deploy/PILOT.md)

## Handover evidence

Record the responsible administrator, Linux recovery operator, SQL Server
owner, Google workbook owner, Report Manager, alert recipient and support
availability before departmental handover. Department representatives use
assigned test accounts and an agreed set of records. For each check, retain the
date, app version, environment, role, expected and observed result, a restricted
evidence reference and any open issue. Record the person who accepted the result.
Copy the [Russian acceptance form](workspace/department-acceptance-ru.md) to
restricted storage for the ten [departmental scenarios](07-delivery-and-verification.md#9-acceptance-scenario-catalogue).
Keep each reporting cycle and each retest separate. Only the blank form belongs in Git.

| Who | What to demonstrate |
| --- | --- |
| Viewer | Open Arisha on a staff browser, check that HTTPS is trusted, find the agreed УУТЭ, and match the address, device and history to the reference. Check an allowed pilot reading period and open an XLSX generated from the agreed device selection. |
| Operator | On approved test records, edit an operational profile with a reason and verify History. Create an issue, record work, block and resume it, then resolve it with verification. Confirm a stale edit is reported for review and that the saved value remains visible. |
| Administrator and SQL Server owner | In **Состояние интеграций**, explain FULL and pilot mode, last success and current reason. In an approved exercise, use the authenticated FULL pause and confirm that the owner epoch advances and the last published inventory remains readable. Resume, confirm a fresh generation at the new epoch and check the pilot lane separately. [Inventory control procedure](../deploy/INVENTORY.md#pause-compatible-rollback-and-reviewed-replacement) |
| Workbook owner and ordinary editor | On the approved staging copy, exercise edit capture, intake, a stale-version conflict and recovery after a missed trigger. Save the audited decision and checkpoint. [Sheets staging procedure](workspace/sheets-edit-capture-2026-11-29.md#check-staging-behavior) |
| Report Manager | Run both generators on the same retained inputs for two approved production cycles. Compare file names, bytes and item outcomes, then get every difference reviewed before retirement of the legacy generator. [TGK01 cycle evidence](discovery/tgk01-cycle-evidence.md) |
| Linux recovery operator and alert recipient | Restore the agreed recovery point on the replacement host, open it from a staff browser over trusted HTTPS and verify representative retained records and exports. Exercise incident and recovery delivery and record receipt by the intended person. [Restore drills](../deploy/HARDENING.md#restore-drills) · [Remote host alerts](../deploy/HARDENING.md#remote-host-alerts) |

Use the approved staging or recovery environment for mutation and outage
scenarios. For reassignment and bulk execution, record the separate source
approval and the reviewed scope alongside the acceptance result.

## Credential rotation

Record the credential owner, affected services, time of change and
verification result in restricted support evidence. Share replacement
credentials through the approved private channel.

- **Staff and administrators.** Use the personal password-change flow or the
  audited administrator reset. Verify first sign-in with the replacement
  password and revocation of the previous session.
  [Account procedure](../deploy/HARDENING.md#account-administration-recovery-check)
- **PostgreSQL service roles.** Coordinate with the database owner and stop
  the app in the approved maintenance window. Update the private runtime and
  migration credentials and run the tested role provisioner. Recreate the app
  to open new database connections. Verify that fresh connections accept both
  replacements, reject both old credentials and preserve the runtime role's
  audit restrictions. Check trusted readiness and the affected refresh or job.
  [Database roles](../deploy/HARDENING.md#existing-installation-upgrade) ·
  [V39 rotation rehearsal](../deploy/homeserver.md#5-december-2026--standalone-v39-recovery-and-credential-rotation)
- **SQL Server connections.** Coordinate the private connection change with the
  SQL Server owner. Verify the affected refresh or job and recheck the role
  boundary after the change.
- **Sheets runners.** Pause the affected staging job, coordinate the
  replacement Google credential or application runner token with its owner,
  then run once against the approved copy. Verify fresh reconciliation or the
  unchanged intake anchor followed by the next event before restoring the
  schedule. [Intake runner](workspace/sheets-edit-capture-2026-11-29.md#poll-the-staging-event-log-each-minute) ·
  [Reconciliation runner](workspace/sheets-edit-capture-2026-11-29.md#schedule-staging-reconciliation)
- **Alert delivery.** Coordinate the token change with the receiver owner.
  Preserve the host sender checkpoint and test durable receipt and deduplication
  with the intended recipient before relying on escalation.
  [Remote host alerts](../deploy/HARDENING.md#remote-host-alerts)
