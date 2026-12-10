-- Readability scores published by others, kept apart from our own.
-- GUTENBERG: the Flesch Reading Ease score and grade band in a record's marc908 field.
CREATE TABLE external_readability_score (
    book_id  integer          NOT NULL REFERENCES book,
    source   text             NOT NULL CHECK (source IN ('GUTENBERG')),
    formula  text             NOT NULL CHECK (formula IN ('FLESCH_READING_EASE')),
    value    double precision NOT NULL,
    band     text             NOT NULL,
    raw_text text             NOT NULL,
    PRIMARY KEY (book_id, source, formula)
);

-- Books imported before this table existed count as unchanged until their record changes, so they
-- would get no score: make the next import write every book again.
UPDATE ingested_record SET hash = 0;
