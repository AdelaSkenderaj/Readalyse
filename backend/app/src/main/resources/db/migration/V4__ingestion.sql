-- One row per import run. The ID is the Spring Batch job instance, so a restarted run keeps its row.
CREATE TABLE import_run (
    id              bigint PRIMARY KEY,
    started_at      timestamp with time zone NOT NULL,
    completed_at    timestamp with time zone,
    -- Where the downloaded dump is archived; NULL when Gutenberg reported it unchanged.
    dump_key        text,
    etag            text,
    last_modified   text,
    new_books       integer NOT NULL DEFAULT 0,
    updated_books   integer NOT NULL DEFAULT 0,
    unchanged_books integer NOT NULL DEFAULT 0,
    failed_books    integer NOT NULL DEFAULT 0,
    withdrawn_books integer NOT NULL DEFAULT 0
);

-- The first failures of each run, for the report.
CREATE TABLE import_failure (
    run_id  bigint  NOT NULL REFERENCES import_run,
    book_id integer NOT NULL,
    message text    NOT NULL
);
CREATE INDEX ON import_failure (run_id);

-- The last imported version of each book, to skip unchanged records.
CREATE TABLE ingested_record (
    book_id       integer PRIMARY KEY REFERENCES book,
    hash          bigint  NOT NULL,
    last_seen_run bigint  NOT NULL
);
