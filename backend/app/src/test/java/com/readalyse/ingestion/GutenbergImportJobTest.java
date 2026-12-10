package com.readalyse.ingestion;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.readalyse.FakeGutenberg.GutenbergServer;
import com.readalyse.ImportWaiter;
import com.readalyse.IntegrationTest;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class GutenbergImportJobTest {

  @Autowired GutenbergImports imports;
  @Autowired ImportWaiter waiter;
  @Autowired JobOperator jobs;
  @Autowired JobRepository jobRepository;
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

    ImportRun run = runImport();

    assertThat(run.status()).isEqualTo(ImportStatus.COMPLETED);
    assertThat(run.endedAt()).isNotNull();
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
    ImportRun run = runImport();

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
    ImportRun run = runImport();

    assertThat(report(run)).isEqualTo(new Report(0, 1, 24, 0, 0));
    assertThat(title(3)).isEqualTo("Book 3, revised");
    assertThat(jdbc.sql("SELECT downloads FROM book WHERE id = 4").query(Integer.class).single())
        .isEqualTo(4000);
  }

  @Test
  void ignoresChangesToFilesTheCatalogDoesNotStore() throws Exception {
    String epub = file("1.epub3.images", "application/epub+zip", 100);
    gutenberg.serve(
        new TestDump().entry(1, withFiles(1, epub + file("1-0.mp3", "audio/mpeg", 100))).build(),
        "\"v1\"");
    runImport();

    String audio = file("1-0.mp3", "audio/mpeg", 200) + file("1-1.mp3", "audio/mpeg", 300);
    gutenberg.serve(new TestDump().entry(1, withFiles(1, epub + audio)).build(), "\"v2\"");
    ImportRun run = runImport();

    assertThat(report(run)).isEqualTo(new Report(0, 0, 1, 0, 0));
    assertThat(jdbc.sql("SELECT url FROM book_file").query(String.class).list())
        .containsExactly("https://www.gutenberg.org/ebooks/1.epub3.images");
  }

  @Test
  void withdrawsBooksMissingFromTheDumpAndRestoresThemWhenTheyReturn() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    runImport();

    gutenberg.serve(new TestDump().books(1, 4).books(6, 25).build(), "\"v2\"");
    ImportRun withdrawal = runImport();

    assertThat(withdrawal.withdrawnBooks()).isEqualTo(1);
    assertThat(withdrawnBooks()).containsExactly(5);

    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v3\"");
    runImport();

    assertThat(withdrawnBooks()).isEmpty();
  }

  @Test
  void endsTheRunWhenTheDumpIsUnchanged() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    runImport();

    ImportRun run = runImport();

    assertThat(run.status()).isEqualTo(ImportStatus.UNCHANGED);
    assertThat(report(run)).isEqualTo(new Report(0, 0, 0, 0, 0));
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

    ImportRun run = runImport();

    assertThat(run.status()).isEqualTo(ImportStatus.COMPLETED);
    assertThat(report(run)).isEqualTo(new Report(5, 0, 0, 4, 0));
    assertThat(imports.failures(run.id()))
        .satisfiesExactly(
            failure -> assertFailure(failure, 6, "describes book 7"),
            failure -> assertFailure(failure, 8, "document"),
            failure -> assertFailure(failure, 9, "larger than 65536 bytes"),
            failure -> assertFailure(failure, 10, "smallint"));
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
    ImportRun failed;
    try {
      failed = runImport();
    } finally {
      jdbc.sql("DROP TRIGGER reject_book_15 ON book").update();
      jdbc.sql("DROP FUNCTION reject_book_15").update();
    }
    assertThat(failed.status()).isEqualTo(ImportStatus.FAILED);
    assertThat(failed.error()).contains("database unavailable");
    JobInstance instance = jobRepository.getJobInstance(failed.id());

    jobs.restart(Objects.requireNonNull(jobRepository.getLastJobExecution(instance)));
    ImportRun restarted = waiter.awaitEnd(failed.id());

    assertThat(restarted.status()).isEqualTo(ImportStatus.COMPLETED);
    assertThat(restarted.error()).isNull();
    assertThat(report(restarted)).isEqualTo(new Report(25, 0, 0, 0, 0));
    assertThat(jobRepository.getLastStepExecution(instance, "importRecords").getReadCount())
        .isEqualTo(15);
  }

  @Test
  void failsARunThatTheApplicationLeftUnfinished() throws Exception {
    JobParameters parameters = new JobParametersBuilder().addLong("run.id", 100L).toJobParameters();
    JobInstance instance = jobRepository.createJobInstance("gutenbergImport", parameters);
    JobExecution interrupted =
        jobRepository.createJobExecution(instance, parameters, new ExecutionContext());
    interrupted.setStatus(BatchStatus.STARTED);
    interrupted.setStartTime(LocalDateTime.now());
    jobRepository.update(interrupted);
    jdbc.sql("INSERT INTO import_run (id, started_at) VALUES (?, now())")
        .param(instance.getId())
        .update();
    gutenberg.serve(new TestDump().books(1, 5).build(), "\"v1\"");

    ImportRun next = runImport();

    assertThat(next.status()).isEqualTo(ImportStatus.COMPLETED);
    assertThat(imports.find(instance.getId()).orElseThrow())
        .extracting(ImportRun::status, ImportRun::error)
        .containsExactly(ImportStatus.FAILED, "The application stopped before the import ended.");
    assertThat(jobRepository.getJobExecution(interrupted.getId()).getStatus())
        .isEqualTo(BatchStatus.FAILED);
  }

  @Test
  void withdrawsNothingWhenTheDumpShrinksSharply() throws Exception {
    gutenberg.serve(new TestDump().books(1, 25).build(), "\"v1\"");
    runImport();

    gutenberg.serve(new TestDump().books(1, 20).build(), "\"v2\"");
    ImportRun run = runImport();

    assertThat(run.status()).isEqualTo(ImportStatus.FAILED);
    assertThat(run.error()).startsWith("The dump has 20 records, the previous one had 25.");
    assertThat(withdrawnBooks()).isEmpty();
  }

  @Test
  void retriesADownloadThatFailsForATemporaryReason() throws Exception {
    gutenberg.serve(new TestDump().books(1, 5).build(), "\"v1\"");
    gutenberg.failNext(1);

    ImportRun run = runImport();

    assertThat(run.status()).isEqualTo(ImportStatus.COMPLETED);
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

  private ImportRun runImport() throws InterruptedException {
    return waiter.awaitEnd(imports.start().orElseThrow().id());
  }

  private static Report report(ImportRun run) {
    return new Report(
        run.newBooks(),
        run.updatedBooks(),
        run.unchangedBooks(),
        run.failedBooks(),
        run.withdrawnBooks());
  }

  private static String withFiles(int bookId, String files) {
    return TestDump.record(bookId, "Book " + bookId, bookId, 1800)
        .replace("</pgterms:ebook>", files + "</pgterms:ebook>");
  }

  private static String file(String name, String mediaType, long size) {
    return """
        <dcterms:hasFormat>
          <pgterms:file rdf:about="https://www.gutenberg.org/ebooks/%s">
            <dcterms:extent>%d</dcterms:extent>
            <dcterms:format><rdf:Description><rdf:value>%s</rdf:value></rdf:Description></dcterms:format>
          </pgterms:file>
        </dcterms:hasFormat>
        """
        .formatted(name, size, mediaType);
  }

  private static void assertFailure(ImportFailure failure, int bookId, String message) {
    assertThat(failure.bookId()).isEqualTo(bookId);
    assertThat(failure.message()).contains(message);
  }

  private @Nullable String dumpKey(ImportRun run) {
    return jdbc.sql("SELECT dump_key FROM import_run WHERE id = ?")
        .param(run.id())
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
