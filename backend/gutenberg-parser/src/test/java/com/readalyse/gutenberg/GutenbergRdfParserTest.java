package com.readalyse.gutenberg;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.readalyse.gutenberg.GutenbergRecord.Agent;
import com.readalyse.gutenberg.GutenbergRecord.BookFile;
import com.readalyse.gutenberg.GutenbergRecord.Contribution;
import com.readalyse.gutenberg.GutenbergRecord.FileKind;
import com.readalyse.gutenberg.GutenbergRecord.ReadingEase;
import com.readalyse.gutenberg.GutenbergRecord.Subject;
import com.readalyse.gutenberg.ParseResult.Failure;
import com.readalyse.gutenberg.ParseResult.ParseError;
import com.readalyse.gutenberg.ParseResult.Success;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class GutenbergRdfParserTest {

  /** A minimal record around the given properties, for cases no real record shows. */
  private static final String RECORD =
      """
      <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
          xmlns:dcterms="http://purl.org/dc/terms/"
          xmlns:pgterms="http://www.gutenberg.org/2009/pgterms/">
        <pgterms:ebook rdf:about="ebooks/7">%s</pgterms:ebook>
      </rdf:RDF>
      """;

  private final GutenbergRdfParser parser = new GutenbergRdfParser();

  @ParameterizedTest
  @MethodSource("fixtures")
  void parsesEveryFixture(String fixture) {
    GutenbergRecord book = parseFixture(fixture);

    assertThat("pg" + book.ebookId() + ".rdf").isEqualTo(fixture);
  }

  @Test
  void readsEveryCapturedFieldOfATypicalRecord() {
    GutenbergRecord book = parseFixture("pg1342.rdf");

    assertThat(book.titles()).containsExactly("Pride and Prejudice");
    assertThat(book.type()).isEqualTo("Text");
    assertThat(book.issued()).isEqualTo(LocalDate.of(1998, 6, 1));
    assertThat(book.rights()).isEqualTo("Public domain in the USA.");
    assertThat(book.downloads()).isEqualTo(208430);
    assertThat(book.descriptions()).hasSize(2);
    assertThat(book.summary()).startsWith("\"Pride and Prejudice\" by Jane Austen is a novel");
    assertThat(book.credits()).endsWith("The Internet Archive)\nUpdated: 2022-11-12.");
    assertThat(book.readingEase())
        .isEqualTo(
            new ReadingEase(
                69.2,
                "8th & 9th grade",
                "Reading ease score: 69.2 (8th & 9th grade). Neither easy nor difficult to read."));
    assertThat(book.languages()).containsExactly("en");
    assertThat(book.subjects())
        .hasSize(8)
        .contains(new Subject("LCSH", "England -- Fiction"), new Subject("LCC", "PR"));
    assertThat(book.bookshelves()).hasSize(6).contains("Harvard Classics", "Category: Romance");
    assertThat(book.contributions())
        .containsExactly(
            new Contribution(
                "cre",
                new Agent(
                    68,
                    "Austen, Jane",
                    List.of(),
                    1775,
                    1817,
                    List.of("https://en.wikipedia.org/wiki/Jane_Austen"))));
  }

  @Test
  void groupsFilesByUseWithOneEntryPerFile() {
    GutenbergRecord book = parseFixture("pg1342.rdf");

    assertThat(book.files().stream().collect(groupingBy(BookFile::kind, counting())))
        .isEqualTo(
            Map.of(
                FileKind.EPUB_IMAGES, 2L,
                FileKind.EPUB_NOIMAGES, 1L,
                FileKind.TXT, 2L,
                FileKind.HTML, 2L,
                FileKind.COVER, 2L,
                FileKind.OTHER, 5L));
    assertThat(book.files())
        .contains(
            new BookFile(
                "https://www.gutenberg.org/ebooks/1342.txt.utf-8",
                FileKind.TXT,
                "text/plain",
                "utf-8",
                772386,
                LocalDateTime.parse("2026-10-01T09:21:01.049605")))
        .filteredOn(file -> file.mediaType().equals("application/zip"))
        .hasSize(1);
  }

  @Test
  void groupsAudioVideoAndTextWithoutUtf8() {
    assertThat(parseFixture("pg10260.rdf").files())
        .extracting(BookFile::kind)
        .containsExactly(FileKind.AUDIO, FileKind.OTHER);
    assertThat(parseFixture("pg5212.rdf").files())
        .extracting(BookFile::kind, BookFile::mediaType, BookFile::charset)
        .containsExactlyInAnyOrder(
            tuple(FileKind.OTHER, "video/mpeg", null),
            tuple(FileKind.TXT, "text/plain", "us-ascii"),
            tuple(FileKind.OTHER, "application/rdf+xml", null),
            tuple(FileKind.COVER, "image/jpeg", null),
            tuple(FileKind.COVER, "image/jpeg", null));
  }

  @Test
  void treatsAZippedTextAsAZip() {
    ParseResult result =
        parseRecord(
            """
            <dcterms:hasFormat><pgterms:file rdf:about="https://www.gutenberg.org/files/7/7.zip">
              <dcterms:extent>10</dcterms:extent>
              <dcterms:format><rdf:Description>
                <rdf:value>text/plain; charset=us-ascii</rdf:value>
              </rdf:Description></dcterms:format>
              <dcterms:format><rdf:Description>
                <rdf:value>application/zip</rdf:value>
              </rdf:Description></dcterms:format>
            </pgterms:file></dcterms:hasFormat>
            """);

    assertThat(record(result).files())
        .containsExactly(
            new BookFile(
                "https://www.gutenberg.org/files/7/7.zip",
                FileKind.OTHER,
                "application/zip",
                null,
                10,
                null));
  }

  @Test
  void readsEveryContributorRole() {
    assertThat(parseFixture("pg25344.rdf").contributions())
        .extracting(Contribution::role)
        .containsExactly("cre", "egr", "ill", "ill");
    assertThat(parseFixture("pg70850.rdf").contributions())
        .extracting(contribution -> contribution.role() + ": " + contribution.agent().name())
        .containsExactly(
            "cre: Ptolemy",
            "adp: Proclus",
            "oth: Ranger, Philip, active 1615-1631",
            "trl: Ashmand, J. M.");
  }

  @Test
  void resolvesAgentReferencesWithinTheRecord() {
    List<Contribution> contributions = parseFixture("pg78335.rdf").contributions();

    assertThat(contributions)
        .extracting(contribution -> contribution.role() + ": " + contribution.agent().name())
        .containsExactly(
            "cre: Grant, Ethel Watts Mumford",
            "ill: Grant, Ethel Watts Mumford",
            "ill: Mizner, Addison");
    assertThat(contributions.get(1).agent()).isSameAs(contributions.get(0).agent());
  }

  @Test
  void readsBirthYearsBeforeTheCommonEra() {
    Agent homer = parseFixture("pg1727.rdf").contributions().getFirst().agent();

    assertThat(homer.name()).isEqualTo("Homer");
    assertThat(homer.birthYear()).isEqualTo(-750);
    assertThat(homer.deathYear()).isEqualTo(-650);
  }

  @Test
  void keepsQuotesInNamesAsWritten() {
    Agent ellis = parseFixture("pg42474.rdf").contributions().getFirst().agent();

    assertThat(ellis.aliases()).contains("Adams, Capt. \"Bruin\"");
  }

  @Test
  void putsEachPartOfATitleOnItsOwnLine() {
    assertThat(parseFixture("pg1727.rdf").titles())
        .containsExactly(
            "The Odyssey\n"
                + "Rendered into English prose for the use of those who cannot read the original");
    assertThat(parseFixture("pg42474.rdf").alternativeTitles())
        .containsExactly(
            "One Thousand Mythological Characters Briefly Described\n"
                + "Adapted to Private Schools, High Schools and Academies");
    assertThat(parseFixture("pg78008.rdf").titles())
        .containsExactly("\"Hauska tutustua!\"\nViisunikkarin elämyksiä Lännen kultamaassa");
    assertThat(parseFixture("pg70850.rdf").titles().getFirst())
        .startsWith("Ptolemy's Tetrabiblos\nor Quadripartite, being four books");
  }

  @Test
  void splitsTitlesInLinearTime() {
    String spaces = " ".repeat(100_000);
    String title = "a" + spaces + "b : $b c" + spaces + "d";

    ParseResult result =
        assertTimeoutPreemptively(
            Duration.ofSeconds(5),
            () -> parseRecord("<dcterms:title>" + title + "</dcterms:title>"));

    assertThat(record(result).titles()).containsExactly("a" + spaces + "b\nc" + spaces + "d");
  }

  @Test
  void resolvesGutenbergsOwnPagesAgainstItsSite() {
    Agent agent = parseFixture("pg30254.rdf").contributions().getFirst().agent();

    assertThat(agent.webpages()).contains("https://www.gutenberg.org/ebooks/author/49");
  }

  @Test
  void rejectsLinksThatAreNotWebUrls() {
    ParseResult result =
        parseRecord(
            """
            <dcterms:creator>
              <pgterms:agent rdf:about="2009/agents/1">
                <pgterms:name>Someone</pgterms:name>
                <pgterms:webpage rdf:resource="javascript:alert(1)"/>
              </pgterms:agent>
            </dcterms:creator>
            <dcterms:hasFormat>
              <pgterms:file rdf:about="file:///etc/passwd">
                <dcterms:format><rdf:Description><rdf:value>text/plain</rdf:value></rdf:Description></dcterms:format>
              </pgterms:file>
            </dcterms:hasFormat>
            """);

    assertThat(result)
        .isInstanceOfSatisfying(
            Failure.class,
            failure ->
                assertThat(failure.errors())
                    .extracting(ParseError::field)
                    .containsExactly("dcterms:creator", "dcterms:hasFormat"));
  }

  @Test
  void readsSeveralLanguagesAndTitles() {
    assertThat(parseFixture("pg20738.rdf").languages()).containsExactly("en", "es", "tl");
    assertThat(parseFixture("pg54567.rdf").titles())
        .containsExactly("Bizarre Happenings Eyewitnessed Over Two Decades", "二十年目睹之怪現狀");
  }

  @Test
  void acceptsRecordsWithoutOptionalFields() {
    GutenbergRecord minimal = parseFixture("pg90907.rdf");

    assertThat(minimal.titles()).isEmpty();
    assertThat(minimal.contributions()).isEmpty();
    assertThat(minimal.subjects()).isEmpty();
    assertThat(minimal.summary()).isNull();
    assertThat(minimal.readingEase()).isNull();
    assertThat(parseFixture("pg70251.rdf").files()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          Reading ease score: 92.3 (5th grade). Very easy to read.                       | 92.3 | 5th grade
          Reading ease score: 84.1 (6th grade). Easy to read.                            | 84.1 | 6th grade
          Reading ease score: 71.6 (7th grade). Fairly easy to read.                     | 71.6 | 7th grade
          Reading ease score: 69.2 (8th & 9th grade). Neither easy nor difficult to read. | 69.2 | 8th & 9th grade
          Reading ease score: 55.0 (10th to 12th grade). Somewhat difficult to read.     | 55.0 | 10th to 12th grade
          Reading ease score: 46.8 (College-level). Difficult to read.                   | 46.8 | College-level
          Reading ease score: 21.5 (College graduate level). Very difficult to read.     | 21.5 | College graduate level
          Reading ease score: 0.7 (Professional level). Extremely difficult to read.     | 0.7  | Professional level
          """)
  void parsesEveryReadingEaseForm(String marc908, double score, String gradeBand) {
    assertThat(GutenbergRdfParser.readingEase(marc908))
        .isEqualTo(new ReadingEase(score, gradeBand, marc908));
  }

  @Test
  void rejectsReadingEaseScoresTooLargeForANumber() {
    String score = "9".repeat(400);

    assertThat(
            GutenbergRdfParser.readingEase("Reading ease score: " + score + " (5th grade). Easy."))
        .isNull();
  }

  @Test
  void keepsTheFirstOfRepeatedSummaries() {
    ParseResult result =
        parseRecord(
            "<pgterms:marc520>First</pgterms:marc520><pgterms:marc520>Second</pgterms:marc520>");

    assertThat(record(result).summary()).isEqualTo("First");
  }

  @Test
  void composesDecomposedCharacters() {
    ParseResult result = parseRecord("<dcterms:title>Les Misérables</dcterms:title>");

    assertThat(record(result).titles()).containsExactly("Les Misérables");
  }

  @Test
  void reportsEveryInvalidValue() {
    ParseResult result =
        parseRecord(
            """
            <pgterms:downloads>many</pgterms:downloads>
            <dcterms:issued>yesterday</dcterms:issued>
            <pgterms:marc908>Reading ease: easy</pgterms:marc908>
            <dcterms:title>Still read</dcterms:title>
            """);

    assertThat(result)
        .isInstanceOfSatisfying(
            Failure.class,
            failure ->
                assertThat(failure.errors())
                    .extracting(ParseError::field)
                    .containsExactly("pgterms:downloads", "dcterms:issued", "pgterms:marc908"));
  }

  @Test
  void failsOnBrokenXml() {
    ParseResult result = parseRecord("<dcterms:title>Unclosed</dcterms:title");

    assertThat(result)
        .isInstanceOfSatisfying(
            Failure.class,
            failure ->
                assertThat(failure.errors())
                    .extracting(ParseError::field)
                    .containsExactly("document"));
  }

  @Test
  void failsWithoutAnEbook() {
    ParseResult result =
        parse("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"/>");

    assertThat(result).isEqualTo(new Failure(List.of(new ParseError("pgterms:ebook", "missing"))));
  }

  @Test
  void neverReadsExternalEntities(@TempDir Path directory) throws IOException {
    Path secret = Files.writeString(directory.resolve("secret.txt"), "TOP-SECRET");
    String document =
        "<!DOCTYPE rdf:RDF [<!ENTITY xxe SYSTEM \"%s\">]>".formatted(secret.toUri())
            + RECORD.formatted("<dcterms:title>&xxe;</dcterms:title>");

    ParseResult result = parse(document);

    assertThat(result).isInstanceOf(Failure.class);
    assertThat(result.toString()).doesNotContain("TOP-SECRET");
  }

  static Stream<String> fixtures() throws IOException, URISyntaxException {
    Path directory =
        Path.of(
            Objects.requireNonNull(GutenbergRdfParserTest.class.getResource("/fixtures/rdf"))
                .toURI());
    try (Stream<Path> files = Files.list(directory)) {
      return files
          .map(file -> file.getFileName().toString())
          .filter(name -> name.endsWith(".rdf"))
          .sorted()
          .toList()
          .stream();
    }
  }

  private GutenbergRecord parseFixture(String fixture) {
    try (InputStream rdf = getClass().getResourceAsStream("/fixtures/rdf/" + fixture)) {
      return record(parser.parse(Objects.requireNonNull(rdf, fixture)));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private ParseResult parseRecord(String properties) {
    return parse(RECORD.formatted(properties));
  }

  private ParseResult parse(String document) {
    return parser.parse(new ByteArrayInputStream(document.getBytes(UTF_8)));
  }

  private static GutenbergRecord record(ParseResult result) {
    if (result instanceof Success(GutenbergRecord book)) {
      return book;
    }
    throw new AssertionError("Expected a parsed record, got " + result);
  }
}
