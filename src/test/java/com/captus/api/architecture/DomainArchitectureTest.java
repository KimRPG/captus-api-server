package com.captus.api.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@AnalyzeClasses(
        packages = "com.captus.api",
        importOptions = ImportOption.DoNotIncludeTests.class)
class DomainArchitectureTest {

    private static final Pattern DOMAIN_PACKAGE =
            Pattern.compile("^com\\.captus\\.api\\.domain\\.([^.]+)(?:\\..*)?$");
    private static final Pattern REPOSITORY_PACKAGE =
            Pattern.compile(
                    "^com\\.captus\\.api\\.domain\\.([^.]+)\\.repository(?:\\..*)?$");

    @ArchTest
    static final ArchRule repositoriesBelongToTheirOwnDomain =
            classes()
                    .should(
                            new ArchCondition<>(
                                    "only access repositories in their own domain") {
                                @Override
                                public void check(
                                        JavaClass javaClass, ConditionEvents events) {
                                    String sourceDomain = domain(javaClass.getPackageName());
                                    for (Dependency dependency :
                                            javaClass.getDirectDependenciesFromSelf()) {
                                        String targetDomain =
                                                repositoryDomain(
                                                        dependency
                                                                .getTargetClass()
                                                                .getPackageName());
                                        if (targetDomain != null
                                                && !targetDomain.equals(sourceDomain)) {
                                            events.add(
                                                    SimpleConditionEvent.violated(
                                                            javaClass,
                                                            dependency.getDescription()));
                                        }
                                    }
                                }
                            });

    @ArchTest
    static final ArchRule controllersDoNotAccessRepositories =
            noClasses()
                    .that()
                    .resideInAPackage("..controller..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("..repository..");

    @ArchTest
    static final ArchRule domainDependenciesAreFreeOfCycles =
            slices()
                    .matching("com.captus.api.domain.(*)..")
                    .should()
                    .beFreeOfCycles();

    private static String domain(String packageName) {
        Matcher matcher = DOMAIN_PACKAGE.matcher(packageName);
        return matcher.matches() ? matcher.group(1) : null;
    }

    private static String repositoryDomain(String packageName) {
        Matcher matcher = REPOSITORY_PACKAGE.matcher(packageName);
        return matcher.matches() ? matcher.group(1) : null;
    }
}
