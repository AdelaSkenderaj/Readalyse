package com.readalyse.ingestion;

import org.jspecify.annotations.Nullable;

/** The outcome of a conditional download. */
public sealed interface Download {

  /** The file is unchanged since the download that returned the validators; nothing was stored. */
  record NotModified() implements Download {}

  /** The file was stored. */
  record Downloaded(long size, Validators validators) implements Download {}

  /**
   * The response headers that identify a file's version. Sent back with the next request, they let
   * the server answer "not modified" instead of sending the file again.
   */
  record Validators(@Nullable String etag, @Nullable String lastModified) {}
}
