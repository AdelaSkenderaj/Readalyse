package com.readalyse.ingestion;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.readalyse.FakeGutenberg.GutenbergServer;
import com.readalyse.IntegrationTest;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class GutenbergImportJobTest {

  @Autowired JobOperator jobs;
  @Autowired Job gutenbergImport;
  @Autowired JdbcClient jdbc;
  @Autowired GutenbergServer gutenberg;

  @Value("${readalyse.storage.root}")
  Path storage;

  @BeforeEach
  @AfterEach
  void startEmpty() {
    jdbc.sql(
            """
            TRUNCATE book, contributor, subject, bookshelf, import_run, batch_job_instance CASCADE
            """)
        .update();
    gutenberg.reset();
  }

  @Test
  void importsEveryBookOfTheDump() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");

    JobExecution run = runImport();

    assertThat(run.getStatus()).isEqualTo(BatchStatus.COMPLETED);
    assertThat(report(run)).isEqualTo(new Report(25, 0, 0, 0, 0));
    assertThat(jdbc.sql("SELECT count(*) FROM book_contribution").query(Integer.class).single())
        .isEqualTo(25);
    assertThat(title(7)).isEqualTo("Book 7");
  }

  @Test
  void changesNothingWhenTheSameRecordsAreImportedAgain() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    runImport();
    List<String> rowVersions = rowVersions();

    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v2\"");
    JobExecution run = runImport();

    assertThat(report(run)).isEqualTo(new Report(0, 0, 25, 0, 0));
    assertThat(rowVersions()).isEqualTo(rowVersions);
  }

  @Test
  void updatesChangedBooksAndTheDownloadCountsOfTheOthers() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    runImport();

    gutenberg.serve(
        new TestDump()
            .books(1, 2)
            .book(3, "Book 3, revised", 3)
            .book(4, "Book 4", 4000)
            .books(5, 25)
            .build(),
        "\"v2\"");
    JobExecution run = runImport();

    assertThat(report(run)).isEqualTo(new Report(0, 1, 24, 0, 0));
    assertThat(title(3)).isEqualTo("Book 3, revised");
    assertThat(jdbc.sql("SELECT downloads FROM book WHERE id = 4").query(Integer.class).single())
        .isEqualTo(4000);
  }

  @Test
  void withdrawsBooksMissingFromTheDumpAndRestoresThemWhenTheyReturn() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    runImport();

    gutenberg.serve(new TestDump().books(1, 4).books(6, 25).build(), "\"v2\"");
    JobExecution withdrawal = runImport();

    assertThat(report(withdrawal).withdrawn()).isEqualTo(1);
    assertThat(withdrawnBooks()).containsExactly(5);

    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v3\"");
    runImport();

    assertThat(withdrawnBooks()).isEmpty();
  }

  @Test
  void endsTheRunWhenTheDumpIsUnchanged() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    runImport();

    JobExecution run = runImport();

    assertThat(run.getStatus()).isEqualTo(BatchStatus.COMPLETED);
    assertThat(run.getExitStatus().getExitCode()).isEqualTo("NOT_MODIFIED");
    assertThat(run.getStepExecutions())
        .extracting(StepExecution::getStepName)
        .containsExactly("downloadDump");
    assertThat(dumpKey(run)).isNull();
  }

  @Test
  void recordsBadEntriesAsFailuresAndImportsTheRest() throws Exception {
    gutenberg.serve(
        new TestDump()
            .books(1, 5)
            .entry(6, TestDump.record(7, "Book 7", 7, 1800))
            .entry(8, "<rdf:RDF")
            .file("cache/epub/9/pg9.rdf", " ".repeat(65 * 1024).getBytes(UTF_8))
            .entry(10, TestDump.record(10, "Book 10", 10, 99_999))
            .directory("cache/epub/11/")
            .symbolicLink("cache/epub/12/pg12.rdf", "../1/pg1.rdf")
            .file("cache/epub/13/notes.txt", "notes".getBytes(UTF_8))
            .build(),
        "\"v1\"");

    JobExecution run = runImport();

    assertThat(run.getStatus()).isEqualTo(BatchStatus.COMPLETED);
    assertThat(report(run)).isEqualTo(new Report(5, 0, 0, 4, 0));
    assertThat(
            jdbc.sql("SELECT book_id, message FROM import_failure ORDER BY book_id")
                .query((row, number) -> row.getInt(1) + ": " + row.getString(2))
                .list())
        .satisfiesExactly(
            failure -> assertThat(failure).startsWith("6: ").contains("describes book 7"),
            failure -> assertThat(failure).startsWith("8: ").contains("document"),
            failure -> assertThat(failure).startsWith("9: ").contains("larger than 65536 bytes"),
            failure -> assertThat(failure).startsWith("10: ").contains("smallint"));
  }

  @Test
  void restartsAfterTheLastCommittedChunk() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    jdbc.sql(
            """
            CREATE FUNCTION reject_book_15() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF NEW.id = 15 THEN RAISE EXCEPTION 'database unavailable'; END IF;
              RETURN NEW;
            END $$
            """)
        .update();
    jdbc.sql(
            "CREATE TRIGGER reject_book_15 BEFORE INSERT ON book"
                + " FOR EACH ROW EXECUTE FUNCTION reject_book_15()")
        .update();
    JobExecution failed;
    try {
      failed = runImport();
    } finally {
      jdbc.sql("DROP TRIGGER reject_book_15 ON book").update();
      jdbc.sql("DROP FUNCTION reject_book_15").update();
    }
    assertThat(failed.getStatus()).isEqualTo(BatchStatus.FAILED);

    JobExecution restarted = jobs.restart(failed);

    assertThat(restarted.getStatus()).isEqualTo(BatchStatus.COMPLETED);
    assertThat(report(restarted)).isEqualTo(new Report(25, 0, 0, 0, 0));
    assertThat(restarted.getStepExecutions())
        .filteredOn(step -> step.getStepName().equals("importRecords"))
        .extracting(StepExecution::getReadCount)
        .containsExactly(15L);
  }

  @Test
  void withdrawsNothingWhenTheDumpShrinksSharply() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    runImport();

    gutenberg.serve(new TestDump().books(1, 20).build(), "\"v2\"");
    JobExecution run = runImport();

    assertThat(run.getStatus()).isEqualTo(BatchStatus.FAILED);
    assertThat(withdrawnBooks()).isEmpty();
  }

  @Test
  void retriesADownloadThatFailsForATemporaryReason() throws Exception {
    gutenberg.serve(new TestDump().books(1, 5).build(), "\"v1\"");
    gutenberg.failNext(1);

    JobExecution run = runImport();

    assertThat(run.getStatus()).isEqualTo(BatchStatus.COMPLETED);
    assertThat(gutenberg.requests()).isEqualTo(2);
  }

  @Test
  void keepsOnlyTheLatestDumps() throws Exception {
    List<Path> dumps = new ArrayList<>();
    for (int version = 1; version <= 3; version++) {
      gutenberg.serve(new TestDump().books(1, 5).build(), "\"v" + version + "\"");
      dumps.add(storage.resolve(Objects.requireNonNull(dumpKey(runImport()))));
    }

    assertThat(dumps.get(0)).doesNotExist();
    assertThat(dumps.get(1)).exists();
    assertThat(dumps.get(2)).exists();
  }

  private record Report(int created, int updated, int unchanged, int failed, int withdrawn) {}

  private JobExecution runImport() throws Exception {
    return jobs.startNextInstance(gutenbergImport);
  }

  private Report report(JobExecution run) {
    return jdbc.sql(
            """
            SELECT new_books AS created, updated_books AS updated, unchanged_books AS unchanged,
                failed_books AS failed, withdrawn_books AS withdrawn
            FROM import_run WHERE id = ?
            """)
        .param(run.getJobInstance().getId())
        .query(Report.class)
        .single();
  }

  private @Nullable String dumpKey(JobExecution run) {
    return jdbc.sql("SELECT dump_key FROM import_run WHERE id = ?")
        .param(run.getJobInstance().getId())
        .query(String.class)
        .optional()
        .orElse(null);
  }

  private String title(int bookId) {
    return jdbc.sql("SELECT title FROM book WHERE id = ?")
        .param(bookId)
        .query(String.class)
        .single();
  }

  private List<Integer> withdrawnBooks() {
    return jdbc.sql("SELECT id FROM book WHERE withdrawn_at IS NOT NULL")
        .query(Integer.class)
        .list();
  }

  /** Postgres gives a row a new xmin each time it writes a new version of it. */
  private List<String> rowVersions() {
    return jdbc.sql(
            """
            SELECT 'book ' || id || ' ' || xmin FROM book
            UNION ALL SELECT 'contributor ' || id || ' ' || xmin FROM contributor
            UNION ALL SELECT 'book_contribution ' || book_id || ' ' || xmin FROM book_contribution
            ORDER BY 1
            """)
        .query(String.class)
        .list();
  }
}
