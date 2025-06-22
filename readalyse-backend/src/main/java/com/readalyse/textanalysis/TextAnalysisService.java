package com.readalyse.textanalysis;

import com.readalyse.book.BookEntity;
import com.readalyse.book.BookRepository;
import com.readalyse.enums.AnalysisStatusEnum;
import com.readalyse.readabilityscores.ReadabilityScoresEntity;
import com.readalyse.readabilityscores.ReadabilityScoresRepository;
import com.readalyse.resource.ResourceEntity;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

@Service
@RequiredArgsConstructor
public class TextAnalysisService {

  private final ReadabilityScoresRepository readabilityScoresRepository;
  private final BookRepository bookRepository;
  private final CalculateReadabilityMetrics calculateReadabilityMetrics;
  private static final Logger logger = Logger.getLogger(TextAnalysisService.class.getName());

  @Async
  public void analyzeTextBookInformation() {
    int pageNumber = 0;
    int pageSize = 500;
    Page<ReadabilityScoresEntity> page;

    do {
      page =
          readabilityScoresRepository.findByAnalysisStatus(
              AnalysisStatusEnum.PENDING.toString(), PageRequest.of(pageNumber, pageSize));
      List<ReadabilityScoresEntity> pendingAnalysisList = page.getContent();

      if (pendingAnalysisList.isEmpty()) {
        logger.info("No PENDING analysis found.");
        break;
      }

      for (ReadabilityScoresEntity pendingAnalysis : pendingAnalysisList) {
        processSinglePendingAnalysis(pendingAnalysis);
      }

      pageNumber++;
    } while (page.hasNext());
  }

  private void processSinglePendingAnalysis(ReadabilityScoresEntity scores) {
    Optional<BookEntity> book = bookRepository.findById(scores.getBookId());

    if (book.isEmpty()) {
      scores.setAnalysisStatus(AnalysisStatusEnum.ERROR.toString());
      readabilityScoresRepository.save(scores);
      return;
    }

    Optional<ResourceEntity> resource = filterPlaintextResource(book.get());
    if (resource.isEmpty()) {
      scores.setAnalysisStatus(AnalysisStatusEnum.ERROR.toString());
      readabilityScoresRepository.save(scores);
      return;
    }

    String text = requestTextbook(resource.get());
    if (text == null) {
      scores.setAnalysisStatus(AnalysisStatusEnum.ERROR.toString());
      readabilityScoresRepository.save(scores);
      return;
    }

    calculateReadabilityMetrics.calculateReadabilityMetrics(scores, text);
  }

  private Optional<ResourceEntity> filterPlaintextResource(BookEntity book) {
    return book.getResources().stream()
        .filter(
            resourceEntity ->
                (resourceEntity.getUrl().endsWith(".txt.utf-8")
                    || resourceEntity.getUrl().endsWith(".txt")))
        .findFirst();
  }

  private String requestTextbook(ResourceEntity resource) {
    Charset charset;
    if (resource.getType().contains("us-ascii")) {
      charset = StandardCharsets.US_ASCII;
    } else if (resource.getType().contains("iso-8859-1")) {
      charset = StandardCharsets.ISO_8859_1;
    } else {
      charset = StandardCharsets.UTF_8;
    }

    RestTemplate restTemplate = new RestTemplate();
    restTemplate.getMessageConverters().add(0, new StringHttpMessageConverter(charset));

    return restTemplate.getForObject(resource.getUrl(), String.class);
  }
}
