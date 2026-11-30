create table account (
    id uuid primary key,
    balance numeric(18,2) not null check (balance >= 0)
);

create table transfer (
    id uuid primary key,
    request_key varchar(100) not null unique,
    source_id uuid not null references account(id),
    destination_id uuid not null references account(id),
    amount numeric(18,2) not null check (amount > 0),
    created_at timestamp with time zone not null,
    check (source_id <> destination_id)
);

create index transfer_source_history on transfer (source_id, created_at desc, id desc);
create index transfer_destination_history on transfer (destination_id, created_at desc, id desc);
