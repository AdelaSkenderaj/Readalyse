package com.readalyse.textanalysis;

import lombok.*;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReadabilityMetrics {
  private Long letters;
  private Long words;
  private Long sentences;
  private Long nrSyllables;
  private Long complexWords;
  private Long polysyllabicWords;
  private Long singleSyllableWords;
  private Long longWords;
  private Long unfamiliarWords;
  private Long difficultWords;

  public void incrementLongWords() {
    this.longWords = this.longWords + 1;
  }

  public void incrementWordsBy(Long words) {
    this.words = this.words + words;
  }

  public void incrementNrOfSyllablesBy(Long nrSyllables) {
    this.nrSyllables = this.nrSyllables + nrSyllables;
  }

  public void incrementSingleSyllableWords() {
    this.singleSyllableWords = this.singleSyllableWords + 1;
  }

  public void incrementNrOfLettersBy(Long letters) {
    this.letters = this.letters + letters;
  }
}
