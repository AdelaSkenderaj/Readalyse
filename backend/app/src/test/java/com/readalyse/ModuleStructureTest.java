package com.readalyse;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Fails when a module reaches into another module's internals or modules depend on each other in a
 * cycle.
 */
class ModuleStructureTest {

  @Test
  void modulesRespectTheirBoundaries() {
    ApplicationModules.of(ReadalyseApplication.class).verify();
  }
}
