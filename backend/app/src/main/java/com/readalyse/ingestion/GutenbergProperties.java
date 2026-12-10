package com.readalyse.ingestion;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param baseUrl where Gutenberg's files are downloaded from
 * @param minRequestInterval the least time between the starts of two requests
 * @param connectTimeout the longest wait for a connection
 * @param readTimeout the longest wait for any read, including each read of a response body
 */
@ConfigurationProperties("readalyse.gutenberg")
record GutenbergProperties(
    String baseUrl, Duration minRequestInterval, Duration connectTimeout, Duration readTimeout) {}
