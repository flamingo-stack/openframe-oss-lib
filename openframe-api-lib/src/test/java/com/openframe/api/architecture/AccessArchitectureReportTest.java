package com.openframe.api.architecture;

import com.openframe.api.service.TagService;
import com.openframe.security.access.architecture.AccessArchitectureRules;
import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The access rules the domain services do not meet yet, in report mode with a ratchet: today's violations are
 * logged, a new one fails. The ticket services still check {@code ActorType.ADMIN} and the note author in code and
 * throw {@code ForbiddenException}; they move to annotations on the saas-api ticket operations.
 */
class AccessArchitectureReportTest {

    /** Where a {@code ForbiddenException} is thrown today; each entry goes when its check becomes an annotation. */
    private static final List<String> KNOWN_FORBIDDEN_THROWERS = List.of(
            "AuthPrincipalUtils.validateAdminAccess",
            "ScriptService.requireUserScript",
            "TicketNoteService.requireAuthor",
            "ClientOwnerScopeResolver.");

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = AccessArchitectureRules.productionClasses(TagService.class, "com.openframe");
    }

    @Test
    void forbiddenExceptions_onlyTheKnownOnes() {
        List<String> violations = AccessArchitectureRules.report(AccessArchitectureRules.NO_FORBIDDEN_EXCEPTION, classes);

        assertThat(violations).allSatisfy(violation -> assertThat(KNOWN_FORBIDDEN_THROWERS)
                .anySatisfy(known -> assertThat(violation).contains(known)));
    }

    @Test
    void principalRoles_areNotRead() {
        AccessArchitectureRules.NO_PRINCIPAL_ROLES_OUTSIDE_SECURITY.check(classes);
    }

    @Test
    void noExpressionChecksARoleName() {
        AccessArchitectureRules.NO_ROLE_NAMES_IN_EXPRESSIONS.check(classes);
        AccessArchitectureRules.ONLY_CATALOGUE_AUTHORITIES.check(classes);
        AccessArchitectureRules.NO_PERMISSION_LITERALS_IN_EXPRESSIONS.check(classes);
    }

    @Test
    void rawMongoPathsNeedANamedExemption() {
        AccessArchitectureRules.RAW_MONGO_NEEDS_A_NAMED_EXEMPTION.check(classes);
    }
}
