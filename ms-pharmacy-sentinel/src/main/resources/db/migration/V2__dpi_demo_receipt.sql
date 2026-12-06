create table dpi_demo_receipt (
    dispensation_id uuid primary key,
    quantity integer not null check (quantity between 1 and 2),
    consumed_at timestamptz not null default current_timestamp
);
