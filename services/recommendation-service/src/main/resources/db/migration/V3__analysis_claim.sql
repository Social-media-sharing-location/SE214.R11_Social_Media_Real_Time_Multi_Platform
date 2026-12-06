-- One row = "this review is being analysed right now". The primary key makes the claim atomic, so two concurrent
-- requests never both call the AI for the same review. claimed_at lets a crashed holder be taken over later.
create table analysis_claim (
    review_id varchar(255) primary key,
    claimed_at timestamp with time zone not null
);
