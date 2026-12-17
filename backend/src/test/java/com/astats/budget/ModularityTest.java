package com.astats.budget;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/** Module boundaries (AD3): fails if a module reaches into another module's internal packages. */
class ModularityTest {

    private static final ApplicationModules MODULES = ApplicationModules.of(BudgetApplication.class);

    @Test
    void moduleBoundariesAreRespected() {
        MODULES.verify();
    }
}
