package com.readalyse.gutenberg;

import static javax.xml.stream.XMLStreamConstants.END_ELEMENT;
import static javax.xml.stream.XMLStreamConstants.START_ELEMENT;

import com.readalyse.gutenberg.GutenbergRecord.Agent;
import com.readalyse.gutenberg.GutenbergRecord.BookFile;
import com.readalyse.gutenberg.GutenbergRecord.Contribution;
import com.readalyse.gutenberg.GutenbergRecord.FileKind;
import com.readalyse.gutenberg.GutenbergRecord.ReadingEase;
import com.readalyse.gutenberg.GutenbergRecord.Subject;
import com.readalyse.gutenberg.ParseResult.Failure;
import com.readalyse.gutenberg.ParseResult.ParseError;
import com.readalyse.gutenberg.ParseResult.Success;
import java.io.InputStream;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.jspecify.annotations.Nullable;

/**
 * Parses one Project Gutenberg RDF/XML catalog record ({@code pg<id>.rdf}) in a single streaming
 * pass.
 *
 * <p>All records come from the same generator, so the parser reads that layout directly instead of
 * building an RDF graph. Properties the catalog does not use are skipped. A DTD is ignored, so the
 * entities it declares are never expanded: a document that uses one fails.
 */
public final class GutenbergRdfParser {

  private static final String RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";
  private static final String DCTERMS = "http://purl.org/dc/terms/";
  private static final String PGTERMS = "http://www.gutenberg.org/2009/pgterms/";
  private static final String MARCREL = "http://id.loc.gov/vocabulary/relators/";

  /** Elements nested in a property whose text is read; the others are read for their URI. */
  private static final Set<String> TEXT_ELEMENTS =
      Set.of("value", "name", "alias", "birthdate", "deathdate", "extent", "modified");

  /**
   * Gutenberg's scores lie between 0 and 100. At most three digits before the point, so that no
   * score parses to infinity.
   */
  private static final Pattern READING_EASE =
      Pattern.compile("Reading ease score: (-?\\d{1,3}(?:\\.\\d+)?) \\(([^)]+)\\)\\. [^.]+\\.");

  /**
   * A MARC subfield code left in a title (" : $b subtitle", "\n$b ...", " $v Volume 3"). It marks
   * where the next part of the title starts. The ISBD punctuation in front of it is removed in
   * code: a pattern that also matched the spaces around that punctuation backtracks in cubic time
   * on long runs of spaces.
   */
  private static final Pattern MARC_SUBFIELD = Pattern.compile("\\$[a-z]\\s+");

  private static final String GUTENBERG_SITE = "https://www.gutenberg.org/";

  /** ISBD punctuation that ends a title part in front of a subfield code. */
  private static final String ISBD_PUNCTUATION = ":;/=";

  private final XMLInputFactory factory = XMLInputFactory.newDefaultFactory();

  public GutenbergRdfParser() {
    factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
    factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
  }

  /** Parses one record. Bad input gives a {@link Failure}; the stream is left open. */
  public ParseResult parse(InputStream rdf) {
    try {
      XMLStreamReader xml = factory.createXMLStreamReader(rdf);
      try {
        return new RecordReader(xml).read();
      } finally {
        xml.close();
      }
    } catch (XMLStreamException e) {
      return new Failure(List.of(new ParseError("document", String.valueOf(e.getMessage()))));
    }
  }

  /** Parses a {@code marc908} text, or returns {@code null} if it has another form. */
  static @Nullable ReadingEase readingEase(String marc908) {
    Matcher matcher = READING_EASE.matcher(marc908);
    if (!matcher.matches()) {
      return null;
    }
    return new ReadingEase(Double.parseDouble(matcher.group(1)), matcher.group(2), marc908);
  }

  /** Puts each part of a title on its own line: the main title first, then the subtitle. */
  private static String title(String text) {
    StringBuilder title = new StringBuilder(text.length());
    Matcher subfield = MARC_SUBFIELD.matcher(text);
    int start = 0;
    while (subfield.find()) {
      String part = text.substring(start, subfield.start()).strip();
      if (!part.isEmpty() && ISBD_PUNCTUATION.indexOf(part.charAt(part.length() - 1)) >= 0) {
        part = part.substring(0, part.length() - 1);
      }
      appendLines(title, part);
      start = subfield.end();
    }
    appendLines(title, text.substring(start));
    return title.toString();
  }

  private static void appendLines(StringBuilder title, String text) {
    for (String line : text.split("\n")) {
      String part = line.strip();
      if (!part.isEmpty()) {
        title.append(title.isEmpty() ? "" : "\n").append(part);
      }
    }
  }

  /**
   * Links are shown to readers: other schemes (javascript:, file:) could run code or open files.
   */
  private static boolean isWebUrl(String url) {
    return url.regionMatches(true, 0, "https://", 0, 8)
        || url.regionMatches(true, 0, "http://", 0, 7);
  }

  /**
   * Whether the URL starts with a scheme: a letter, then letters, digits, "+", "-" or ".", then
   * ":".
   */
  private static boolean hasScheme(String url) {
    int colon = url.indexOf(':');
    if (colon <= 0 || !Character.isLetter(url.charAt(0))) {
      return false;
    }
    for (int i = 1; i < colon; i++) {
      char c = url.charAt(i);
      if (!Character.isLetterOrDigit(c) && c != '+' && c != '-' && c != '.') {
        return false;
      }
    }
    return true;
  }

  private static FileKind fileKind(String url, String mediaType) {
    if (mediaType.startsWith("audio/")) {
      return FileKind.AUDIO;
    }
    return switch (mediaType) {
      case "application/epub+zip" ->
          url.endsWith(".noimages") ? FileKind.EPUB_NOIMAGES : FileKind.EPUB_IMAGES;
      case "text/plain" -> FileKind.TXT;
      case "text/html" -> FileKind.HTML;
      default ->
          mediaType.startsWith("image/") && url.contains(".cover.")
              ? FileKind.COVER
              : FileKind.OTHER;
    };
  }

  /** The state of one document; used once. */
  private static final class RecordReader {

    private final XMLStreamReader xml;
    private final List<ParseError> errors = new ArrayList<>();

    private int ebookId;
    private final List<String> titles = new ArrayList<>();
    private final List<String> alternativeTitles = new ArrayList<>();
    private @Nullable String type;
    private @Nullable LocalDate issued;
    private @Nullable String rights;
    private int downloads;
    private final List<String> descriptions = new ArrayList<>();
    private @Nullable String summary;
    private @Nullable String credits;
    private @Nullable ReadingEase readingEase;
    private final List<String> languages = new ArrayList<>();
    private final List<Subject> subjects = new ArrayList<>();
    private final List<String> bookshelves = new ArrayList<>();
    private final List<BookFile> files = new ArrayList<>();

    /** Contributions in document order; agents can be referenced before they are defined. */
    private final List<AgentRole> agentRoles = new ArrayList<>();

    private final Map<Integer, Agent> agents = new HashMap<>();

    private record AgentRole(String role, int agentId) {}

    RecordReader(XMLStreamReader xml) {
      this.xml = xml;
    }

    ParseResult read() throws XMLStreamException {
      if (!moveToEbook()) {
        return new Failure(List.of(new ParseError("pgterms:ebook", "missing")));
      }
      ebookId = id(xml.getAttributeValue(RDF, "about"), "ebooks/", "pgterms:ebook");
      while (xml.nextTag() == START_ELEMENT) {
        readProperty();
      }
      List<Contribution> contributions = contributions();
      if (!errors.isEmpty()) {
        return new Failure(List.copyOf(errors));
      }
      return new Success(
          new GutenbergRecord(
              ebookId,
              List.copyOf(titles),
              List.copyOf(alternativeTitles),
              type,
              issued,
              rights,
              downloads,
              List.copyOf(descriptions),
              summary,
              credits,
              readingEase,
              List.copyOf(languages),
              List.copyOf(subjects),
              List.copyOf(bookshelves),
              contributions,
              List.copyOf(files)));
    }

    private boolean moveToEbook() throws XMLStreamException {
      while (xml.hasNext()) {
        if (xml.next() == START_ELEMENT
            && PGTERMS.equals(xml.getNamespaceURI())
            && "ebook".equals(xml.getLocalName())) {
          return true;
        }
      }
      return false;
    }

    /** Reads one child of {@code pgterms:ebook} and stops at its end tag. */
    private void readProperty() throws XMLStreamException {
      String namespace = xml.getNamespaceURI();
      String name = xml.getLocalName();
      if (DCTERMS.equals(namespace)) {
        readDcterms(name);
      } else if (PGTERMS.equals(namespace)) {
        readPgterms(name);
      } else if (MARCREL.equals(namespace)) {
        readContribution(name, "marcrel:" + name);
      } else {
        nested();
      }
    }

    private void readDcterms(String name) throws XMLStreamException {
      switch (name) {
        case "title" -> titles.add(title(text()));
        case "alternative" -> alternativeTitles.add(title(text()));
        case "type" -> type = first(nested(), "value");
        case "issued" -> issued = parse("dcterms:issued", text(), LocalDate::parse);
        case "rights" -> rights = text();
        case "description" -> descriptions.add(text());
        case "language" -> add(languages, first(nested(), "value"));
        case "subject" -> readSubject();
        case "creator" -> readContribution("cre", "dcterms:creator");
        case "hasFormat" -> readFile();
        default -> nested();
      }
    }

    private void readPgterms(String name) throws XMLStreamException {
      switch (name) {
        case "downloads" -> {
          Integer count = parse("pgterms:downloads", text(), Integer::valueOf);
          downloads = count == null ? 0 : count;
        }
        // A few records repeat these; the first one is Gutenberg's current text.
        case "marc508" -> {
          String text = text();
          credits = credits == null ? text : credits;
        }
        case "marc520" -> {
          String text = text();
          summary = summary == null ? text : summary;
        }
        case "marc908" -> {
          String text = text();
          readingEase = readingEase(text);
          if (readingEase == null) {
            errors.add(new ParseError("pgterms:marc908", "unknown form: " + text));
          }
        }
        case "bookshelf" -> add(bookshelves, first(nested(), "value"));
        default -> nested();
      }
    }

    private void readSubject() throws XMLStreamException {
      Map<String, List<String>> values = nested();
      String value = first(values, "value");
      String vocabulary = first(values, "memberOf");
      if (value == null || vocabulary == null) {
        errors.add(new ParseError("dcterms:subject", "missing value or vocabulary"));
        return;
      }
      subjects.add(new Subject(vocabulary.substring(vocabulary.lastIndexOf('/') + 1), value));
    }

    private void readContribution(String role, String field) throws XMLStreamException {
      String reference = xml.getAttributeValue(RDF, "resource");
      if (reference != null) {
        nested();
        int agentId = id(reference, "2009/agents/", field);
        if (agentId >= 0) {
          agentRoles.add(new AgentRole(role, agentId));
        }
        return;
      }
      Map<String, List<String>> values = nested();
      int agentId = id(first(values, "agent"), "2009/agents/", field);
      String name = first(values, "name");
      if (name == null) {
        errors.add(new ParseError(field, "agent without a name"));
        return;
      }
      if (agentId < 0) {
        return;
      }
      agents.putIfAbsent(
          agentId,
          new Agent(
              agentId,
              name,
              all(values, "alias"),
              parse(field, first(values, "birthdate"), Integer::valueOf),
              parse(field, first(values, "deathdate"), Integer::valueOf),
              webUrls(field, all(values, "webpage"))));
      agentRoles.add(new AgentRole(role, agentId));
    }

    private List<Contribution> contributions() {
      List<Contribution> contributions = new ArrayList<>(agentRoles.size());
      for (AgentRole agentRole : agentRoles) {
        Agent agent = agents.get(agentRole.agentId());
        if (agent == null) {
          errors.add(
              new ParseError("contribution", "agent not in the record: " + agentRole.agentId()));
        } else {
          contributions.add(new Contribution(agentRole.role(), agent));
        }
      }
      return List.copyOf(contributions);
    }

    private void readFile() throws XMLStreamException {
      Map<String, List<String>> values = nested();
      String url = first(values, "file");
      List<String> formats = all(values, "value");
      if (url == null || formats.isEmpty()) {
        errors.add(new ParseError("dcterms:hasFormat", "file without URL or format"));
        return;
      }
      if (!isWebUrl(url)) {
        errors.add(new ParseError("dcterms:hasFormat", "not a web URL: " + url));
        return;
      }
      String format = format(formats);
      int parameters = format.indexOf(';');
      String mediaType =
          (parameters < 0 ? format : format.substring(0, parameters))
              .strip()
              .toLowerCase(Locale.ROOT);
      Long size = parse("dcterms:extent", first(values, "extent"), Long::valueOf);
      files.add(
          new BookFile(
              url,
              fileKind(url, mediaType),
              mediaType,
              parameters < 0 ? null : charset(format.substring(parameters + 1)),
              size == null ? 0 : size,
              parse("dcterms:modified", first(values, "modified"), LocalDateTime::parse)));
    }

    /**
     * Some files have two formats. A zip lists the type of its content as well (text/plain and
     * application/zip): the file is the zip. Others list a generic type next to the specific one
     * (application/octet-stream and application/zip): the specific one is meant.
     */
    private static String format(List<String> formats) {
      String format = formats.getFirst();
      for (String candidate : formats) {
        if (candidate.startsWith("application/zip")) {
          return candidate;
        }
        if (format.startsWith("application/octet-stream")) {
          format = candidate;
        }
      }
      return format;
    }

    private static @Nullable String charset(String parameters) {
      for (String parameter : parameters.split(";")) {
        int equals = parameter.indexOf('=');
        if (equals > 0 && "charset".equalsIgnoreCase(parameter.substring(0, equals).strip())) {
          return parameter.substring(equals + 1).strip().toLowerCase(Locale.ROOT);
        }
      }
      return null;
    }

    /**
     * Reads everything inside the current element up to its end tag. Returns the text of the nested
     * {@link #TEXT_ELEMENTS} and the {@code rdf:about} or {@code rdf:resource} of the other nested
     * elements, by local name, in document order.
     */
    private Map<String, List<String>> nested() throws XMLStreamException {
      Map<String, List<String>> values = new LinkedHashMap<>();
      int depth = 1;
      while (depth > 0) {
        int event = xml.next();
        if (event == END_ELEMENT) {
          depth--;
        } else if (event == START_ELEMENT) {
          String name = xml.getLocalName();
          String value;
          if (TEXT_ELEMENTS.contains(name)) {
            value = text();
          } else {
            depth++;
            value = xml.getAttributeValue(RDF, "about");
            if (value == null) {
              value = xml.getAttributeValue(RDF, "resource");
            }
          }
          if (value != null) {
            values.computeIfAbsent(name, key -> new ArrayList<>(1)).add(value);
          }
        }
      }
      return values;
    }

    /**
     * Reads the text of the current element up to its end tag, with Unix line breaks. A few values
     * are in decomposed Unicode: they are composed (NFC) so equal names compare equal.
     */
    private String text() throws XMLStreamException {
      String text = xml.getElementText();
      if (text.indexOf('\r') >= 0) {
        text = text.replace("\r\n", "\n").replace('\r', '\n');
      }
      if (!Normalizer.isNormalized(text, Normalizer.Form.NFC)) {
        text = Normalizer.normalize(text, Normalizer.Form.NFC);
      }
      return text.strip();
    }

    /** Returns the number at the end of a Gutenberg URI, or -1 after recording an error. */
    private int id(@Nullable String uri, String prefix, String field) {
      if (uri != null && uri.startsWith(prefix)) {
        Integer id = parse(field, uri.substring(prefix.length()), Integer::valueOf);
        if (id != null) {
          return id;
        }
      } else {
        errors.add(new ParseError(field, "expected an ID like " + prefix + "123: " + uri));
      }
      return -1;
    }

    private <T> @Nullable T parse(
        String field, @Nullable String text, Function<String, T> converter) {
      if (text == null) {
        return null;
      }
      try {
        return converter.apply(text);
      } catch (IllegalArgumentException | DateTimeException e) {
        errors.add(new ParseError(field, "invalid value: " + text));
        return null;
      }
    }

    /** Gutenberg's own pages are given relative to its site, the document's xml:base. */
    private List<String> webUrls(String field, List<String> urls) {
      List<String> webUrls = new ArrayList<>(urls.size());
      for (String url : urls) {
        String absolute = hasScheme(url) ? url : GUTENBERG_SITE + url;
        if (isWebUrl(absolute)) {
          webUrls.add(absolute);
        } else {
          errors.add(new ParseError(field, "not a web URL: " + url));
        }
      }
      return List.copyOf(webUrls);
    }

    private static @Nullable String first(Map<String, List<String>> values, String name) {
      List<String> list = values.get(name);
      return list == null ? null : list.getFirst();
    }

    private static List<String> all(Map<String, List<String>> values, String name) {
      return List.copyOf(values.getOrDefault(name, List.of()));
    }

    private static void add(List<String> list, @Nullable String value) {
      if (value != null) {
        list.add(value);
      }
    }
  }
}
