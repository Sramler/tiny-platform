package com.tiny.platform.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

class ModularDddArchitectureTest {

    private final JavaClasses boundedContextClasses = new ClassFileImporter().importPackages(
        "com.tiny.platform.identityaccess",
        "com.tiny.platform.tenantmanagement",
        "com.tiny.platform.accesscontrol"
    );

    @Test
    void canonicalDomainAndApplicationPackagesMustRemainFrameworkIndependent() {
        noClasses()
            .that().resideInAnyPackage(
                "com.tiny.platform..domain..",
                "com.tiny.platform..application.."
            )
            .should().dependOnClassesThat().resideInAnyPackage(
                "org.springframework..",
                "jakarta.persistence..",
                "jakarta.servlet..",
                "javax.servlet.."
            )
            .check(boundedContextClasses);
    }

    @Test
    void canonicalContextsMustNotDependOnOauthServerCompositionRoot() {
        noClasses()
            .should().dependOnClassesThat().resideInAnyPackage(
                "com.tiny.platform.boot.TinyPlatformBootApplication",
                "com.tiny.platform.boot.."
            )
            .check(boundedContextClasses);
    }
}
