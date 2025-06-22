package com.readalyse.readabilityscores;

import com.readalyse.book.BookEntity;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface ReadabilityScoresRepository extends JpaRepository<ReadabilityScoresEntity, Long> {

  @Query(
      "SELECT book from BookEntity book where book.id IN (SELECT rse.bookId FROM ReadabilityScoresEntity rse where (rse.fleschKincaidGradeLevel BETWEEN :fleschKincaidGradeLevel AND :fleschKincaidGradeLevel+1) "
          + "or (rse.fleschReadingEase between :fleschReadingEase AND :fleschReadingEase + 1) "
          + "or (rse.colemanLiauIndex between :colemanLiauIndex and :colemanLiauIndex + 1) "
          + "or (rse.smogIndex between :smogIndex and :smogIndex + 1) "
          + "or (rse.automatedReadabilityIndex between  :automatedReadabilityIndex and :automatedReadabilityIndex + 1) "
          + "or (rse.forcastIndex between :forcastIndex and :forcastIndex + 1) "
          + "or (rse.lixIndex between :lixIndex and :lixIndex + 1) "
          + "or (rse.rixIndex between :rixIndex and :rixIndex + 1))")
  List<BookEntity> filterByScores(
      Double fleschKincaidGradeLevel,
      Double fleschReadingEase,
      Double colemanLiauIndex,
      Double smogIndex,
      Double automatedReadabilityIndex,
      Double forcastIndex,
      Double lixIndex,
      Double rixIndex);

  Optional<ReadabilityScoresEntity> findByBookId(Long id);

  Page<ReadabilityScoresEntity> findByAnalysisStatus(String analysisStatus, Pageable pageable);
}
