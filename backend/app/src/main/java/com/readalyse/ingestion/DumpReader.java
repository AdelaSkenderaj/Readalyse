package com.readalyse.ingestion;

import com.readalyse.catalog.CatalogWriter;
import com.readalyse.gutenberg.GutenbergRdfParser;
import com.readalyse.gutenberg.GutenbergRecord;
import com.readalyse.gutenberg.ParseResult;
import com.readalyse.gutenberg.ParseResult.Failure;
import com.readalyse.gutenberg.ParseResult.ParseError;
import com.readalyse.gutenberg.ParseResult.Success;
import com.readalyse.storage.BlobStore;
import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.jspecify.annotations.Nullable;
import org.springframework.batch.infrastructure.item.support.AbstractItemCountingItemStreamItemReader;

/**
 * Reads the records of a downloaded catalog dump: a bzip2-compressed tar with one RDF document per
 * book, named like {@code cache/epub/1342/pg1342.rdf}. Each record is parsed straight from the
 * archive stream, so memory use doesn't grow with the dump.
 */
class DumpReader extends AbstractItemCountingItemStreamItemReader<DumpEntry> {

  private final BlobStore blobs;
  private final String key;
  private final long maxEntrySize;
  private final GutenbergRdfParser parser = new GutenbergRdfParser();
  private @Nullable TarArchiveInputStream tar;

  DumpReader(BlobStore blobs, String key, long maxEntrySize) {
    this.blobs = blobs;
    this.key = key;
    this.maxEntrySize = maxEntrySize;
    setName("dump");
  }

  @Override
  protected void doOpen() throws IOException {
    tar =
        new TarArchiveInputStream(
            new BZip2CompressorInputStream(new BufferedInputStream(blobs.read(key), 1 << 16)));
  }

  @Override
  protected @Nullable DumpEntry doRead() throws IOException {
    TarArchiveInputStream archive = archive();
    for (TarArchiveEntry entry = archive.getNextEntry();
        entry != null;
        entry = archive.getNextEntry()) {
      int bookId = bookId(entry);
      if (bookId < 0) {
        continue;
      }
      if (entry.getSize() > maxEntrySize) {
        return new DumpEntry(bookId, failure("larger than " + maxEntrySize + " bytes"));
      }
      ParseResult result = parser.parse(new UnclosableInputStream(archive));
      if (result instanceof Success(GutenbergRecord book)) {
        result =
            book.ebookId() == bookId
                // A chunk can hold hundreds of audiobooks that list a thousand files each.
                ? new Success(book.withFiles(CatalogWriter.STORED_FILES))
                : failure("the record describes book " + book.ebookId());
      }
      return new DumpEntry(bookId, result);
    }
    return null;
  }

  /** Skips the records read before a restart, without parsing them. */
  @Override
  protected void jumpToItem(int count) throws IOException {
    TarArchiveInputStream archive = archive();
    int skipped = 0;
    while (skipped < count) {
      TarArchiveEntry entry = archive.getNextEntry();
      if (entry == null) {
        return;
      }
      if (bookId(entry) >= 0) {
        skipped++;
      }
    }
  }

  @Override
  protected void doClose() throws IOException {
    if (tar != null) {
      tar.close();
      tar = null;
    }
  }

  private TarArchiveInputStream archive() {
    return Objects.requireNonNull(tar, "The reader is not open");
  }

  /**
   * Returns the book ID of a record entry, or -1 for anything else. Links and other special entries
   * are never read.
   */
  private static int bookId(TarArchiveEntry entry) {
    // isFile() also accepts symbolic links: only the regular-file type flags count.
    byte type = entry.getLinkFlag();
    if (type != TarArchiveEntry.LF_NORMAL && type != TarArchiveEntry.LF_OLDNORM) {
      return -1;
    }
    String name = entry.getName();
    String file = name.substring(name.lastIndexOf('/') + 1);
    if (!file.startsWith("pg") || !file.endsWith(".rdf")) {
      return -1;
    }
    try {
      int bookId = Integer.parseInt(file, 2, file.length() - 4, 10);
      return bookId >= 0 ? bookId : -1;
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  /**
   * The XML parser closes its input when it reaches the end of a broken document; for an entry,
   * that would close the whole archive.
   */
  private static final class UnclosableInputStream extends FilterInputStream {

    UnclosableInputStream(InputStream in) {
      super(in);
    }

    @Override
    public void close() {}
  }

  private static Failure failure(String message) {
    return new Failure(List.of(new ParseError("document", message)));
  }
}
