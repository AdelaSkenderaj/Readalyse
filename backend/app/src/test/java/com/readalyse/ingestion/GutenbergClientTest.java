package com.readalyse.ingestion;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.readalyse.ingestion.Download.Validators;
import com.readalyse.storage.BlobStore;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

class GutenbergClientTest {

  private static final byte[] DUMP = "catalog dump".getBytes(UTF_8);
  private static final String LAST_MODIFIED = "Sun, 15 Nov 2026 15:40:13 GMT";

  private final Map<String, byte[]> stored = new ConcurrentHashMap<>();
  private final List<Headers> requests = new CopyOnWriteArrayList<>();
  private final BlobStore blobs =
      new BlobStore() {
        @Override
        public long write(String key, InputStream content) throws IOException {
          byte[] bytes = content.readAllBytes();
          stored.put(key, bytes);
          return bytes.length;
        }

        @Override
        public InputStream read(String key) {
          return new ByteArrayInputStream(stored.get(key));
        }

        @Override
        public void delete(String key) {
          stored.remove(key);
        }
      };
  private volatile HttpHandler catalog = exchange -> respond(exchange, 500, new byte[0]);
  private HttpServer gutenberg;

  @BeforeEach
  void startGutenberg() throws IOException {
    gutenberg = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    gutenberg.createContext(
        "/cache/epub/feeds/rdf-files.tar.bz2",
        exchange -> {
          requests.add(exchange.getRequestHeaders());
          catalog.handle(exchange);
        });
    gutenberg.start();
  }

  @AfterEach
  void stopGutenberg() {
    gutenberg.stop(0);
  }

  @Test
  void storesTheCatalogAndReturnsItsValidators() throws Exception {
    catalog =
        exchange -> {
          exchange.getResponseHeaders().add("ETag", "\"v1\"");
          exchange.getResponseHeaders().add("Last-Modified", LAST_MODIFIED);
          respond(exchange, 200, DUMP);
        };

    Download result = client(Duration.ZERO).downloadCatalog("dumps/1/rdf-files.tar.bz2", null);

    assertThat(result)
        .isEqualTo(new Download.Downloaded(DUMP.length, new Validators("\"v1\"", LAST_MODIFIED)));
    assertThat(stored.get("dumps/1/rdf-files.tar.bz2")).isEqualTo(DUMP);
  }

  @Test
  void sendsTheValidatorsAndStoresNothingWhenTheCatalogIsUnchanged() throws Exception {
    catalog = exchange -> respond(exchange, 304, new byte[0]);

    Download result =
        client(Duration.ZERO)
            .downloadCatalog("dumps/2/rdf-files.tar.bz2", new Validators("\"v1\"", LAST_MODIFIED));

    assertThat(result).isEqualTo(new Download.NotModified());
    assertThat(stored).isEmpty();
    assertThat(requests.getFirst().getFirst("If-None-Match")).isEqualTo("\"v1\"");
    assertThat(requests.getFirst().getFirst("If-Modified-Since")).isEqualTo(LAST_MODIFIED);
  }

  @Test
  void storesNothingWhenGutenbergAnswersWithAnError() {
    catalog = exchange -> respond(exchange, 503, "busy".getBytes(UTF_8));

    assertThatThrownBy(() -> client(Duration.ZERO).downloadCatalog("dumps/3/rdf.tar.bz2", null))
        .isInstanceOf(HttpServerErrorException.class);
    assertThat(stored).isEmpty();
  }

  @Test
  void storesNothingWhenTheDownloadIsCutOff() {
    catalog =
        exchange -> {
          exchange.sendResponseHeaders(200, DUMP.length * 10L);
          exchange.getResponseBody().write(DUMP);
          exchange.getResponseBody().flush();
          exchange.close();
        };

    assertThatThrownBy(() -> client(Duration.ZERO).downloadCatalog("dumps/4/rdf.tar.bz2", null))
        .isInstanceOf(ResourceAccessException.class)
        .hasMessageContaining("Premature EOF");
    assertThat(stored).isEmpty();
  }

  @Test
  void spacesRequestsByTheMinimumInterval() throws Exception {
    catalog = exchange -> respond(exchange, 304, new byte[0]);
    GutenbergClient client = client(Duration.ofMillis(300));

    long start = System.nanoTime();
    client.downloadCatalog("dumps/5/rdf.tar.bz2", null);
    client.downloadCatalog("dumps/5/rdf.tar.bz2", null);

    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .isGreaterThanOrEqualTo(Duration.ofMillis(300));
    assertThat(requests).hasSize(2);
  }

  private GutenbergClient client(Duration minRequestInterval) {
    String baseUrl = "http://127.0.0.1:" + gutenberg.getAddress().getPort();
    return new GutenbergClient(
        new GutenbergProperties(
            baseUrl, minRequestInterval, Duration.ofSeconds(2), Duration.ofSeconds(2)),
        blobs);
  }

  private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
    exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
    exchange.getResponseBody().write(body);
    exchange.close();
  }
}
