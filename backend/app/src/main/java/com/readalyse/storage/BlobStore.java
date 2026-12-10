package com.readalyse.storage;

import java.io.IOException;
import java.io.InputStream;

/** Stores files by key, a relative path such as {@code dumps/2026-12-06/rdf-files.tar.bz2}. */
public interface BlobStore {

  /**
   * Stores the content under the key, replacing what was there. Readers never see a partial file:
   * if reading the content fails, the key keeps its previous content.
   *
   * @return the number of bytes stored
   */
  long write(String key, InputStream content) throws IOException;

  /** Opens the content stored under the key. The stream is not buffered. */
  InputStream read(String key) throws IOException;

  /** Removes the content stored under the key, if there is any. */
  void delete(String key) throws IOException;
}
