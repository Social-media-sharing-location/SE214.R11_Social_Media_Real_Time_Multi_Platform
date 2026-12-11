-- Null means the catalog has no verified value. Existing places remain searchable.
alter table places
    add column capacity integer check (capacity > 0),
    add column wheelchair_accessible boolean,
    add column max_spend_per_person integer check (max_spend_per_person >= 0);
