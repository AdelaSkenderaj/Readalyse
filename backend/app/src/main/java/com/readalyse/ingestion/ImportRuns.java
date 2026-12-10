package com.readalyse.ingestion;

import com.readalyse.ingestion.Download.Validators;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The import runs, their failures and the last imported version of each book. */
@Repository
class ImportRuns {

  /** Failures kept per run: enough to see what went wrong without filling the table. */
  private static final int KEPT_FAILURES = 1000;

  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  ImportRuns(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  /** What one chunk of records changed. */
  record ChunkResult(
      Map<Integer, Long> changedHashes,
      int[] seenBookIds,
      int newBooks,
      int updatedBooks,
      int unchangedBooks,
      List<ImportFailure> failures) {}

  record ImportFailure(int bookId, String message) {}

  void start(long runId) {
    jdbc.sql("INSERT INTO import_run (id, started_at) VALUES (?, now()) ON CONFLICT DO NOTHING")
        .param(runId)
        .update();
  }

  /** The validators of the dump imported by the last completed run, if any. */
  @Nullable Validators lastValidators() {
    return jdbc.sql(
            """
            SELECT etag, last_modified FROM import_run
            WHERE completed_at IS NOT NULL ORDER BY id DESC LIMIT 1
            """)
        .query((row, number) -> new Validators(row.getString(1), row.getString(2)))
        .optional()
        .orElse(null);
  }

  void recordDownload(long runId, String dumpKey, Validators validators) {
    jdbc.sql("UPDATE import_run SET dump_key = ?, etag = ?, last_modified = ? WHERE id = ?")
        .params(dumpKey, validators.etag(), validators.lastModified(), runId)
        .update();
  }

  /** Completes a run whose dump was unchanged; it keeps the validators for the next run. */
  void completeUnchanged(long runId, @Nullable Validators validators) {
    jdbc.sql(
            """
            UPDATE import_run SET completed_at = now(), etag = ?, last_modified = ?
            WHERE id = ?
            """)
        .params(
            validators == null ? null : validators.etag(),
            validators == null ? null : validators.lastModified(),
            runId)
        .update();
  }

  String dumpKey(long runId) {
    return jdbc.sql("SELECT dump_key FROM import_run WHERE id = ? AND dump_key IS NOT NULL")
        .param(runId)
        .query(String.class)
        .single();
  }

  /** The archived dumps of all but the latest {@code kept} runs that downloaded one. */
  List<String> olderDumps(int kept) {
    return jdbc.sql(
            "SELECT dump_key FROM import_run WHERE dump_key IS NOT NULL ORDER BY id DESC OFFSET ?")
        .param(kept)
        .query(String.class)
        .list();
  }

  /** The record hash of every imported book. */
  Map<Integer, Long> importedHashes() {
    Map<Integer, Long> hashes = new HashMap<>();
    jdbc.sql("SELECT book_id, hash FROM ingested_record")
        .query(
            row -> {
              hashes.put(row.getInt(1), row.getLong(2));
            });
    return hashes;
  }

  void recordChunk(long runId, ChunkResult chunk) {
    template.batchUpdate(
        """
        INSERT INTO ingested_record (book_id, hash, last_seen_run) VALUES (?, ?, ?)
        ON CONFLICT (book_id) DO UPDATE SET hash = excluded.hash, last_seen_run = excluded.last_seen_run
        """,
        chunk.changedHashes().entrySet().stream()
            .map(entry -> new Object[] {entry.getKey(), entry.getValue(), runId})
            .toList());
    // Failed records are in the dump too: they must not count as withdrawn.
    jdbc.sql("UPDATE ingested_record SET last_seen_run = ? WHERE book_id = ANY(?)")
        .params(runId, chunk.seenBookIds())
        .update();
    if (!chunk.failures().isEmpty()) {
      jdbc.sql(
              """
              INSERT INTO import_failure (run_id, book_id, message)
              SELECT ?, * FROM unnest(?::int[], ?::text[])
              LIMIT greatest(0, ? - (SELECT count(*) FROM import_failure WHERE run_id = ?))
              """)
          .params(
              runId,
              chunk.failures().stream().mapToInt(ImportFailure::bookId).toArray(),
              chunk.failures().stream().map(ImportFailure::message).toArray(String[]::new),
              KEPT_FAILURES,
              runId)
          .update();
    }
    jdbc.sql(
            """
            UPDATE import_run SET new_books = new_books + ?, updated_books = updated_books + ?,
                unchanged_books = unchanged_books + ?, failed_books = failed_books + ?
            WHERE id = ?
            """)
        .params(
            chunk.newBooks(),
            chunk.updatedBooks(),
            chunk.unchangedBooks(),
            chunk.failures().size(),
            runId)
        .update();
  }

  /** The number of records the run has read so far. */
  int recordCount(long runId) {
    return jdbc.sql(
            """
            SELECT new_books + updated_books + unchanged_books + failed_books
            FROM import_run WHERE id = ?
            """)
        .param(runId)
        .query(Integer.class)
        .single();
  }

  /** The number of records of the last completed run that read a dump. */
  OptionalInt previousRecordCount(long runId) {
    return jdbc.sql(
            """
            SELECT new_books + updated_books + unchanged_books + failed_books FROM import_run
            WHERE completed_at IS NOT NULL AND dump_key IS NOT NULL AND id <> ?
            ORDER BY id DESC LIMIT 1
            """)
        .param(runId)
        .query(Integer.class)
        .optional()
        .map(OptionalInt::of)
        .orElse(OptionalInt.empty());
  }

  /** The imported books the run's dump doesn't contain. */
  int[] booksNotSeenIn(long runId) {
    return jdbc
        .sql("SELECT book_id FROM ingested_record WHERE last_seen_run <> ?")
        .param(runId)
        .query(Integer.class)
        .list()
        .stream()
        .mapToInt(Integer::intValue)
        .toArray();
  }

  void complete(long runId, int withdrawnBooks) {
    jdbc.sql("UPDATE import_run SET completed_at = now(), withdrawn_books = ? WHERE id = ?")
        .params(withdrawnBooks, runId)
        .update();
  }
}
