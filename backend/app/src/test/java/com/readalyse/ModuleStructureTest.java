package com.readalyse;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Fails when a module reaches into another module's internals or modules depend on each other in a
 * cycle. The code generated from the API contract is not a module: every module's controllers use
 * it.
 */
class ModuleStructureTest {

  @Test
  void modulesRespectTheirBoundaries() {
    ApplicationModules.of(ReadalyseApplication.class, resideInAPackage("com.readalyse.api.."))
        .verify();
  }
}
