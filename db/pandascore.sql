-- PandaScore auto-import / auto-settle support.
--
-- Safe to run more than once (IF NOT EXISTS).

BEGIN;

-- One event per PandaScore match: stops the importer creating duplicates even
-- if two backend instances import at the same moment.
CREATE UNIQUE INDEX IF NOT EXISTS uq_events_panda_score_id
    ON events (panda_score_id)
    WHERE panda_score_id IS NOT NULL;

-- Lets several backend instances agree on which one runs a background job.
-- A row is a time-limited lease: whoever holds an unexpired lease runs the job.
CREATE TABLE IF NOT EXISTS job_leases (
    name        TEXT        PRIMARY KEY,
    owner       TEXT        NOT NULL,
    expires_at  TIMESTAMP   NOT NULL
);

COMMIT;
