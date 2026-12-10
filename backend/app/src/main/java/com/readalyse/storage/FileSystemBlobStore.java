package com.readalyse.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.springframework.stereotype.Component;

/** Keeps each file at its key's path under the configured root folder. */
@Component
class FileSystemBlobStore implements BlobStore {

  private final Path root;

  FileSystemBlobStore(StorageProperties properties) {
    this.root = properties.root().toAbsolutePath().normalize();
  }

  @Override
  public long write(String key, InputStream content) throws IOException {
    Path target = path(key);
    Path folder = target.getParent();
    Files.createDirectories(folder);
    // Written next to the target and then renamed, so the file appears complete or not at all.
    Path partial = Files.createTempFile(folder, target.getFileName().toString(), ".part");
    try {
      long size = Files.copy(content, partial, StandardCopyOption.REPLACE_EXISTING);
      Files.move(
          partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      return size;
    } finally {
      Files.deleteIfExists(partial);
    }
  }

  @Override
  public InputStream read(String key) throws IOException {
    return Files.newInputStream(path(key));
  }

  @Override
  public void delete(String key) throws IOException {
    Files.deleteIfExists(path(key));
  }

  private Path path(String key) {
    Path path = root.resolve(key).normalize();
    if (!path.startsWith(root) || path.equals(root)) {
      throw new IllegalArgumentException("Key outside the store: " + key);
    }
    return path;
  }
}
