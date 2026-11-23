-- SE214-31: summaryVersion of a REVIEW's rating summary (PB-02 ReviewRating/PlaceRating).
-- Bumped whenever a Community Rating is created, changed or removed; scores themselves stay computed on read.
alter table review_data add column rating_summary_version bigint not null default 1;
alter table review_data add constraint ck_review_rating_summary_version check (rating_summary_version >= 1);
