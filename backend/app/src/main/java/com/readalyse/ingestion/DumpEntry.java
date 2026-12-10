package com.readalyse.ingestion;

import com.readalyse.gutenberg.ParseResult;

/**
 * One catalog record from the dump. The book ID comes from the entry's name, so it is known even
 * when the record can't be read.
 */
record DumpEntry(int bookId, ParseResult result) {}
