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

Continue using the established workbook, Vzljot desktop and reporting
workflows for capabilities beyond the accepted Arisha scope. Consult the
readiness plan before treating a deployed pilot as a departmental replacement.
[Current readiness plan](16-readiness-and-completion-plan.md)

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
owner, escalation destination and support availability before departmental
handover. Have department representatives sign off the relevant scenarios
using assigned test accounts and an agreed test scope. Save the date, role,
scenario, expected and observed result, and any open issue. Record a real alert
receipt and recovery exercise separately from application and browser tests.
[Phase acceptance and scenarios](07-delivery-and-verification.md)
