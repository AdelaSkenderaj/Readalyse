package com.readalyse.ingestion;

import com.readalyse.ingestion.Download.Downloaded;
import com.readalyse.ingestion.Download.NotModified;
import com.readalyse.ingestion.Download.Validators;
import com.readalyse.storage.BlobStore;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/**
 * Downloads the catalog dump into the blob store, unless it is unchanged since the last completed
 * run, and removes the oldest archived dumps.
 */
@Component
class DownloadTasklet implements Tasklet {

  static final ExitStatus NOT_MODIFIED = new ExitStatus("NOT_MODIFIED");

  private final GutenbergClient gutenberg;
  private final ImportRuns runs;
  private final BlobStore blobs;
  private final ImportProperties properties;
  private final RetryTemplate retry;

  DownloadTasklet(
      GutenbergClient gutenberg, ImportRuns runs, BlobStore blobs, ImportProperties properties) {
    this.gutenberg = gutenberg;
    this.runs = runs;
    this.blobs = blobs;
    this.properties = properties;
    this.retry =
        new RetryTemplate(
            RetryPolicy.builder()
                .maxRetries(properties.downloadAttempts() - 1)
                .delay(properties.retryDelay())
                .multiplier(2)
                .includes(
                    ResourceAccessException.class,
                    HttpServerErrorException.class,
                    HttpClientErrorException.TooManyRequests.class)
                .build());
  }

  @Override
  public RepeatStatus execute(StepContribution contribution, ChunkContext context)
      throws Exception {
    long runId = GutenbergImportJob.runId(context.getStepContext().getStepExecution());
    runs.start(runId);
    Validators previous = runs.lastValidators();
    String key = "dumps/" + runId + "-rdf-files.tar.bz2";
    Download download = retry.execute(() -> gutenberg.downloadCatalog(key, previous));
    switch (download) {
      case NotModified() -> {
        runs.completeUnchanged(runId, previous);
        contribution.setExitStatus(NOT_MODIFIED);
      }
      case Downloaded(_, Validators validators) -> {
        runs.recordDownload(runId, key, validators);
        for (String older : runs.olderDumps(properties.keptDumps())) {
          blobs.delete(older);
        }
      }
    }
    return RepeatStatus.FINISHED;
  }
}
