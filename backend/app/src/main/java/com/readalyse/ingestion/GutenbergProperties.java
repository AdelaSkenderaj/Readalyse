package com.readalyse.ingestion;

import java.net.URI;
import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param baseUrl where Gutenberg's files are downloaded from
 * @param minRequestInterval the least time between the starts of two requests
 * @param connectTimeout the longest wait for a connection
 * @param readTimeout the longest wait for any read, including each read of a response body
 */
@ConfigurationProperties("readalyse.gutenberg")
record GutenbergProperties(
    String baseUrl, Duration minRequestInterval, Duration connectTimeout, Duration readTimeout) {

  private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

  /** Without TLS, anyone on the network path could replace the catalog with their own. */
  GutenbergProperties {
    URI url = URI.create(baseUrl);
    boolean loopback =
        "http".equalsIgnoreCase(url.getScheme()) && LOOPBACK_HOSTS.contains(url.getHost());
    if (!"https".equalsIgnoreCase(url.getScheme()) && !loopback) {
      throw new IllegalArgumentException("The Gutenberg base URL must use https: " + baseUrl);
    }
  }
}
