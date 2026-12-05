-- Idempotent schema update for existing moderation_db deployments created before FANPAGE_PROMOTION was added.
-- Hibernate ddl-auto=update creates the CHECK constraint on initial table creation but does not expand it on enum additions.
-- For cloud-free / Supabase deployments using schema sma_moderation, prefix the table or run:
--   SET search_path TO sma_moderation, public;

ALTER TABLE reports DROP CONSTRAINT IF EXISTS reports_target_type_check;
ALTER TABLE reports ADD CONSTRAINT reports_target_type_check
    CHECK (target_type IN (
        'POST',
        'COMMENT',
        'REEL',
        'STORY',
        'USER',
        'GROUP',
        'FANPAGE',
        'FANPAGE_PROMOTION'
    ));
