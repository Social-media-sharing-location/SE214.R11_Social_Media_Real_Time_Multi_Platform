-- Decision and durable work are committed together. Each pending Post is then
-- handled in its own transaction, in created_at/id order (D-06).
alter table place_proposals add column decided_by varchar(255);
alter table posts add column discard_reason text;

create table proposal_post_jobs (
    proposal_id varchar(255) primary key references place_proposals(id),
    decision varchar(16) not null check (decision in ('APPROVE', 'REJECT')),
    place_id varchar(255) references places(id),
    actor_id varchar(255) not null,
    reason text,
    created_at timestamp with time zone not null default current_timestamp,
    completed_at timestamp with time zone,
    check ((decision = 'APPROVE') = (place_id is not null)),
    check (decision <> 'REJECT' or reason is not null)
);
create index idx_proposal_post_jobs_pending on proposal_post_jobs(created_at, proposal_id)
    where completed_at is null;
