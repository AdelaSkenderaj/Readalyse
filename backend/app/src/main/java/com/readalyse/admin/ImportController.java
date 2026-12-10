package com.readalyse.admin;

import com.readalyse.api.AdminApi;
import com.readalyse.api.model.ImportFailureDto;
import com.readalyse.api.model.ImportRunDetailsDto;
import com.readalyse.api.model.ImportRunDto;
import com.readalyse.api.model.ImportRunPageDto;
import com.readalyse.api.model.ImportStatusDto;
import com.readalyse.ingestion.GutenbergImports;
import com.readalyse.ingestion.ImportFailure;
import com.readalyse.ingestion.ImportRun;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
class ImportController implements AdminApi {

  static final URI IMPORT_RUNNING = URI.create("urn:readalyse:problem:import-running");

  private final GutenbergImports imports;

  ImportController(GutenbergImports imports) {
    this.imports = imports;
  }

  @Override
  public ResponseEntity<ImportRunDto> startImport() {
    ImportRun run = imports.start().orElseThrow(ImportController::importRunning);
    URI location =
        ServletUriComponentsBuilder.fromCurrentRequest()
            .path("/{importId}")
            .buildAndExpand(run.id())
            .toUri();
    return ResponseEntity.accepted().location(location).body(dto(run));
  }

  @Override
  public ResponseEntity<ImportRunPageDto> listImports(Integer limit, @Nullable String cursor) {
    List<ImportRun> runs = imports.list(limit + 1, cursor == null ? null : Long.valueOf(cursor));
    var page = new ImportRunPageDto(runs.stream().limit(limit).map(ImportController::dto).toList());
    if (runs.size() > limit) {
      page.setNextCursor(String.valueOf(runs.get(limit - 1).id()));
    }
    return ResponseEntity.ok(page);
  }

  @Override
  public ResponseEntity<ImportRunDetailsDto> getImport(Long importId) {
    ImportRun run =
        imports.find(importId).orElseThrow(() -> new ErrorResponseException(HttpStatus.NOT_FOUND));
    List<ImportFailureDto> failures =
        imports.failures(run.id()).stream().map(ImportController::dto).toList();
    var details =
        new ImportRunDetailsDto(
                run.id(),
                ImportStatusDto.valueOf(run.status().name()),
                time(run.startedAt()),
                run.newBooks(),
                run.updatedBooks(),
                run.unchangedBooks(),
                run.failedBooks(),
                run.withdrawnBooks(),
                failures)
            .endedAt(time(run.endedAt()))
            .error(run.error());
    return ResponseEntity.ok(details);
  }

  private static ErrorResponseException importRunning() {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "An import is already running.");
    problem.setType(IMPORT_RUNNING);
    problem.setTitle("Import running");
    return new ErrorResponseException(HttpStatus.CONFLICT, problem, null);
  }

  private static ImportRunDto dto(ImportRun run) {
    return new ImportRunDto(
            run.id(),
            ImportStatusDto.valueOf(run.status().name()),
            time(run.startedAt()),
            run.newBooks(),
            run.updatedBooks(),
            run.unchangedBooks(),
            run.failedBooks(),
            run.withdrawnBooks())
        .endedAt(time(run.endedAt()))
        .error(run.error());
  }

  private static ImportFailureDto dto(ImportFailure failure) {
    return new ImportFailureDto(failure.bookId(), failure.message());
  }

  private static @Nullable OffsetDateTime time(@Nullable Instant instant) {
    return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
  }
}
