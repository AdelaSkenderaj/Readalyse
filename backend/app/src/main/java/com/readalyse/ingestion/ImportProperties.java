package com.readalyse.ingestion;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * @param chunkSize the number of records written in one transaction
 * @param maxEntrySize the largest catalog record that is read; a larger one fails without being
 *     read
 * @param keptDumps the number of downloaded dumps kept in the blob store
 * @param downloadAttempts the tries for a download that fails for a temporary reason
 * @param retryDelay the wait before the second try; it doubles before each further one
 */
@ConfigurationProperties("readalyse.import")
record ImportProperties(
    int chunkSize,
    DataSize maxEntrySize,
    int keptDumps,
    int downloadAttempts,
    Duration retryDelay) {}
