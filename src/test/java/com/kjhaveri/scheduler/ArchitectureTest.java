package com.kjhaveri.scheduler;

import com.kjhaveri.scheduler.application.RunService;
import com.kjhaveri.scheduler.application.WorkflowService;
import com.kjhaveri.scheduler.domain.DefinitionValidator;
import com.kjhaveri.scheduler.domain.RunRepository;
import com.kjhaveri.scheduler.domain.StepDefinition;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionRepository;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.targetOwner;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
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

    // accessTargetWhere, not callConstructor: the latter misses references such as WorkflowDefinition::new.
    @ArchTest
    static final ArchRule T09_only_the_validator_creates_definitions = noClasses()
            .that().doNotHaveFullyQualifiedName(DefinitionValidator.class.getName())
            .should().accessTargetWhere(
                    targetOwner(belongToAnyOf(WorkflowDefinition.class, StepDefinition.class))
                            .and(target(name(JavaConstructor.CONSTRUCTOR_NAME))))
            .as("T-09 only DefinitionValidator creates definitions");

    // D-056: only the owning service uses a platform's store. The port itself (with its nested types)
    // and its implementations in persistence are left out.
    @ArchTest
    static final ArchRule T54_only_WorkflowService_uses_the_workflow_store = noClasses()
            .that().doNotHaveFullyQualifiedName(WorkflowService.class.getName())
            .and().resideOutsideOfPackage("com.kjhaveri.scheduler.persistence..")
            .and(not(belongToAnyOf(WorkflowDefinitionRepository.class)))
            .should().dependOnClassesThat().belongToAnyOf(WorkflowDefinitionRepository.class)
            .as("T-54 only WorkflowService uses WorkflowDefinitionRepository");

    @ArchTest
    static final ArchRule T54_only_RunService_uses_the_run_store = noClasses()
            .that().doNotHaveFullyQualifiedName(RunService.class.getName())
            .and().resideOutsideOfPackage("com.kjhaveri.scheduler.persistence..")
            .and(not(belongToAnyOf(RunRepository.class)))
            .should().dependOnClassesThat().belongToAnyOf(RunRepository.class)
            .as("T-54 only RunService uses RunRepository");

    // Matched by name: DispatchService arrives in slice 05b. Calls go Dispatch -> Run -> Workflow, never back.
    @ArchTest
    static final ArchRule T54_run_and_workflow_never_call_dispatch = noClasses()
            .that().haveSimpleName("RunService").or().haveSimpleName("WorkflowService")
            .should().dependOnClassesThat().haveSimpleName("DispatchService")
            .as("T-54 RunService and WorkflowService never depend on DispatchService");
}
