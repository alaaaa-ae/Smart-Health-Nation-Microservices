create table dispensation_transaction (
    id uuid primary key,
    actor_uid varchar(64) not null,
    office_code varchar(64) not null,
    confirmed_at timestamptz not null default current_timestamp,
    request_hash char(64) not null,
    expected_lines integer not null,
    dpi_publication varchar(32) not null default 'EN_ATTENTE'
);

create table dispensation_billing_line (
    transaction_id uuid not null references dispensation_transaction(id),
    line_number integer not null,
    status varchar(32) not null,
    primary key (transaction_id, line_number)
);

