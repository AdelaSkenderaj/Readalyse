package com.readalyse.readabilityscores;

import com.readalyse.model.ReadabilityScores;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface ReadabilityScoresMapper {

  ReadabilityScores entityToModel(ReadabilityScoresEntity readabilityScores);
}
