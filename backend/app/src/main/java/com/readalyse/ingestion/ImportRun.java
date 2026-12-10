package com.readalyse.ingestion;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One import of Gutenberg's catalog and what it did.
 *
 * @param endedAt when the run ended, or {@code null} while it runs
 * @param unchangedBooks books whose record had not changed; only their download counts are updated
 * @param failedBooks records that could not be imported
 * @param withdrawnBooks books no longer in Gutenberg's catalog, now marked as withdrawn
 * @param error why the run failed, or {@code null}
 */
public record ImportRun(
    long id,
    ImportStatus status,
    Instant startedAt,
    @Nullable Instant endedAt,
    int newBooks,
    int updatedBooks,
    int unchangedBooks,
    int failedBooks,
    int withdrawnBooks,
    @Nullable String error) {}
