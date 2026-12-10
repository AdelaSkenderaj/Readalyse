package com.readalyse.ingestion;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.readalyse.catalog.CatalogWriter;
import com.readalyse.gutenberg.GutenbergRecord;
import com.readalyse.gutenberg.ParseResult.Failure;
import com.readalyse.gutenberg.ParseResult.ParseError;
import com.readalyse.gutenberg.ParseResult.Success;
import com.readalyse.ingestion.ImportRuns.ChunkResult;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes the new and changed books of a chunk to the catalog and records the chunk on its run, in
 * the chunk's transaction. A book has changed when the hash of its record differs from the one
 * imported last; for an unchanged book only the download count is updated.
 */
class ImportWriter implements ItemWriter<DumpEntry> {

  private static final int MAX_MESSAGE_LENGTH = 1000;

  private final long runId;
  private final CatalogWriter catalog;
  private final ImportRuns runs;
  private final TransactionTemplate savepoint;
  private final Map<Integer, Long> importedHashes;
  private final MessageDigest sha256;

  ImportWriter(
      long runId, CatalogWriter catalog, ImportRuns runs, PlatformTransactionManager transactions) {
    this.runId = runId;
    this.catalog = catalog;
    this.runs = runs;
    this.savepoint = new TransactionTemplate(transactions);
    savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    this.importedHashes = runs.importedHashes();
    try {
      this.sha256 = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("Every JDK provides SHA-256", e);
    }
  }

  @Override
  public void write(Chunk<? extends DumpEntry> chunk) {
    Map<Integer, GutenbergRecord> changed = new LinkedHashMap<>();
    Map<Integer, Long> changedHashes = new HashMap<>();
    Map<Integer, Integer> downloads = new HashMap<>();
    List<ImportFailure> failures = new ArrayList<>();
    for (DumpEntry entry : chunk) {
      switch (entry.result()) {
        case Failure failure -> failures.add(new ImportFailure(entry.bookId(), describe(failure)));
        case Success(GutenbergRecord book) -> {
          long hash = hash(book);
          Long imported = importedHashes.get(book.ebookId());
          if (imported != null && imported == hash) {
            downloads.put(book.ebookId(), book.downloads());
          } else {
            changed.put(book.ebookId(), book);
            changedHashes.put(book.ebookId(), hash);
          }
        }
      }
    }
    for (ImportFailure rejected : upsert(List.copyOf(changed.values()))) {
      changedHashes.remove(rejected.bookId());
      failures.add(rejected);
    }
    catalog.updateDownloads(downloads);
    int newBooks = (int) changedHashes.keySet().stream().filter(this::isNew).count();
    runs.recordChunk(
        runId,
        new ChunkResult(
            changedHashes,
            chunk.getItems().stream().mapToInt(DumpEntry::bookId).toArray(),
            newBooks,
            changedHashes.size() - newBooks,
            downloads.size(),
            failures));
  }

  /**
   * Writes the books inside a savepoint. When the database rejects one, such as a year that doesn't
   * fit its column, they are written one by one and each rejected book becomes a failure: one bad
   * record never fails the chunk.
   */
  private List<ImportFailure> upsert(List<GutenbergRecord> books) {
    try {
      savepoint.executeWithoutResult(status -> catalog.upsert(books));
      return List.of();
    } catch (DataIntegrityViolationException chunkError) {
      List<ImportFailure> rejected = new ArrayList<>();
      for (GutenbergRecord book : books) {
        try {
          savepoint.executeWithoutResult(status -> catalog.upsert(List.of(book)));
        } catch (DataIntegrityViolationException error) {
          String message = NestedExceptionUtils.getMostSpecificCause(error).getMessage();
          rejected.add(new ImportFailure(book.ebookId(), truncate(String.valueOf(message))));
        }
      }
      return rejected;
    }
  }

  private boolean isNew(int bookId) {
    return !importedHashes.containsKey(bookId);
  }

  /**
   * A record's toString lists every field, so the hash covers new fields too without changes here.
   * Should a JDK change that format, every book counts as changed once, which only makes one run
   * slower. Download counts change weekly for most books, so they are left out and updated on their
   * own. Files the catalog does not store were already removed from the record, so changes to them
   * don't count.
   */
  private long hash(GutenbergRecord book) {
    byte[] digest = sha256.digest(book.withDownloads(0).toString().getBytes(UTF_8));
    return ByteBuffer.wrap(digest).getLong();
  }

  private static String describe(Failure failure) {
    return truncate(
        failure.errors().stream().map(ParseError::toString).collect(Collectors.joining("; ")));
  }

  private static String truncate(String message) {
    return message.length() <= MAX_MESSAGE_LENGTH
        ? message
        : message.substring(0, MAX_MESSAGE_LENGTH);
  }
}
