create table dispensation_outbox (
    dispensation_id uuid primary key references dispensation_transaction(id),
    prescription_ref varchar(128) not null,
    payload text not null,
    created_at timestamptz not null default current_timestamp,
    next_attempt_at timestamptz not null default current_timestamp,
    published_at timestamptz
);

create index dispensation_outbox_pending_idx
    on dispensation_outbox (next_attempt_at, created_at) where published_at is null;

create index dispensation_outbox_prescription_idx
    on dispensation_outbox (prescription_ref, created_at, dispensation_id) where published_at is null;
