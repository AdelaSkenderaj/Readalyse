package com.readalyse;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The whole application against real Postgres and a fake Gutenberg. Every integration test uses
 * this one configuration, so they all share a single Spring context.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
    properties = {
      "readalyse.gutenberg.min-request-interval=0s",
      "readalyse.import.chunk-size=10",
      "readalyse.import.max-entry-size=64KB",
      "readalyse.import.kept-dumps=2",
      "readalyse.import.retry-delay=10ms"
    })
@Import({PostgresContainerConfig.class, FakeGutenberg.class})
public @interface IntegrationTest {}
