-- How each run ended, for the import history. ended_at is set however the run ended.
ALTER TABLE import_run RENAME COLUMN completed_at TO ended_at;
ALTER TABLE import_run
    ADD COLUMN status text NOT NULL DEFAULT 'RUNNING'
        CHECK (status IN ('RUNNING', 'COMPLETED', 'UNCHANGED', 'FAILED')),
    ADD COLUMN error  text;
UPDATE import_run SET status = CASE WHEN ended_at IS NULL THEN 'FAILED'
                                    WHEN dump_key IS NULL THEN 'UNCHANGED'
                                    ELSE 'COMPLETED' END;
