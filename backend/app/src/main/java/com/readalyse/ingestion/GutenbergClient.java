package com.readalyse.ingestion;

import com.readalyse.ingestion.Download.Validators;
import com.readalyse.storage.BlobStore;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Downloads files from Project Gutenberg into the blob store. Gutenberg blocks clients that send
 * requests in quick succession, so request starts are spaced at least the configured interval
 * apart.
 */
@Component
public class GutenbergClient {

  private static final String CATALOG_PATH = "/cache/epub/feeds/rdf-files.tar.bz2";

  private final RestClient http;
  private final BlobStore blobs;
  private final long minIntervalNanos;
  private long nextRequestAt = System.nanoTime();

  GutenbergClient(GutenbergProperties properties, BlobStore blobs) {
    var requests = new SimpleClientHttpRequestFactory();
    requests.setConnectTimeout(properties.connectTimeout());
    // A socket read timeout, so a download that stalls halfway fails instead of hanging.
    requests.setReadTimeout(properties.readTimeout());
    this.http =
        RestClient.builder()
            .requestFactory(requests)
            .baseUrl(properties.baseUrl())
            .defaultHeader(HttpHeaders.USER_AGENT, "Readalyse")
            .build();
    this.blobs = blobs;
    this.minIntervalNanos = properties.minRequestInterval().toNanos();
  }

  /**
   * Stores Gutenberg's RDF catalog dump under the key, unless it is unchanged since the download
   * that returned {@code previous}.
   */
  public Download downloadCatalog(String key, @Nullable Validators previous)
      throws InterruptedException {
    return download(CATALOG_PATH, key, previous);
  }

  private Download download(String path, String key, @Nullable Validators previous)
      throws InterruptedException {
    awaitTurn();
    return http.get()
        .uri(path)
        .headers(
            headers -> {
              if (previous != null && previous.etag() != null) {
                headers.setIfNoneMatch(previous.etag());
              }
              if (previous != null && previous.lastModified() != null) {
                headers.set(HttpHeaders.IF_MODIFIED_SINCE, previous.lastModified());
              }
            })
        .exchange(
            (request, response) -> {
              HttpStatusCode status = response.getStatusCode();
              if (status.isSameCodeAs(HttpStatus.NOT_MODIFIED)) {
                return new Download.NotModified();
              }
              if (!status.isSameCodeAs(HttpStatus.OK)) {
                throw response.createException();
              }
              HttpHeaders headers = response.getHeaders();
              long size = blobs.write(key, response.getBody());
              return new Download.Downloaded(
                  size,
                  new Validators(headers.getETag(), headers.getFirst(HttpHeaders.LAST_MODIFIED)));
            });
  }

  /** Reserves the next free request slot and sleeps until it starts. */
  private void awaitTurn() throws InterruptedException {
    long wait;
    synchronized (this) {
      long now = System.nanoTime();
      long start = nextRequestAt - now > 0 ? nextRequestAt : now;
      nextRequestAt = start + minIntervalNanos;
      wait = start - now;
    }
    if (wait > 0) {
      Thread.sleep(Duration.ofNanos(wait));
    }
  }
}
