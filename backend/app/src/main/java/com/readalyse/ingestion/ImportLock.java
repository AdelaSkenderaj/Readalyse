package com.readalyse.ingestion;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicReference;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.support.KeepAliveLockProvider;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Keeps imports from overlapping, also between instances of the application that share the
 * database. The lock is renewed while an import runs; if the application stops, it expires within
 * {@link #LEASE}.
 */
@Component
class ImportLock implements DisposableBean {

  private static final String NAME = "gutenbergImport";
  private static final Duration LEASE = Duration.ofMinutes(5);

  private final ScheduledExecutorService renewals =
      Executors.newSingleThreadScheduledExecutor(
          Thread.ofPlatform().name("import-lock").daemon().factory());
  private final LockProvider locks;
  private final AtomicReference<@Nullable SimpleLock> held = new AtomicReference<>();

  ImportLock(JdbcTemplate jdbc) {
    var database =
        new JdbcTemplateLockProvider(
            JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(jdbc)
                .usingDbTime()
                .build());
    this.locks = new KeepAliveLockProvider(database, renewals);
  }

  /** Takes the lock, unless an import holds it. */
  boolean acquire() {
    Optional<SimpleLock> lock =
        locks.lock(new LockConfiguration(Instant.now(), NAME, LEASE, Duration.ZERO));
    lock.ifPresent(held::set);
    return lock.isPresent();
  }

  void release() {
    SimpleLock lock = held.getAndSet(null);
    if (lock != null) {
      lock.unlock();
    }
  }

  @Override
  public void destroy() {
    renewals.shutdownNow();
  }
}
