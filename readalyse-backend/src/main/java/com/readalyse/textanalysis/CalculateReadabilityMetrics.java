package com.readalyse.textanalysis;

import static com.readalyse.utility.Constants.PROJECT_GUTENBERG_MARKERS_PATTERN;

import com.readalyse.enums.AnalysisStatusEnum;
import com.readalyse.readabilityscores.ReadabilityScoresEntity;
import com.readalyse.readabilityscores.ReadabilityScoresRepository;
import eu.crydee.syllablecounter.SyllableCounter;
import jakarta.transaction.Transactional;
import java.io.*;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import opennlp.tools.sentdetect.SentenceDetectorME;
import opennlp.tools.sentdetect.SentenceModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CalculateReadabilityMetrics {

  @Value("${projectGutenberg.sentenceDetectionModel}")
  private String sentenceDetectionModel;

  Pattern regex = Pattern.compile(PROJECT_GUTENBERG_MARKERS_PATTERN, Pattern.MULTILINE);
  private final int LONG_WORD_LENGTH_DEFINITION = 6;
  private static final Logger logger =
      Logger.getLogger(CalculateReadabilityMetrics.class.getName());
  private final ReadabilityScoresRepository readabilityScoresRepository;
  private final ReadabilityScoresFormulas readabilityScoresFormulas;

  @Transactional
  public void calculateReadabilityMetrics(
      ReadabilityScoresEntity readabilityScoresEntity, String text) {
    String formattedText = formatText(text);
    ReadabilityMetrics readabilityMetrics = calculateReadabilityMetrics(formattedText);

    if (readabilityMetrics == null) {
      readabilityScoresEntity.setAnalysisStatus(AnalysisStatusEnum.ERROR.name());
      readabilityScoresRepository.save(readabilityScoresEntity);
    }

    calculateReadabilityScores(readabilityScoresEntity, readabilityMetrics);
    readabilityScoresEntity.setAnalysisStatus(AnalysisStatusEnum.SUCCESS.name());
    readabilityScoresRepository.save(readabilityScoresEntity);
  }

  private String formatText(String text) {
    Matcher matcher = regex.matcher(text);
    String extractedText = "";
    if (matcher.find()) {
      extractedText = matcher.group(1).trim();
    }
    return !"".equals(extractedText) ? extractedText : text;
  }

  private ReadabilityMetrics calculateReadabilityMetrics(String text) {
    try (InputStream model = new FileInputStream(sentenceDetectionModel)) {
      ReadabilityMetrics readabilityMetrics = new ReadabilityMetrics();
      SentenceModel sentenceModel = new SentenceModel(model);
      SentenceDetectorME sentenceDetectorME = new SentenceDetectorME(sentenceModel);

      // Tokenize text into sentences
      String[] sentences = sentenceDetectorME.sentDetect(text);
      readabilityMetrics.setSentences((long) sentences.length);

      SyllableCounter syllableCounter = new SyllableCounter();

      for (String sentence : sentences) {
        String[] words = sentence.split("\\s+");

        readabilityMetrics.incrementWordsBy((long) words.length);

        for (String word : words) {
          if (word.length() > LONG_WORD_LENGTH_DEFINITION) {
            readabilityMetrics.incrementLongWords();
          }

          int syllables = syllableCounter.count(word);
          readabilityMetrics.incrementNrOfSyllablesBy((long) syllables);

          if (syllables == 1) {
            readabilityMetrics.incrementSingleSyllableWords();
          }
        }

        // calculates number of letters in a sentence
        Long letters = (long) sentence.replaceAll("\\s+", "").length();
        readabilityMetrics.incrementNrOfLettersBy(letters);
      }
      return readabilityMetrics;
    } catch (FileNotFoundException e) {
      logger.severe("Sentence Detection Model not found!" + e.getMessage());
      return null;
    } catch (IOException e) {
      logger.severe(
          "A problem occurred when trying to access the Sentence Detection Model "
              + e.getMessage());
      return null;
    }
  }

  private void calculateReadabilityScores(
      ReadabilityScoresEntity readabilityScoresEntity, ReadabilityMetrics readabilityMetrics) {
    readabilityScoresEntity.setFleschKincaidGradeLevel(
        readabilityScoresFormulas.calculateFleschKincaidGradeLevel(readabilityMetrics));
    readabilityScoresEntity.setFleschReadingEase(
        readabilityScoresFormulas.calculateFleschReadingEase(readabilityMetrics));
    readabilityScoresEntity.setColemanLiauIndex(
        readabilityScoresFormulas.colemanLiauIndex(readabilityMetrics));
    readabilityScoresEntity.setSmogIndex(readabilityScoresFormulas.smogIndex(readabilityMetrics));
    readabilityScoresEntity.setAutomatedReadabilityIndex(
        readabilityScoresFormulas.calculateAutomatedReabilityIndex(readabilityMetrics));
    readabilityScoresEntity.setForcastIndex(readabilityScoresFormulas.forcast(readabilityMetrics));
    readabilityScoresEntity.setLixIndex(readabilityScoresFormulas.lixFormula(readabilityMetrics));
    readabilityScoresEntity.setRixIndex(readabilityScoresFormulas.rixFormula(readabilityMetrics));
  }
}
