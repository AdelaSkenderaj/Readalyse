-- Project Gutenberg's catalog. Books and contributors keep Gutenberg's own numbers as their IDs.

CREATE TABLE book (
    id                 integer PRIMARY KEY,
    title              text,
    alternative_titles text[]  NOT NULL,
    type               text,
    issued             date,
    rights             text,
    downloads          integer NOT NULL,
    descriptions       text[]  NOT NULL,
    summary            text,
    credits            text
);

CREATE TABLE book_language (
    book_id  integer NOT NULL REFERENCES book,
    language text    NOT NULL,
    PRIMARY KEY (book_id, language)
);
CREATE INDEX book_language_language_idx ON book_language (language);

CREATE TABLE contributor (
    id         integer  PRIMARY KEY,
    name       text     NOT NULL,
    aliases    text[]   NOT NULL,
    birth_year smallint,
    death_year smallint,
    webpages   text[]   NOT NULL
);

-- role: MARC relator code (cre, ill, trl, ...). position: order in Gutenberg's record, main creator first.
CREATE TABLE book_contribution (
    book_id        integer  NOT NULL REFERENCES book,
    position       smallint NOT NULL,
    contributor_id integer  NOT NULL REFERENCES contributor,
    role           text     NOT NULL,
    PRIMARY KEY (book_id, position)
);
CREATE INDEX book_contribution_contributor_idx ON book_contribution (contributor_id);

-- vocabulary: LCSH (subject headings) or LCC (classification).
CREATE TABLE subject (
    id         integer GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    vocabulary text    NOT NULL,
    name       text    NOT NULL,
    UNIQUE (vocabulary, name)
);

CREATE TABLE book_subject (
    book_id    integer NOT NULL REFERENCES book,
    subject_id integer NOT NULL REFERENCES subject,
    PRIMARY KEY (book_id, subject_id)
);
CREATE INDEX book_subject_subject_idx ON book_subject (subject_id);

CREATE TABLE bookshelf (
    id   integer GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text    NOT NULL UNIQUE
);

CREATE TABLE book_bookshelf (
    book_id      integer NOT NULL REFERENCES book,
    bookshelf_id integer NOT NULL REFERENCES bookshelf,
    PRIMARY KEY (book_id, bookshelf_id)
);
CREATE INDEX book_bookshelf_bookshelf_idx ON book_bookshelf (bookshelf_id);

-- Only the files the app uses. modified: Gutenberg's server time, which has no zone.
CREATE TABLE book_file (
    book_id  integer NOT NULL REFERENCES book,
    url      text    NOT NULL,
    kind     text    NOT NULL CHECK (kind IN ('EPUB_IMAGES', 'EPUB_NOIMAGES', 'TXT', 'COVER')),
    charset  text,
    size     bigint  NOT NULL,
    modified timestamp,
    PRIMARY KEY (book_id, url)
);
