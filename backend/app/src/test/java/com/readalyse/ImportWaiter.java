package com.readalyse;

import com.readalyse.ingestion.GutenbergImports;
import com.readalyse.ingestion.ImportRun;
import com.readalyse.ingestion.ImportStatus;
import java.time.Duration;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Waits for import runs, which run in the background. Part of every {@link IntegrationTest}. */
@TestComponent
public class ImportWaiter {

  private static final Duration TIMEOUT = Duration.ofSeconds(30);

  private final GutenbergImports imports;
  private final JobRepository jobs;
  private final JdbcClient jdbc;

  ImportWaiter(GutenbergImports imports, JobRepository jobs, JdbcClient jdbc) {
    this.imports = imports;
    this.jobs = jobs;
    this.jdbc = jdbc;
  }

  /**
   * Waits until the run's latest job execution has ended, its report is final and the lock free.
   */
  public ImportRun awaitEnd(long runId) throws InterruptedException {
    long deadline = System.nanoTime() + TIMEOUT.toNanos();
    while (System.nanoTime() < deadline) {
      JobExecution execution = jobs.getLastJobExecution(jobs.getJobInstance(runId));
      ImportRun run = imports.find(runId).orElseThrow();
      if (execution != null
          && !execution.getStatus().isRunning()
          && run.status() != ImportStatus.RUNNING
          && !locked()) {
        return run;
      }
      Thread.sleep(20);
    }
    throw new AssertionError("Import run " + runId + " did not end within " + TIMEOUT);
  }

  private boolean locked() {
    return jdbc.sql("SELECT count(*) FROM shedlock WHERE lock_until > timezone('utc', now())")
            .query(Integer.class)
            .single()
        > 0;
  }
}
