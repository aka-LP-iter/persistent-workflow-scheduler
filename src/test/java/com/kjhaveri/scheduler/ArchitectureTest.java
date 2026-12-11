package com.kjhaveri.scheduler;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

// Production classes only, so test-only controllers in the api package do not affect the rules.
@AnalyzeClasses(packages = "com.kjhaveri.scheduler", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    // ArchUnit rule fields cannot carry @DisplayName; the test ID is in the field name and in as(...).

    @ArchTest
    static final ArchRule T01_domain_depends_only_on_java = classes()
            .that().resideInAPackage("com.kjhaveri.scheduler.domain..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage("java..", "com.kjhaveri.scheduler.domain..")
            .as("T-01 domain depends only on java.* and itself");

    @ArchTest
    static final ArchRule T01_api_does_not_access_persistence = noClasses()
            .that().resideInAPackage("com.kjhaveri.scheduler.api..")
            .should().dependOnClassesThat()
            .resideInAPackage("com.kjhaveri.scheduler.persistence..")
            .as("T-01 api does not access persistence");
}
