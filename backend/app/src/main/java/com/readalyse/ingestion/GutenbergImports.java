package com.readalyse.ingestion;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.stereotype.Service;

/** Starts imports of Gutenberg's catalog and reports on them. One import runs at a time. */
@Service
public class GutenbergImports {

  private final JobOperator jobs;
  private final JobRepository jobRepository;
  private final Job gutenbergImport;
  private final ImportLock lock;
  private final ImportRuns runs;

  GutenbergImports(
      JobOperator jobs,
      JobRepository jobRepository,
      Job gutenbergImport,
      ImportLock lock,
      ImportRuns runs) {
    this.jobs = jobs;
    this.jobRepository = jobRepository;
    this.gutenbergImport = gutenbergImport;
    this.lock = lock;
    this.runs = runs;
  }

  /**
   * Starts an import in the background.
   *
   * @return the new run, or empty if an import is already running
   */
  public Optional<ImportRun> start() {
    if (!lock.acquire()) {
      return Optional.empty();
    }
    long runId;
    try {
      failInterruptedRuns();
      runId = jobs.startNextInstance(gutenbergImport).getJobInstance().getId();
    } catch (RuntimeException e) {
      lock.release();
      throw e;
    }
    runs.create(runId);
    return runs.find(runId);
  }

  public Optional<ImportRun> find(long runId) {
    return runs.find(runId);
  }

  /** At most {@code limit} runs, newest first, older than run {@code before} if given. */
  public List<ImportRun> list(int limit, @Nullable Long before) {
    return runs.list(limit, before);
  }

  /** The records the run could not import, by book ID. */
  public List<ImportFailure> failures(long runId) {
    return runs.failures(runId);
  }

  /**
   * Marks the runs that a stopped application left unfinished as failed, so that they can be
   * restarted. Called while holding the lock, when no import can be running.
   */
  private void failInterruptedRuns() {
    for (JobExecution execution :
        jobRepository.findRunningJobExecutions(gutenbergImport.getName())) {
      jobs.recover(execution);
    }
    runs.failUnfinished("The application stopped before the import ended.");
  }
}
