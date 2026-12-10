package com.readalyse;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * A local stand-in for Gutenberg that serves the catalog dump, and a temporary blob store folder.
 * Part of every {@link IntegrationTest}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FakeGutenberg implements DisposableBean {

  private final Path storage;

  FakeGutenberg() throws IOException {
    storage = Files.createTempDirectory("readalyse-storage");
  }

  @Bean(destroyMethod = "stop")
  GutenbergServer gutenbergServer() throws IOException {
    return new GutenbergServer();
  }

  @Bean
  DynamicPropertyRegistrar gutenbergProperties(GutenbergServer server) {
    return registry -> {
      registry.add("readalyse.gutenberg.base-url", server::baseUrl);
      registry.add("readalyse.storage.root", storage::toString);
    };
  }

  @Override
  public void destroy() throws IOException {
    try (Stream<Path> files = Files.walk(storage)) {
      for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(file);
      }
    }
  }

  /** Serves one catalog dump; answers "not modified" when the client already has its ETag. */
  public static final class GutenbergServer {

    private final HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger failuresLeft = new AtomicInteger();
    private volatile CountDownLatch paused = new CountDownLatch(0);
    private volatile byte[] dump = new byte[0];
    private volatile String etag = "";

    GutenbergServer() throws IOException {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/cache/epub/feeds/rdf-files.tar.bz2", this::handle);
      server.start();
    }

    public void serve(byte[] dump, String etag) {
      this.dump = dump;
      this.etag = etag;
    }

    /** Answers the next requests with 503 Service Unavailable. */
    public void failNext(int count) {
      failuresLeft.set(count);
    }

    /** Holds back every response until {@link #resume()}. */
    public void pause() {
      paused = new CountDownLatch(1);
    }

    public void resume() {
      paused.countDown();
    }

    public int requests() {
      return requests.get();
    }

    public void reset() {
      resume();
      serve(new byte[0], "");
      failuresLeft.set(0);
      requests.set(0);
    }

    String baseUrl() {
      return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void stop() {
      server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
      requests.incrementAndGet();
      try {
        paused.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      byte[] body = dump;
      if (failuresLeft.getAndDecrement() > 0) {
        exchange.sendResponseHeaders(503, -1);
      } else if (etag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
        exchange.sendResponseHeaders(304, -1);
      } else {
        exchange.getResponseHeaders().add("ETag", etag);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
      }
      exchange.close();
    }
  }
}
