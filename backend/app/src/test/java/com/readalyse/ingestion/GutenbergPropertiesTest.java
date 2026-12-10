package com.readalyse.ingestion;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class GutenbergPropertiesTest {

  @Test
  void acceptsHttpsAndPlainHttpOnlyOnThisMachine() {
    assertThatCode(() -> properties("https://www.gutenberg.org")).doesNotThrowAnyException();
    assertThatCode(() -> properties("http://127.0.0.1:8080")).doesNotThrowAnyException();
    assertThatThrownBy(() -> properties("http://www.gutenberg.org"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static GutenbergProperties properties(String baseUrl) {
    Duration second = Duration.ofSeconds(1);
    return new GutenbergProperties(baseUrl, second, second, second);
  }
}
