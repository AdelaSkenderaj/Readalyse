package com.readalyse.storage;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param root the folder that holds the stored files
 */
@ConfigurationProperties("readalyse.storage")
record StorageProperties(Path root) {}
