package com.readalyse;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(PostgresContainerConfig.class)
class ApplicationStartsAgainstPostgresTest {

  @Autowired JdbcClient jdbc;
  @Autowired Flyway flyway;

  @Test
  void startsWithFlywayAgainstTheSupportedPostgresVersion() {
    int serverVersion =
        jdbc.sql("select current_setting('server_version_num')::int").query(Integer.class).single();

    assertThat(serverVersion).isGreaterThanOrEqualTo(180000);
    assertThat(flyway.info().pending()).isEmpty();
  }
}
