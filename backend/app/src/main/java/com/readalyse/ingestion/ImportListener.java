package com.readalyse.ingestion;

import org.jspecify.annotations.Nullable;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;

/** Records when an import's job starts and how it ends, then frees the import lock. */
@Component
class ImportListener implements JobExecutionListener {

  private static final int MAX_ERROR_LENGTH = 1000;

  private final ImportRuns runs;
  private final ImportLock lock;

  ImportListener(ImportRuns runs, ImportLock lock) {
    this.runs = runs;
    this.lock = lock;
  }

  @Override
  public void beforeJob(JobExecution execution) {
    runs.start(execution.getJobInstance().getId());
  }

  @Override
  public void afterJob(JobExecution execution) {
    try {
      runs.finish(execution.getJobInstance().getId(), status(execution), error(execution));
    } finally {
      lock.release();
    }
  }

  private static ImportStatus status(JobExecution execution) {
    if (execution.getStatus() != BatchStatus.COMPLETED) {
      return ImportStatus.FAILED;
    }
    String exitCode = execution.getExitStatus().getExitCode();
    return exitCode.equals(DownloadTasklet.NOT_MODIFIED.getExitCode())
        ? ImportStatus.UNCHANGED
        : ImportStatus.COMPLETED;
  }

  private static @Nullable String error(JobExecution execution) {
    if (execution.getStatus() == BatchStatus.COMPLETED) {
      return null;
    }
    String message =
        execution.getAllFailureExceptions().stream()
            .findFirst()
            .map(NestedExceptionUtils::getMostSpecificCause)
            .map(cause -> cause.getMessage() == null ? cause.toString() : cause.getMessage())
            .orElse("The import stopped.");
    return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH);
  }
}
