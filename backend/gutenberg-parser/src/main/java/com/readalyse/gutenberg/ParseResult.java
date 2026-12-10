package com.readalyse.gutenberg;

import java.util.List;

/** The outcome of parsing one RDF record. A failure never stops the parsing of other records. */
public sealed interface ParseResult {

  record Success(GutenbergRecord record) implements ParseResult {}

  /**
   * The record is unusable: the XML is broken, or a value Gutenberg always formats one way is not.
   */
  record Failure(List<ParseError> errors) implements ParseResult {}

  /**
   * @param field the element the problem is in, such as {@code pgterms:marc908}, or {@code
   *     document} for broken XML
   */
  record ParseError(String field, String message) {}
}
