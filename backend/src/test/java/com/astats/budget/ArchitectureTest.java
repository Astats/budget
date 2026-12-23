package com.astats.budget;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.astats.budget.shared.CurrentUser;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RestController;

/** Rules inside modules; {@link ModularityTest} checks the boundaries between them. */
class ArchitectureTest {

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.astats.budget");

    @Test
    @DisplayName("controllers live in a module's web package")
    void controllers() {
        classes()
                .that()
                .areAnnotatedWith(RestController.class)
                .should()
                .resideInAPackage("com.astats.budget.*.web")
                .check(CLASSES);
    }

    @Test
    @DisplayName("only the account module may act as a user who isn't in the security context")
    void actingAsAUser() {
        noClasses()
                .that()
                .resideOutsideOfPackage("com.astats.budget.account..")
                .and()
                .areNotAssignableTo(CurrentUser.class)
                .should()
                .callMethod(CurrentUser.class, "callAs", UUID.class, Supplier.class)
                .check(CLASSES);
    }
}
