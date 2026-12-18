package com.openframe.api.architecture;

import com.openframe.api.config.SecurityConfig;
import com.openframe.featureflags.FeFeatureFlagDataFetcher;
import com.openframe.security.access.architecture.AccessArchitectureRules;
import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The access rules of design doc #55 on this module's own classes (no tests, no dependency jars). Every rule fails
 * the build except the two the api-lib services do not meet yet, which only report.
 */
class AccessArchitectureTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = AccessArchitectureRules.productionClasses(SecurityConfig.class, "com.openframe");
    }

    @Test
    void everyOperationDeclaresItsAccess() {
        AccessArchitectureRules.OPERATIONS_DECLARE_ACCESS.check(classes);
    }

    @Test
    void noFieldResolverCarriesACheck() {
        AccessArchitectureRules.FIELD_RESOLVERS_DECLARE_NO_ACCESS.check(classes);
    }

    @Test
    void annotationsNameOnlyCatalogueAuthorities() {
        AccessArchitectureRules.ONLY_CATALOGUE_AUTHORITIES.check(classes);
    }

    @Test
    void noExpressionChecksARoleName() {
        AccessArchitectureRules.NO_ROLE_NAMES_IN_EXPRESSIONS.check(classes);
    }

    @Test
    void noExpressionNamesAPermissionLiteral() {
        AccessArchitectureRules.NO_PERMISSION_LITERALS_IN_EXPRESSIONS.check(classes);
    }

    @Test
    void noForbiddenExceptionIsThrown() {
        AccessArchitectureRules.NO_FORBIDDEN_EXCEPTION.check(classes);
    }

    /** Report only: {@code /me} still returns the token's roles until it returns the resolved access. */
    @Test
    void principalRolesAreReadOnlyByTheSecurityModule_reportOnly() {
        List<String> violations = AccessArchitectureRules.report(
                AccessArchitectureRules.NO_PRINCIPAL_ROLES_OUTSIDE_SECURITY, classes);

        assertThat(violations).allSatisfy(violation -> assertThat(violation).contains("MeController"));
    }

    /** The feature flags module has no tests of its own; its one query is served by this service. */
    @Test
    void featureFlagOperationsDeclareTheirAccess() {
        JavaClasses featureFlags = AccessArchitectureRules.productionClasses(FeFeatureFlagDataFetcher.class,
                "com.openframe.featureflags");

        AccessArchitectureRules.OPERATIONS_DECLARE_ACCESS.check(featureFlags);
        AccessArchitectureRules.ONLY_CATALOGUE_AUTHORITIES.check(featureFlags);
        AccessArchitectureRules.NO_PERMISSION_LITERALS_IN_EXPRESSIONS.check(featureFlags);
        assertThat(featureFlags.contain(FeFeatureFlagDataFetcher.class)).isTrue();
    }

    @Test
    void theRulesSeeTheOperations() {
        assertThat(classes.stream().filter(javaClass -> javaClass.getSimpleName().endsWith("DataFetcher"))).hasSizeGreaterThan(40);
    }

    @Test
    void rawMongoPathsNeedANamedExemption() {
        AccessArchitectureRules.RAW_MONGO_NEEDS_A_NAMED_EXEMPTION.check(classes);
    }
}
