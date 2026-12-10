package com.readalyse.ingestion;

import com.readalyse.ingestion.Download.Validators;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

  /** Adds a running run, unless it exists already. */
  void create(long runId) {
    jdbc.sql("INSERT INTO import_run (id, started_at) VALUES (?, now()) ON CONFLICT DO NOTHING")
        .param(runId)
        .update();
  }

  /** Marks the run as running, also when it runs again after a failure. */
  void start(long runId) {
    jdbc.sql(
            """
            INSERT INTO import_run (id, started_at) VALUES (?, now())
            ON CONFLICT (id) DO UPDATE SET status = 'RUNNING', ended_at = NULL, error = NULL
            """)
        .param(runId)
        .update();
  }

  void finish(long runId, ImportStatus status, @Nullable String error) {
    jdbc.sql("UPDATE import_run SET status = ?, error = ?, ended_at = now() WHERE id = ?")
        .params(status.name(), error, runId)
        .update();
  }

  /** Marks every running run as failed. */
  void failUnfinished(String error) {
    jdbc.sql(
            """
            UPDATE import_run SET status = 'FAILED', error = ?, ended_at = now()
            WHERE status = 'RUNNING'
            """)
        .param(error)
        .update();
  }

  Optional<ImportRun> find(long runId) {
    return jdbc.sql("SELECT * FROM import_run WHERE id = ?")
        .param(runId)
        .query(ImportRuns::run)
        .optional();
  }

  /** At most {@code limit} runs, newest first, older than run {@code before} if given. */
  List<ImportRun> list(int limit, @Nullable Long before) {
    return jdbc.sql("SELECT * FROM import_run WHERE id < ? ORDER BY id DESC LIMIT ?")
        .params(before == null ? Long.MAX_VALUE : before, limit)
        .query(ImportRuns::run)
        .list();
  }

  List<ImportFailure> failures(long runId) {
    return jdbc.sql(
            "SELECT book_id, message FROM import_failure WHERE run_id = ? ORDER BY book_id, message")
        .param(runId)
        .query((row, number) -> new ImportFailure(row.getInt(1), row.getString(2)))
        .list();
  }

  private static ImportRun run(ResultSet row, int number) throws SQLException {
    OffsetDateTime endedAt = row.getObject("ended_at", OffsetDateTime.class);
    return new ImportRun(
        row.getLong("id"),
        ImportStatus.valueOf(row.getString("status")),
        row.getObject("started_at", OffsetDateTime.class).toInstant(),
        endedAt == null ? null : endedAt.toInstant(),
        row.getInt("new_books"),
        row.getInt("updated_books"),
        row.getInt("unchanged_books"),
        row.getInt("failed_books"),
        row.getInt("withdrawn_books"),
        row.getString("error"));
  }

  /** The validators of the dump imported by the last successful run, if any. */
  @Nullable Validators lastValidators() {
    return jdbc.sql(
            """
            SELECT etag, last_modified FROM import_run
            WHERE status IN ('COMPLETED', 'UNCHANGED') ORDER BY id DESC LIMIT 1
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

  /** Records that the run's dump was unchanged; the run keeps the validators for the next run. */
  void recordUnchanged(long runId, @Nullable Validators validators) {
    jdbc.sql("UPDATE import_run SET etag = ?, last_modified = ? WHERE id = ?")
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

  /** The number of records of the last run that completed. */
  OptionalInt previousRecordCount(long runId) {
    return jdbc.sql(
            """
            SELECT new_books + updated_books + unchanged_books + failed_books FROM import_run
            WHERE status = 'COMPLETED' AND id <> ?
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

  void recordWithdrawn(long runId, int withdrawnBooks) {
    jdbc.sql("UPDATE import_run SET withdrawn_books = ? WHERE id = ?")
        .params(withdrawnBooks, runId)
        .update();
  }
}
