package com.readalyse.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Starts the weekly import at the time set by {@code readalyse.import.schedule}. */
@Component
class ImportSchedule {

  private static final Logger log = LoggerFactory.getLogger(ImportSchedule.class);

  private final GutenbergImports imports;

  ImportSchedule(GutenbergImports imports) {
    this.imports = imports;
  }

  @Scheduled(cron = "${readalyse.import.schedule}")
  void startImport() {
    if (imports.start().isEmpty()) {
      log.info("The scheduled import was skipped: another import is running.");
    }
  }
}
