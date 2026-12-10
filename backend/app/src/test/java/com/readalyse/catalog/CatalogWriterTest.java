package com.readalyse.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.readalyse.IntegrationTest;
import com.readalyse.gutenberg.GutenbergRecord;
import com.readalyse.gutenberg.GutenbergRecord.Agent;
import com.readalyse.gutenberg.GutenbergRecord.BookFile;
import com.readalyse.gutenberg.GutenbergRecord.Contribution;
import com.readalyse.gutenberg.GutenbergRecord.FileKind;
import com.readalyse.gutenberg.GutenbergRecord.ReadingEase;
import com.readalyse.gutenberg.GutenbergRecord.Subject;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@Transactional
class CatalogWriterTest {

  private static final Agent AUSTEN =
      new Agent(68, "Austen, Jane", List.of("Austen, J."), 1775, 1817, List.of("https://w.org/a"));
  private static final Agent BROCK = new Agent(9, "Brock, C. E.", List.of(), 1870, null, List.of());
  private static final Subject ENGLAND = new Subject("LCSH", "England -- Fiction");
  private static final Subject PR = new Subject("LCC", "PR");
  private static final ReadingEase READING_EASE =
      new ReadingEase(
          69.2,
          "8th & 9th grade",
          "Reading ease score: 69.2 (8th & 9th grade). Neither easy nor difficult to read.");

  @Autowired CatalogWriter catalog;
  @Autowired JdbcClient jdbc;

  @Test
  void storesABookWithEverythingItLinksTo() {
    catalog.upsert(
        List.of(
            book(
                1342,
                List.of("Pride and Prejudice", "Orgueil et préjugés"),
                List.of("Pride & Prejudice", "Orgueil et préjugés"),
                List.of(new Contribution("cre", AUSTEN), new Contribution("ill", BROCK)),
                List.of(ENGLAND, PR),
                List.of("Category: Novels"),
                List.of("en", "fr"),
                List.of(
                    file("1342.epub3.images", FileKind.EPUB_IMAGES, null),
                    file("1342.txt.utf-8", FileKind.TXT, "utf-8"),
                    file("pg1342.cover.small.jpg", FileKind.COVER, null),
                    file("1342.html.images", FileKind.HTML, null),
                    file("1342.kindle.images", FileKind.OTHER, null)),
                READING_EASE)));

    assertThat(
            jdbc.sql(
                    """
                    SELECT title, array_to_string(alternative_titles, ' | ') AS alternatives,
                           type, issued::text, rights, downloads,
                           array_to_string(descriptions, ' | ') AS descriptions, summary, credits
                    FROM book WHERE id = 1342
                    """)
                .query()
                .singleRow())
        .isEqualTo(
            Map.of(
                "title", "Pride and Prejudice",
                "alternatives", "Orgueil et préjugés | Pride & Prejudice",
                "type", "Text",
                "issued", "1998-06-01",
                "rights", "Public domain in the USA.",
                "downloads", 208430,
                "descriptions", "A note",
                "summary", "A summary",
                "credits", "Some credits"));
    assertThat(contributions(1342)).containsExactly("cre Austen, Jane", "ill Brock, C. E.");
    assertThat(
            jdbc.sql(
                    """
                    SELECT name, array_to_string(aliases, ' | ') AS aliases, birth_year,
                           death_year, array_to_string(webpages, ' | ') AS webpages
                    FROM contributor WHERE id = 68
                    """)
                .query()
                .singleRow())
        .isEqualTo(
            Map.of(
                "name", "Austen, Jane",
                "aliases", "Austen, J.",
                "birth_year", 1775,
                "death_year", 1817,
                "webpages", "https://w.org/a"));
    assertThat(subjects(1342)).containsExactly("LCC PR", "LCSH England -- Fiction");
    assertThat(bookshelves(1342)).containsExactly("Category: Novels");
    assertThat(languages(1342)).containsExactly("en", "fr");
    assertThat(files(1342))
        .containsExactly(
            "COVER pg1342.cover.small.jpg -",
            "EPUB_IMAGES 1342.epub3.images -",
            "TXT 1342.txt.utf-8 utf-8");
    assertThat(readabilityScores(1342))
        .containsExactly(
            "GUTENBERG FLESCH_READING_EASE 69.2 8th & 9th grade " + READING_EASE.rawText());
  }

  @Test
  void replacesTheLinksOfAnUpdatedBook() {
    catalog.upsert(
        List.of(
            book(
                1342,
                List.of("Pride and Prejudice"),
                List.of(),
                List.of(new Contribution("cre", AUSTEN), new Contribution("ill", BROCK)),
                List.of(ENGLAND, PR),
                List.of("Category: Novels"),
                List.of("en"),
                List.of(file("1342.txt.utf-8", FileKind.TXT, "utf-8")),
                READING_EASE)));

    catalog.upsert(
        List.of(
            book(
                1342,
                List.of("Pride and Prejudice, revised"),
                List.of(),
                List.of(new Contribution("cre", AUSTEN)),
                List.of(PR),
                List.of(),
                List.of("en", "fr"),
                List.of(file("1342.epub.noimages", FileKind.EPUB_NOIMAGES, null)),
                null)));

    assertThat(jdbc.sql("SELECT title FROM book WHERE id = 1342").query(String.class).single())
        .isEqualTo("Pride and Prejudice, revised");
    assertThat(contributions(1342)).containsExactly("cre Austen, Jane");
    assertThat(subjects(1342)).containsExactly("LCC PR");
    assertThat(bookshelves(1342)).isEmpty();
    assertThat(languages(1342)).containsExactly("en", "fr");
    assertThat(files(1342)).containsExactly("EPUB_NOIMAGES 1342.epub.noimages -");
    assertThat(readabilityScores(1342)).isEmpty();
  }

  @Test
  void sharesContributorsSubjectsAndBookshelvesBetweenBooks() {
    List<Contribution> byAusten = List.of(new Contribution("cre", AUSTEN));

    catalog.upsert(
        List.of(
            book(1342, List.of("Pride and Prejudice"), byAusten, ENGLAND, "Category: Novels"),
            book(161, List.of("Sense and Sensibility"), byAusten, ENGLAND, "Category: Novels")));
    catalog.upsert(List.of(book(158, List.of("Emma"), byAusten, ENGLAND, "Category: Novels")));

    assertThat(count("contributor")).isOne();
    assertThat(count("subject")).isOne();
    assertThat(count("bookshelf")).isOne();
    for (int bookId : new int[] {1342, 161, 158}) {
      assertThat(contributions(bookId)).containsExactly("cre Austen, Jane");
      assertThat(subjects(bookId)).containsExactly("LCSH England -- Fiction");
      assertThat(bookshelves(bookId)).containsExactly("Category: Novels");
    }
  }

  @Test
  void changesNothingWhenTheSameRecordsAreWrittenAgain() {
    List<GutenbergRecord> books =
        List.of(
            book(
                1342,
                List.of("Pride and Prejudice"),
                List.of(new Contribution("cre", AUSTEN)),
                PR,
                "Category: Novels"),
            book(
                161,
                List.of("Sense and Sensibility"),
                List.of(new Contribution("cre", AUSTEN)),
                ENGLAND,
                "Category: Classics"));
    catalog.upsert(books);
    List<String> before = allRows();
    String austenRowVersion = contributorRowVersion();

    catalog.upsert(books);

    assertThat(allRows()).isEqualTo(before);
    assertThat(contributorRowVersion()).isEqualTo(austenRowVersion);
  }

  @Test
  void storesARecordWithOnlyTheRequiredFields() {
    catalog.upsert(
        List.of(
            new GutenbergRecord(
                90907, List.of(), List.of(), null, null, null, 1, List.of(), null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of())));

    assertThat(
            jdbc.sql("SELECT title, cardinality(alternative_titles) FROM book WHERE id = 90907")
                .query()
                .singleRow())
        .containsEntry("title", null)
        .containsEntry("cardinality", 0);
  }

  private static GutenbergRecord book(
      int id,
      List<String> titles,
      List<Contribution> contributions,
      Subject subject,
      String bookshelf) {
    return book(
        id,
        titles,
        List.of(),
        contributions,
        List.of(subject),
        List.of(bookshelf),
        List.of("en"),
        List.of(),
        null);
  }

  private static GutenbergRecord book(
      int id,
      List<String> titles,
      List<String> alternativeTitles,
      List<Contribution> contributions,
      List<Subject> subjects,
      List<String> bookshelves,
      List<String> languages,
      List<BookFile> files,
      @Nullable ReadingEase readingEase) {
    return new GutenbergRecord(
        id,
        titles,
        alternativeTitles,
        "Text",
        LocalDate.of(1998, 6, 1),
        "Public domain in the USA.",
        208430,
        List.of("A note"),
        "A summary",
        "Some credits",
        readingEase,
        languages,
        subjects,
        bookshelves,
        contributions,
        files);
  }

  private static BookFile file(String name, FileKind kind, String charset) {
    return new BookFile(
        name,
        kind,
        "application/octet-stream",
        charset,
        1000,
        LocalDateTime.of(2026, 10, 1, 9, 21));
  }

  private List<String> contributions(int bookId) {
    return jdbc.sql(
            """
            SELECT role || ' ' || name FROM book_contribution
            JOIN contributor ON contributor.id = contributor_id
            WHERE book_id = ? ORDER BY position
            """)
        .param(bookId)
        .query(String.class)
        .list();
  }

  private List<String> subjects(int bookId) {
    return jdbc.sql(
            """
            SELECT vocabulary || ' ' || name FROM book_subject
            JOIN subject ON subject.id = subject_id
            WHERE book_id = ? ORDER BY 1
            """)
        .param(bookId)
        .query(String.class)
        .list();
  }

  private List<String> bookshelves(int bookId) {
    return jdbc.sql(
            """
            SELECT name FROM book_bookshelf JOIN bookshelf ON bookshelf.id = bookshelf_id
            WHERE book_id = ? ORDER BY 1
            """)
        .param(bookId)
        .query(String.class)
        .list();
  }

  private List<String> languages(int bookId) {
    return jdbc.sql("SELECT language FROM book_language WHERE book_id = ? ORDER BY 1")
        .param(bookId)
        .query(String.class)
        .list();
  }

  private List<String> files(int bookId) {
    return jdbc.sql(
            """
            SELECT kind || ' ' || url || ' ' || coalesce(charset, '-') FROM book_file
            WHERE book_id = ? ORDER BY 1
            """)
        .param(bookId)
        .query(String.class)
        .list();
  }

  private List<String> readabilityScores(int bookId) {
    return jdbc.sql(
            """
            SELECT concat_ws(' ', source, formula, value, band, raw_text)
            FROM external_readability_score WHERE book_id = ?
            """)
        .param(bookId)
        .query(String.class)
        .list();
  }

  private int count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
  }

  /** Every row of every catalog table, as text. */
  private List<String> allRows() {
    List<String> rows = new ArrayList<>();
    for (String table :
        List.of(
            "book",
            "book_language",
            "contributor",
            "book_contribution",
            "subject",
            "book_subject",
            "bookshelf",
            "book_bookshelf",
            "book_file",
            "external_readability_score")) {
      rows.addAll(
          jdbc.sql("SELECT '" + table + " ' || t::text FROM " + table + " t ORDER BY 1")
              .query(String.class)
              .list());
    }
    return rows;
  }

  /** The physical location of Austen's row, which changes whenever the row is rewritten. */
  private String contributorRowVersion() {
    return jdbc.sql("SELECT ctid::text FROM contributor WHERE id = 68")
        .query(String.class)
        .single();
  }
}
