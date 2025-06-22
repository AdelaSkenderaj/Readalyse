package com.readalyse.textanalysis;

import org.springframework.stereotype.Service;

@Service
public class ReadabilityScoresFormulas {
  public Double calculateFleschKincaidGradeLevel(ReadabilityMetrics data) {
    return (0.39 * ((double) data.getWords() / data.getSentences())
        + 11.8 * ((double) data.getNrSyllables() / data.getWords())
        - 15.59);
  }

  public Double calculateFleschReadingEase(ReadabilityMetrics data) {
    return (206.835
        - 1.015 * ((double) data.getWords() / data.getSentences())
        - 84.6 * ((double) data.getNrSyllables() / data.getWords()));
  }

  public Double colemanLiauIndex(ReadabilityMetrics data) {
    return (0.0588 * ((data.getLetters() / (double) data.getWords()) * 100)
        - 0.296 * ((data.getSentences() / (double) data.getWords()) * 100)
        - 15.8);
  }

  public Double smogIndex(ReadabilityMetrics data) {
    return (1.0430 * Math.sqrt((double) data.getPolysyllabicWords() * 30 / data.getSentences())
        + 3.1291);
  }

  public Double calculateAutomatedReabilityIndex(ReadabilityMetrics data) {
    return (4.71 * ((double) data.getLetters() / data.getWords())
        + 0.5 * ((double) data.getWords() / data.getSentences())
        - 21.43);
  }

  public Double forcast(ReadabilityMetrics data) {
    return (20 - ((double) data.getSingleSyllableWords() / 1500));
  }

  public Double powersSumnerKearl(ReadabilityMetrics data) {
    return (0.0778 * ((double) data.getWords() / data.getSentences())
        + 0.0455 * data.getNrSyllables()
        + 2.7971);
  }

  public Double lixFormula(ReadabilityMetrics data) {
    return (((double) data.getLongWords() * 100 / data.getWords())
        + ((double) data.getWords() / data.getSentences()));
  }

  public Double rixFormula(ReadabilityMetrics data) {
    return ((double) data.getLongWords() / data.getSentences());
  }
}
