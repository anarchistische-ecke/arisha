# Explicit fixture inventory scheduling — 4 October 2026

`InventoryFixtureScheduler` exercises automatic wider-inventory coordination in
disposable fixtures. It requires `verification & !production`, an explicit
`app.inventory.fixture-schedule.enabled=true` and a harness-supplied `Sources`
bean. There is no built-in provider. Enabling the setting without the provider
fails startup. With production active, even alongside verification and the setting,
the scheduler and all fixture writers are absent.

The provider registers one or two immutable targets: installation UUID, expected
FULL ownership epoch and a synthetic capture supplier. Startup rejects empty,
duplicate, oversized or invalid registrations. Read-only checks require a
pre-existing `SYNTHETIC_FIXTURE` installation and the exact FULL owner/epoch
before creating any timer thread. The fixture harness is trusted executable code;
these checks are not a sandbox for an arbitrary supplier. No installations are
discovered or activated automatically, and registration never performs a handoff.

Each target gets an independent daemon timer with a one-second fixed delay.
Its tick calls the internal fixture-only coordinator entry; it carries no user
session and does not manufacture an administrator identity. Public manual and
due-refresh methods retain `integrations.manage` checks. The registered epoch is
checked under the same installation and owner locks as due admission, before
attempt mutation. An ownership change therefore requires explicit registration
replacement rather than silently following a new owner.
With the later [audited recovery control](audited-inventory-handoff-2026-10-05.md),
startup also refuses PAUSED or inconsistent activation state. Due admission checks
the linked audit/control under the shared owner locks before creating an attempt.

Durable V13 admission still controls actual source calls: 60 seconds after success,
15/30/60-second failure backoff, lease recovery and publication fencing. Ticks do
not sleep through retry delays or enqueue captures. A target cannot overlap its
own tick. A blocked target does not hold the other target's timer or Spring's
shared scheduler, including the existing pilot timer. Capture uses the bounded
worker; timeout cannot release an uncooperative source's slot early. Ordinary
runtime failures produce fixed reason-code logs and leave the timer eligible for
later ticks. Raw exceptions, credentials and installation identifiers are excluded.
Shutdown rejects further ticks and interrupts timer callers without waiting for
an uncooperative source to return.

The sixty-second bound applies to source capture waiting. PostgreSQL admission
and publication keep their existing transaction semantics; this scheduler does
not claim an end-to-end database timeout, forced source cancellation or production
multi-instance driver safety. Durable leases fence publication across application
instances; local threads and source capacity bounds remain process-local.

Verification covers opt-in/missing-provider startup, registration and owner gates,
real independent timer threads, session-context isolation, non-overlap, shutdown,
failure continuation and immutable registration. A PostgreSQL regression exercises
scheduled publication, due suppression, failed capture with retained History,
backoff/recovery and changed-epoch refusal without new attempts. Full-gate evidence
and Linux source retention are recorded in the readiness plan.

This is a scheduling prerequisite, not the governed production SQL driver or an
application deployment. There is no new schema or source grant. Mapping/scope/date
projection review, audited ownership handoff/rollback, production configuration
and physical source outage/reconciliation/load evidence still gate live activation.
Wider ingestion remains disabled and Phase 1 remains unaccepted.
