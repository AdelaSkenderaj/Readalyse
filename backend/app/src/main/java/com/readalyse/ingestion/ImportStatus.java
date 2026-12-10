package com.readalyse.ingestion;

/** How an import run stands. */
public enum ImportStatus {
  /** The run has not ended yet. */
  RUNNING,
  /** The catalog was updated from a new dump. */
  COMPLETED,
  /** Gutenberg's catalog had not changed since the last import, so there was nothing to do. */
  UNCHANGED,
  /** The run stopped before the end. The next run imports what this one did not. */
  FAILED
}
