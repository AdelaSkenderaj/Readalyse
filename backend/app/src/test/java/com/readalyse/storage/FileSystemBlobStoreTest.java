package com.readalyse.storage;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileSystemBlobStoreTest {

  @TempDir Path root;

  @Test
  void keepsThePreviousContentWhenAWriteFails() throws IOException {
    var store = new FileSystemBlobStore(new StorageProperties(root));
    store.write("dumps/catalog.tar.bz2", new ByteArrayInputStream("old".getBytes(UTF_8)));
    InputStream cutOff =
        new SequenceInputStream(
            new ByteArrayInputStream("new".getBytes(UTF_8)),
            new InputStream() {
              @Override
              public int read() throws IOException {
                throw new IOException("connection reset");
              }
            });

    assertThatThrownBy(() -> store.write("dumps/catalog.tar.bz2", cutOff))
        .hasMessage("connection reset");

    try (InputStream stored = store.read("dumps/catalog.tar.bz2")) {
      assertThat(stored.readAllBytes()).asString(UTF_8).isEqualTo("old");
    }
    try (var files = Files.list(root.resolve("dumps"))) {
      assertThat(files.map(file -> file.getFileName().toString()))
          .containsExactly("catalog.tar.bz2");
    }
  }

  @Test
  void rejectsKeysOutsideTheRoot() {
    var store = new FileSystemBlobStore(new StorageProperties(root.resolve("store")));

    assertThatThrownBy(() -> store.write("../outside", InputStream.nullInputStream()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(root.resolve("outside")).doesNotExist();
  }
}
