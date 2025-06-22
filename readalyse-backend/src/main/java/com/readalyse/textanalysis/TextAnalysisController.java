package com.readalyse.textanalysis;

import com.readalyse.api.AnalyseApi;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class TextAnalysisController implements AnalyseApi {

  private final TextAnalysisService textAnalysisService;

  @Override
  public ResponseEntity<Void> triggerBulkTextBookAnalysis() {
    textAnalysisService.analyzeTextBookInformation();
    return ResponseEntity.ok().build();
  }
}
