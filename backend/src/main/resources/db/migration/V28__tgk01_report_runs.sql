create table report_run (
    id               uuid primary key,
    profile_id       uuid not null references report_profile(id),
    requested_by     uuid not null references app_user(id),
    request_key      varchar(120) not null,
    request_sha256   char(64) not null,
    inputs_json      text not null,
    inputs_sha256    char(64) not null,
    total_items      integer not null,
    state            varchar(16) not null,
    claim_token      uuid,
    queued_at        timestamptz not null,
    started_at       timestamptz,
    finished_at      timestamptz,
    lease_until      timestamptz,
    error_code       varchar(80),
    constraint report_run_request_key_unique unique (requested_by, request_key),
    constraint report_run_request_sha256_chk check (request_sha256 ~ '^[0-9a-f]{64}$'),
    constraint report_run_inputs_sha256_chk check (inputs_sha256 ~ '^[0-9a-f]{64}$'),
    constraint report_run_inputs_json_len_chk check (octet_length(inputs_json) between 1 and 1048576),
    constraint report_run_total_items_chk check (total_items between 1 and 200),
    constraint report_run_state_chk check (state in ('QUEUED','RUNNING','SUCCEEDED','PARTIAL','FAILED','CANCELLED')),
    constraint report_run_running_chk check (
        state <> 'RUNNING'
        or (claim_token is not null and started_at is not null and lease_until is not null)
    ),
    constraint report_run_non_running_chk check (
        state = 'RUNNING'
        or (claim_token is null and lease_until is null)
    ),
    constraint report_run_terminal_finished_chk check (
        state in ('SUCCEEDED','PARTIAL','FAILED','CANCELLED')
        = (finished_at is not null)
    )
);

create index report_run_owner_recent_idx
    on report_run (requested_by, queued_at desc, id desc);

create index report_run_queue_idx
    on report_run (queued_at, id)
    where state = 'QUEUED';

create index report_run_lease_idx
    on report_run (lease_until)
    where state = 'RUNNING';

create function report_run_immutable_guard() returns trigger
language plpgsql as $$
begin
    if new.id is distinct from old.id
        or new.profile_id is distinct from old.profile_id
        or new.requested_by is distinct from old.requested_by
        or new.request_key is distinct from old.request_key
        or new.request_sha256 is distinct from old.request_sha256
        or new.inputs_json is distinct from old.inputs_json
        or new.inputs_sha256 is distinct from old.inputs_sha256
        or new.total_items is distinct from old.total_items
        or new.queued_at is distinct from old.queued_at then
        raise exception 'report_run immutable fields cannot be updated'
            using errcode = 'check_violation';
    end if;
    return new;
end;
$$;

create trigger report_run_immutable_guard
    before update on report_run
    for each row execute function report_run_immutable_guard();

create table report_run_artifact (
    id            uuid primary key,
    run_id        uuid not null unique references report_run(id),
    relative_path varchar(200) not null unique,
    filename      varchar(160) not null,
    size_bytes    bigint not null,
    sha256        char(64) not null,
    created_at    timestamptz not null,
    retain_until  timestamptz not null,
    expired_at    timestamptz,
    constraint report_run_artifact_size_bytes_chk check (size_bytes >= 0),
    constraint report_run_artifact_sha256_chk check (sha256 ~ '^[0-9a-f]{64}$'),
    constraint report_run_artifact_retain_chk check (retain_until > created_at)
);

create function report_run_artifact_expiration_guard() returns trigger
language plpgsql as $$
begin
    if old.expired_at is not null or new.expired_at is null
        or new.expired_at < old.retain_until or clock_timestamp() < old.retain_until
        or (to_jsonb(new) - 'expired_at') is distinct from (to_jsonb(old) - 'expired_at')
    then raise exception 'report_run artifact is immutable except after expiration'; end if;
    return new;
end;
$$;

create trigger report_run_artifact_expiration_guard
    before update on report_run_artifact
    for each row execute function report_run_artifact_expiration_guard();
