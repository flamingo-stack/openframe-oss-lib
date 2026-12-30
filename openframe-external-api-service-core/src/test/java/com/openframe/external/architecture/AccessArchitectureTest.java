package com.openframe.external.architecture;

import com.openframe.external.controller.TicketController;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.access.architecture.AccessArchitectureRules;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The access rules of design doc #55 on the External API's own classes: every operation names the permission an
 * API key needs, so a key's role limits what it may do exactly as a person's role does in the console.
 */
class AccessArchitectureTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = AccessArchitectureRules.productionClasses(TicketController.class, "com.openframe.external");
    }

    @Test
    void everyOperationDeclaresItsAccess() {
        AccessArchitectureRules.OPERATIONS_DECLARE_ACCESS.check(classes);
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
    void principalRolesAreNotRead() {
        AccessArchitectureRules.NO_PRINCIPAL_ROLES_OUTSIDE_SECURITY.check(classes);
    }

    /**
     * Report only: the tool proxy refuses an endpoint outside its allowlist, and the key resolver an owner who is
     * no longer active, with {@code ForbiddenException}. Neither is a role decision, and both keep their error codes.
     */
    @Test
    void forbiddenExceptionOnlyForEndpointsAndInactiveOwners_reportOnly() {
        List<String> violations = AccessArchitectureRules.report(AccessArchitectureRules.NO_FORBIDDEN_EXCEPTION, classes);

        assertThat(violations).allSatisfy(violation -> assertThat(violation)
                .containsAnyOf("FleetProxyGuard", "ToolProxyPolicies", "ApiKeyPrincipalResolver"));
    }

    @Test
    void theRulesSeeTheOperations() {
        assertThat(classes.stream().filter(javaClass -> javaClass.getSimpleName().endsWith("Controller")))
                .hasSizeGreaterThanOrEqualTo(8);
    }

    /**
     * A controller's class-level permission is the read one; every POST, PUT, PATCH and DELETE under it must name
     * its own write permission (or its own check), or a read-only key can change data through it.
     */
    @Test
    void everyWriteEndpointNeedsMoreThanAViewPermission() {
        List<String> violations = classes.stream()
                .filter(javaClass -> javaClass.isAnnotatedWith(RestController.class))
                .map(JavaClass::reflect)
                .flatMap(AccessArchitectureTest::writesGatedOnlyByView)
                .toList();

        assertThat(violations).isEmpty();
    }

    @Test
    void rawMongoPathsNeedANamedExemption() {
        AccessArchitectureRules.RAW_MONGO_NEEDS_A_NAMED_EXEMPTION.check(classes);
    }

    /** The write handlers of {@code controller} whose only access check is a class-level {@code *_VIEW} permission. */
    private static Stream<String> writesGatedOnlyByView(Class<?> controller) {
        RequiresPermission classLevel = controller.getAnnotation(RequiresPermission.class);
        if (classLevel == null || !classLevel.value().endsWith("_VIEW")) {
            return Stream.empty();
        }
        return Arrays.stream(controller.getDeclaredMethods())
                .filter(AccessArchitectureTest::isWrite)
                .filter(method -> !method.isAnnotationPresent(RequiresPermission.class)
                        && !method.isAnnotationPresent(PreAuthorize.class))
                .map(method -> controller.getSimpleName() + "." + method.getName() + " needs only "
                        + classLevel.value());
    }

    private static boolean isWrite(Method method) {
        return method.isAnnotationPresent(PostMapping.class) || method.isAnnotationPresent(PutMapping.class)
                || method.isAnnotationPresent(PatchMapping.class) || method.isAnnotationPresent(DeleteMapping.class);
    }
}
