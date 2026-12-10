package com.readalyse.gutenberg;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The metadata of one Project Gutenberg ebook, as published in its RDF catalog record.
 *
 * <p>Lists are immutable and never {@code null}; a field Gutenberg leaves out is an empty list or
 * {@code null}. Text values have Unix line breaks and no surrounding whitespace.
 *
 * @param ebookId Gutenberg's ebook number
 * @param titles usually one; a second line holds the subtitle; a few records have none, a few have
 *     one per language
 * @param type DCMI type: {@code Text}, {@code Sound}, {@code Image}, {@code StillImage}, {@code
 *     MovingImage}, {@code Dataset} or {@code Collection}
 * @param rights {@code Public domain in the USA.} or a copyright notice
 * @param descriptions free-text notes from Gutenberg's cataloguers
 * @param summary the {@code marc520} summary; the first one when Gutenberg gives two
 * @param credits the {@code marc508} production credits; the first one when Gutenberg gives two
 * @param readingEase Gutenberg's own readability score ({@code marc908})
 * @param languages ISO 639 codes
 */
public record GutenbergRecord(
    int ebookId,
    List<String> titles,
    List<String> alternativeTitles,
    @Nullable String type,
    @Nullable LocalDate issued,
    @Nullable String rights,
    int downloads,
    List<String> descriptions,
    @Nullable String summary,
    @Nullable String credits,
    @Nullable ReadingEase readingEase,
    List<String> languages,
    List<Subject> subjects,
    List<String> bookshelves,
    List<Contribution> contributions,
    List<BookFile> files) {

  /** This record with another download count. */
  public GutenbergRecord withDownloads(int downloads) {
    return new GutenbergRecord(
        ebookId,
        titles,
        alternativeTitles,
        type,
        issued,
        rights,
        downloads,
        descriptions,
        summary,
        credits,
        readingEase,
        languages,
        subjects,
        bookshelves,
        contributions,
        files);
  }

  /** This record with only the files of the given kinds. */
  public GutenbergRecord withFiles(Set<FileKind> kinds) {
    List<BookFile> kept = files.stream().filter(file -> kinds.contains(file.kind())).toList();
    if (kept.size() == files.size()) {
      return this;
    }
    return new GutenbergRecord(
        ebookId,
        titles,
        alternativeTitles,
        type,
        issued,
        rights,
        downloads,
        descriptions,
        summary,
        credits,
        readingEase,
        languages,
        subjects,
        bookshelves,
        contributions,
        kept);
  }

  /**
   * A subject heading or classification.
   *
   * @param vocabulary {@code LCSH} (Library of Congress Subject Headings) or {@code LCC} (Library
   *     of Congress Classification)
   */
  public record Subject(String vocabulary, String value) {}

  /**
   * A person or organisation in one role.
   *
   * @param role MARC relator code: {@code cre} for the creator, otherwise the {@code marcrel}
   *     property name ({@code ill}, {@code trl}, {@code edt}, ...)
   */
  public record Contribution(String role, Agent agent) {}

  /**
   * A contributor. The same agent object is shared by all of its contributions in one record.
   *
   * @param id Gutenberg's agent number, stable across records
   * @param name usually "Last, First"
   * @param birthYear negative before the common era
   */
  public record Agent(
      int id,
      String name,
      List<String> aliases,
      @Nullable Integer birthYear,
      @Nullable Integer deathYear,
      List<String> webpages) {}

  /**
   * A downloadable file of the ebook.
   *
   * @param mediaType without parameters; the most specific one when Gutenberg lists several
   * @param charset the {@code charset} parameter of a text format, in lower case
   * @param size in bytes
   * @param modified Gutenberg's server time, no zone given
   */
  public record BookFile(
      String url,
      FileKind kind,
      String mediaType,
      @Nullable String charset,
      long size,
      @Nullable LocalDateTime modified) {}

  /** What a file is used for. */
  public enum FileKind {
    EPUB_IMAGES,
    EPUB_NOIMAGES,
    TXT,
    HTML,
    COVER,
    AUDIO,
    OTHER
  }

  /**
   * Gutenberg's Flesch Reading Ease score.
   *
   * @param score usually 0–100; lower is harder
   * @param gradeBand as Gutenberg writes it, for example {@code 8th & 9th grade} or {@code
   *     College-level}
   * @param rawText the original {@code marc908} text
   */
  public record ReadingEase(double score, String gradeBand, String rawText) {}
}
