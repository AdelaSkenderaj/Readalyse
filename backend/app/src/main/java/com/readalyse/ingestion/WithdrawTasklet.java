package com.readalyse.ingestion;

import com.readalyse.catalog.CatalogWriter;
import java.util.OptionalInt;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.stereotype.Component;

/**
 * Marks the books missing from the dump as withdrawn and completes the run. A dump that is valid
 * but cut short would withdraw most of the catalog, so a sharp drop in records fails the run
 * instead.
 */
@Component
class WithdrawTasklet implements Tasklet {

  /** The share of the previous run's records a dump must have before books are withdrawn. */
  private static final double MIN_RECORD_SHARE = 0.9;

  private final ImportRuns runs;
  private final CatalogWriter catalog;

  WithdrawTasklet(ImportRuns runs, CatalogWriter catalog) {
    this.runs = runs;
    this.catalog = catalog;
  }

  @Override
  public RepeatStatus execute(StepContribution contribution, ChunkContext context) {
    long runId = GutenbergImportJob.runId(context.getStepContext().getStepExecution());
    int records = runs.recordCount(runId);
    OptionalInt previous = runs.previousRecordCount(runId);
    if (previous.isPresent() && records < previous.getAsInt() * MIN_RECORD_SHARE) {
      throw new IllegalStateException(
          "The dump has %d records, the previous one had %d. Nothing was withdrawn: check the dump."
              .formatted(records, previous.getAsInt()));
    }
    int withdrawn = catalog.setWithdrawn(runs.booksNotSeenIn(runId));
    runs.recordWithdrawn(runId, withdrawn);
    return RepeatStatus.FINISHED;
  }
}
