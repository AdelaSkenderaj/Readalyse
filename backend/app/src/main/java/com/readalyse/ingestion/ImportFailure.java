package com.readalyse.ingestion;

/** A record that an import run could not import, and why. */
public record ImportFailure(int bookId, String message) {}
