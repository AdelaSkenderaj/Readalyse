package com.readalyse.catalog;

import com.readalyse.gutenberg.GutenbergRecord;
import com.readalyse.gutenberg.GutenbergRecord.Agent;
import com.readalyse.gutenberg.GutenbergRecord.BookFile;
import com.readalyse.gutenberg.GutenbergRecord.Contribution;
import com.readalyse.gutenberg.GutenbergRecord.FileKind;
import com.readalyse.gutenberg.GutenbergRecord.ReadingEase;
import com.readalyse.gutenberg.GutenbergRecord.Subject;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes Gutenberg records into the catalog. Books and contributors are keyed by Gutenberg's
 * numbers, subjects and bookshelves by their names, so writing a record again updates it in place.
 */
@Service
public class CatalogWriter {

  /** The files the app uses: EPUBs for the reader, plain text for analysis, covers. */
  public static final Set<FileKind> STORED_FILES =
      Collections.unmodifiableSet(
          EnumSet.of(FileKind.EPUB_IMAGES, FileKind.EPUB_NOIMAGES, FileKind.TXT, FileKind.COVER));

  private static final List<String> LINK_TABLES =
      List.of("book_language", "book_contribution", "book_subject", "book_bookshelf", "book_file");

  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  CatalogWriter(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  /**
   * Inserts or updates the books and the contributors, subjects and bookshelves they refer to. A
   * book's languages, contributions, subjects, bookshelves, files and Gutenberg's readability score
   * become exactly those of its record. Each book may appear only once.
   */
  @Transactional
  public void upsert(List<GutenbergRecord> books) {
    if (books.isEmpty()) {
      return;
    }
    upsertBooks(books);
    upsertContributors(books);
    Map<Subject, Integer> subjectIds = subjectIds(books);
    Map<String, Integer> bookshelfIds = bookshelfIds(books);
    int[] bookIds = books.stream().mapToInt(GutenbergRecord::ebookId).toArray();
    for (String table : LINK_TABLES) {
      jdbc.sql("DELETE FROM " + table + " WHERE book_id = ANY(?)").param(bookIds).update();
    }
    jdbc.sql(
            "DELETE FROM external_readability_score WHERE book_id = ANY(?) AND source = 'GUTENBERG'")
        .param(bookIds)
        .update();
    insertLinks(books, subjectIds, bookshelfIds);
  }

  /** Sets the download counts of existing books; books whose count is unchanged are not touched. */
  @Transactional
  public void updateDownloads(Map<Integer, Integer> downloadsByBook) {
    if (downloadsByBook.isEmpty()) {
      return;
    }
    int[] bookIds = new int[downloadsByBook.size()];
    int[] downloads = new int[downloadsByBook.size()];
    int i = 0;
    for (Map.Entry<Integer, Integer> entry : downloadsByBook.entrySet()) {
      bookIds[i] = entry.getKey();
      downloads[i++] = entry.getValue();
    }
    jdbc.sql(
            """
            UPDATE book SET downloads = new.downloads
            FROM unnest(?::int[], ?::int[]) AS new (id, downloads)
            WHERE book.id = new.id AND book.downloads <> new.downloads
            """)
        .params(bookIds, downloads)
        .update();
  }

  /**
   * Marks the given books as withdrawn from Gutenberg's catalog, and any other withdrawn book as
   * available again.
   *
   * @return the number of books withdrawn now
   */
  @Transactional
  public int setWithdrawn(int[] bookIds) {
    int withdrawn =
        jdbc.sql("UPDATE book SET withdrawn_at = now() WHERE id = ANY(?) AND withdrawn_at IS NULL")
            .param(bookIds)
            .update();
    jdbc.sql("UPDATE book SET withdrawn_at = NULL WHERE withdrawn_at IS NOT NULL AND id <> ALL(?)")
        .param(bookIds)
        .update();
    return withdrawn;
  }

  private void upsertBooks(List<GutenbergRecord> books) {
    batch(
        """
        INSERT INTO book (id, title, alternative_titles, type, issued, rights, downloads,
                          descriptions, summary, credits)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT (id) DO UPDATE SET
            title = excluded.title, alternative_titles = excluded.alternative_titles,
            type = excluded.type, issued = excluded.issued, rights = excluded.rights,
            downloads = excluded.downloads, descriptions = excluded.descriptions,
            summary = excluded.summary, credits = excluded.credits
        """,
        books,
        (statement, book) -> {
          String title = book.titles().isEmpty() ? null : book.titles().getFirst();
          statement.setInt(1, book.ebookId());
          statement.setString(2, title);
          statement.setArray(3, textArray(statement, alternativeTitles(book, title)));
          statement.setString(4, book.type());
          statement.setObject(5, book.issued());
          statement.setString(6, book.rights());
          statement.setInt(7, book.downloads());
          statement.setArray(8, textArray(statement, book.descriptions()));
          statement.setString(9, book.summary());
          statement.setString(10, book.credits());
        });
  }

  /** Titles after the first are in another language; a few repeat an alternative title. */
  private static Collection<String> alternativeTitles(
      GutenbergRecord book, @Nullable String title) {
    Set<String> alternatives = new LinkedHashSet<>(book.titles());
    alternatives.addAll(book.alternativeTitles());
    alternatives.remove(title);
    return alternatives;
  }

  private void upsertContributors(List<GutenbergRecord> books) {
    // Sorted, so that writers working on overlapping books lock the rows in the same order.
    Map<Integer, Agent> agents = new TreeMap<>();
    for (GutenbergRecord book : books) {
      for (Contribution contribution : book.contributions()) {
        agents.putIfAbsent(contribution.agent().id(), contribution.agent());
      }
    }
    // Skip agents whose values haven't changed: Postgres writes a new row version on every
    // UPDATE, even an identical one, and the old version stays on disk until VACUUM removes it.
    batch(
        """
        INSERT INTO contributor (id, name, aliases, birth_year, death_year, webpages)
        VALUES (?, ?, ?, ?, ?, ?)
        ON CONFLICT (id) DO UPDATE SET
            name = excluded.name, aliases = excluded.aliases, birth_year = excluded.birth_year,
            death_year = excluded.death_year, webpages = excluded.webpages
        WHERE (contributor.name, contributor.aliases, contributor.birth_year,
               contributor.death_year, contributor.webpages)
              IS DISTINCT FROM (excluded.name, excluded.aliases, excluded.birth_year,
                                excluded.death_year, excluded.webpages)
        """,
        List.copyOf(agents.values()),
        (statement, agent) -> {
          statement.setInt(1, agent.id());
          statement.setString(2, agent.name());
          statement.setArray(3, textArray(statement, agent.aliases()));
          statement.setObject(4, agent.birthYear());
          statement.setObject(5, agent.deathYear());
          statement.setArray(6, textArray(statement, agent.webpages()));
        });
  }

  private Map<Subject, Integer> subjectIds(List<GutenbergRecord> books) {
    Set<Subject> subjects = new LinkedHashSet<>();
    books.forEach(book -> subjects.addAll(book.subjects()));
    String[] vocabularies = subjects.stream().map(Subject::vocabulary).toArray(String[]::new);
    String[] names = subjects.stream().map(Subject::value).toArray(String[]::new);
    jdbc.sql(
            """
            INSERT INTO subject (vocabulary, name)
            SELECT * FROM unnest(?::text[], ?::text[])
            ON CONFLICT DO NOTHING
            """)
        .params(vocabularies, names)
        .update();
    Map<Subject, Integer> ids = new HashMap<>();
    jdbc.sql(
            """
            SELECT subject.id, vocabulary, name
            FROM subject JOIN unnest(?::text[], ?::text[]) AS wanted (vocabulary, name)
                USING (vocabulary, name)
            """)
        .params(vocabularies, names)
        .query(
            row -> {
              ids.put(new Subject(row.getString(2), row.getString(3)), row.getInt(1));
            });
    return ids;
  }

  private Map<String, Integer> bookshelfIds(List<GutenbergRecord> books) {
    Set<String> bookshelves = new LinkedHashSet<>();
    books.forEach(book -> bookshelves.addAll(book.bookshelves()));
    String[] names = bookshelves.toArray(String[]::new);
    jdbc.sql("INSERT INTO bookshelf (name) SELECT * FROM unnest(?::text[]) ON CONFLICT DO NOTHING")
        .param(names)
        .update();
    Map<String, Integer> ids = new HashMap<>();
    jdbc.sql("SELECT id, name FROM bookshelf WHERE name = ANY(?::text[])")
        .param(names)
        .query(
            row -> {
              ids.put(row.getString(2), row.getInt(1));
            });
    return ids;
  }

  private void insertLinks(
      List<GutenbergRecord> books,
      Map<Subject, Integer> subjectIds,
      Map<String, Integer> bookshelfIds) {
    List<Object[]> languages = new ArrayList<>();
    List<Object[]> contributions = new ArrayList<>();
    List<Object[]> subjects = new ArrayList<>();
    List<Object[]> bookshelves = new ArrayList<>();
    List<StoredFile> files = new ArrayList<>();
    List<Object[]> readingEases = new ArrayList<>();
    for (GutenbergRecord book : books) {
      int bookId = book.ebookId();
      book.languages().forEach(language -> languages.add(new Object[] {bookId, language}));
      List<Contribution> bookContributions = book.contributions();
      for (int position = 0; position < bookContributions.size(); position++) {
        Contribution contribution = bookContributions.get(position);
        contributions.add(
            new Object[] {bookId, position, contribution.agent().id(), contribution.role()});
      }
      book.subjects()
          .forEach(subject -> subjects.add(new Object[] {bookId, subjectIds.get(subject)}));
      book.bookshelves()
          .forEach(shelf -> bookshelves.add(new Object[] {bookId, bookshelfIds.get(shelf)}));
      for (BookFile file : book.files()) {
        if (STORED_FILES.contains(file.kind())) {
          files.add(new StoredFile(bookId, file));
        }
      }
      ReadingEase readingEase = book.readingEase();
      if (readingEase != null) {
        readingEases.add(
            new Object[] {
              bookId, readingEase.score(), readingEase.gradeBand(), readingEase.rawText()
            });
      }
    }
    template.batchUpdate("INSERT INTO book_language (book_id, language) VALUES (?, ?)", languages);
    template.batchUpdate(
        "INSERT INTO book_contribution (book_id, position, contributor_id, role)"
            + " VALUES (?, ?, ?, ?)",
        contributions);
    template.batchUpdate("INSERT INTO book_subject (book_id, subject_id) VALUES (?, ?)", subjects);
    template.batchUpdate(
        "INSERT INTO book_bookshelf (book_id, bookshelf_id) VALUES (?, ?)", bookshelves);
    batch(
        "INSERT INTO book_file (book_id, url, kind, charset, size, modified)"
            + " VALUES (?, ?, ?, ?, ?, ?)",
        files,
        (statement, stored) -> {
          statement.setInt(1, stored.bookId());
          statement.setString(2, stored.file().url());
          statement.setString(3, stored.file().kind().name());
          statement.setString(4, stored.file().charset());
          statement.setLong(5, stored.file().size());
          statement.setObject(6, stored.file().modified());
        });
    template.batchUpdate(
        """
        INSERT INTO external_readability_score (book_id, source, formula, value, band, raw_text)
        VALUES (?, 'GUTENBERG', 'FLESCH_READING_EASE', ?, ?, ?)
        """,
        readingEases);
  }

  private record StoredFile(int bookId, BookFile file) {}

  @FunctionalInterface
  private interface RowBinder<T> {
    void bind(PreparedStatement statement, T row) throws SQLException;
  }

  /** Runs the statement once per row, in one JDBC batch. */
  private <T> void batch(String sql, List<T> rows, RowBinder<T> binder) {
    if (rows.isEmpty()) {
      return;
    }
    template.batchUpdate(
        sql,
        new BatchPreparedStatementSetter() {
          @Override
          public void setValues(PreparedStatement statement, int index) throws SQLException {
            binder.bind(statement, rows.get(index));
          }

          @Override
          public int getBatchSize() {
            return rows.size();
          }
        });
  }

  private static Array textArray(PreparedStatement statement, Collection<String> values)
      throws SQLException {
    return statement.getConnection().createArrayOf("text", values.toArray());
  }
}
