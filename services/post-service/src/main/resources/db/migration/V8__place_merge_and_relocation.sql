-- SE214-56: retain source Place ids as resolvable records after merge/relocation.
alter table places add column merged_into_place_id varchar(255) references places(id);
alter table places add column relocated_to_place_id varchar(255) references places(id);
alter table places add constraint ck_places_not_merged_into_self
    check (merged_into_place_id is null or merged_into_place_id <> id);
alter table places add constraint ck_places_not_relocated_to_self
    check (relocated_to_place_id is null or relocated_to_place_id <> id);

create index idx_places_merged_into on places(merged_into_place_id) where merged_into_place_id is not null;
create index idx_places_relocated_to on places(relocated_to_place_id) where relocated_to_place_id is not null;

create table place_change_audit (
    id bigserial primary key,
    actor_id varchar(255) not null,
    action varchar(16) not null check (action in ('MERGE', 'RELOCATE')),
    source_place_id varchar(255) not null,
    target_place_id varchar(255) not null,
    reason text not null,
    request_key varchar(128) not null,
    metadata jsonb not null default '{}'::jsonb,
    created_at timestamp with time zone not null default current_timestamp,
    constraint ck_place_change_not_self check (source_place_id <> target_place_id),
    constraint uq_place_change_request unique (actor_id, action, request_key)
);

create index idx_place_change_audit_source on place_change_audit(source_place_id, created_at desc);
create index idx_place_change_audit_target on place_change_audit(target_place_id, created_at desc);
