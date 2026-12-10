package com.readalyse.admin;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.readalyse.FakeGutenberg.GutenbergServer;
import com.readalyse.ImportWaiter;
import com.readalyse.IntegrationTest;
import com.readalyse.ingestion.TestDump;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class ImportControllerTest {

  private static final String IMPORTS = "/api/v1/admin/imports";

  @Autowired MockMvc mvc;
  @Autowired ImportWaiter waiter;
  @Autowired JdbcClient jdbc;
  @Autowired GutenbergServer gutenberg;

  @BeforeEach
  @AfterEach
  void startEmpty() {
    jdbc.sql(
            """
            TRUNCATE book, contributor, subject, bookshelf, import_run, batch_job_instance CASCADE
            """)
        .update();
    gutenberg.reset();
  }

  @Test
  void startsOneImportAtATime() throws Exception {
    gutenberg.serve(new TestDump().books(1, 5).build(), "\"v1\"");
    gutenberg.pause();

    String location =
        mvc.perform(post(IMPORTS))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("RUNNING"))
            .andExpect(jsonPath("$.endedAt").doesNotExist())
            .andReturn()
            .getResponse()
            .getHeader("Location");
    mvc.perform(post(IMPORTS))
        .andExpect(status().isConflict())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(ImportController.IMPORT_RUNNING.toString()));
    gutenberg.resume();
    long runId = Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    waiter.awaitEnd(runId);

    mvc.perform(get(location))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(runId))
        .andExpect(jsonPath("$.status").value("COMPLETED"))
        .andExpect(jsonPath("$.newBooks").value(5))
        .andExpect(jsonPath("$.endedAt").exists())
        .andExpect(jsonPath("$.failures").isEmpty());
  }

  @Test
  void listsRunsNewestFirstInPages() throws Exception {
    for (long id = 1; id <= 3; id++) {
      jdbc.sql("INSERT INTO import_run (id, started_at, status) VALUES (?, now(), 'COMPLETED')")
          .param(id)
          .update();
    }

    mvc.perform(get(IMPORTS).param("limit", "2"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[*].id").value(contains(3, 2)))
        .andExpect(jsonPath("$.nextCursor").value("2"));
    mvc.perform(get(IMPORTS).param("limit", "2").param("cursor", "2"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[*].id").value(contains(1)))
        .andExpect(jsonPath("$.nextCursor").doesNotExist());
  }

  @Test
  void rejectsPagesLargerThanTheMaximum() throws Exception {
    mvc.perform(get(IMPORTS).param("limit", "101"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].name").value("limit"))
        .andExpect(jsonPath("$.errors[0].message").value("must be less than or equal to 100"));
  }

  @Test
  void answersNotFoundForAnUnknownRun() throws Exception {
    mvc.perform(get(IMPORTS + "/42"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
  }
}
