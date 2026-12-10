package com.readalyse.ingestion;

import com.readalyse.catalog.CatalogWriter;
import com.readalyse.storage.BlobStore;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.support.transaction.ResourcelessTransactionManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.batch.autoconfigure.BatchTaskExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The weekly Gutenberg import: download the catalog dump (the run ends here when it is unchanged),
 * import its records in chunks, then withdraw the books it no longer contains. A failed run can be
 * restarted from its last committed chunk.
 */
@Configuration(proxyBeanMethods = false)
class GutenbergImportJob {

  @Bean
  Job gutenbergImport(
      JobRepository jobs,
      ImportListener listener,
      Step downloadDump,
      Step importRecords,
      Step withdrawMissingBooks) {
    return new JobBuilder("gutenbergImport", jobs)
        .incrementer(new RunIdIncrementer())
        .listener(listener)
        .start(downloadDump)
        .on(DownloadTasklet.NOT_MODIFIED.getExitCode())
        .end(DownloadTasklet.NOT_MODIFIED.getExitCode())
        .from(downloadDump)
        .on("*")
        .to(importRecords)
        .next(withdrawMissingBooks)
        .end()
        .build();
  }

  /** Jobs run in the background: starting one returns as soon as its run exists. */
  @Bean(defaultCandidate = false)
  @BatchTaskExecutor
  TaskExecutor batchTaskExecutor() {
    var executor = new SimpleAsyncTaskExecutor("batch-");
    executor.setVirtualThreads(true);
    return executor;
  }

  /** Runs outside a database transaction: a download can take minutes. */
  @Bean
  Step downloadDump(JobRepository jobs, DownloadTasklet tasklet) {
    return new StepBuilder("downloadDump", jobs)
        .tasklet(tasklet, new ResourcelessTransactionManager())
        .build();
  }

  @Bean
  Step importRecords(
      JobRepository jobs,
      PlatformTransactionManager transactions,
      DumpReader dumpReader,
      ImportWriter importWriter,
      ImportProperties properties) {
    return new StepBuilder("importRecords", jobs)
        .<DumpEntry, DumpEntry>chunk(properties.chunkSize())
        .transactionManager(transactions)
        .reader(dumpReader)
        .writer(importWriter)
        .build();
  }

  @Bean
  Step withdrawMissingBooks(
      JobRepository jobs, PlatformTransactionManager transactions, WithdrawTasklet tasklet) {
    return new StepBuilder("withdrawMissingBooks", jobs).tasklet(tasklet, transactions).build();
  }

  @Bean
  @StepScope
  DumpReader dumpReader(
      @Value("#{stepExecution}") StepExecution step,
      BlobStore blobs,
      ImportRuns runs,
      ImportProperties properties) {
    return new DumpReader(blobs, runs.dumpKey(runId(step)), properties.maxEntrySize().toBytes());
  }

  @Bean
  @StepScope
  ImportWriter importWriter(
      @Value("#{stepExecution}") StepExecution step,
      CatalogWriter catalog,
      ImportRuns runs,
      PlatformTransactionManager transactions) {
    return new ImportWriter(runId(step), catalog, runs, transactions);
  }

  /** A run is a job instance: a restarted run continues the same one. */
  static long runId(StepExecution step) {
    return step.getJobExecution().getJobInstance().getId();
  }
}
