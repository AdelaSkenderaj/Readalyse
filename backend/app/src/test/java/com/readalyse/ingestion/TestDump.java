package com.readalyse.ingestion;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;

/** Builds a catalog dump in Gutenberg's layout: a bzip2-compressed tar of RDF documents. */
public final class TestDump {

  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private final TarArchiveOutputStream tar;

  public TestDump() {
    try {
      tar = new TarArchiveOutputStream(new BZip2CompressorOutputStream(bytes));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Books {@code first} to {@code last}, each titled "Book n" with n downloads. */
  public TestDump books(int first, int last) {
    for (int id = first; id <= last; id++) {
      book(id, "Book " + id, id);
    }
    return this;
  }

  TestDump book(int id, String title, int downloads) {
    return entry(id, record(id, title, downloads, 1800));
  }

  TestDump entry(int bookId, String content) {
    return file("cache/epub/" + bookId + "/pg" + bookId + ".rdf", content.getBytes(UTF_8));
  }

  TestDump file(String name, byte[] content) {
    var entry = new TarArchiveEntry(name);
    entry.setSize(content.length);
    return add(entry, content);
  }

  TestDump directory(String name) {
    return add(new TarArchiveEntry(name), new byte[0]);
  }

  TestDump symbolicLink(String name, String target) {
    var entry = new TarArchiveEntry(name, TarArchiveEntry.LF_SYMLINK);
    entry.setLinkName(target);
    return add(entry, new byte[0]);
  }

  public byte[] build() {
    try {
      tar.close();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return bytes.toByteArray();
  }

  /** A record with one creator, agent n, whose ID matches the book's. */
  static String record(int id, String title, int downloads, int authorBirthYear) {
    return """
        <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
            xmlns:dcterms="http://purl.org/dc/terms/"
            xmlns:pgterms="http://www.gutenberg.org/2009/pgterms/"
            xml:base="http://www.gutenberg.org/">
          <pgterms:ebook rdf:about="ebooks/%1$d">
            <dcterms:title>%2$s</dcterms:title>
            <pgterms:downloads>%3$d</pgterms:downloads>
            <dcterms:language><rdf:Description><rdf:value>en</rdf:value></rdf:Description></dcterms:language>
            <dcterms:creator>
              <pgterms:agent rdf:about="2009/agents/%1$d">
                <pgterms:name>Author %1$d</pgterms:name>
                <pgterms:birthdate>%4$d</pgterms:birthdate>
              </pgterms:agent>
            </dcterms:creator>
          </pgterms:ebook>
        </rdf:RDF>
        """
        .formatted(id, title, downloads, authorBirthYear);
  }

  private TestDump add(TarArchiveEntry entry, byte[] content) {
    try {
      tar.putArchiveEntry(entry);
      tar.write(content);
      tar.closeArchiveEntry();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return this;
  }
}
