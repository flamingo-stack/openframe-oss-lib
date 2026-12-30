package com.openframe.security.access;

import com.netflix.graphql.dgs.DgsData;
import com.netflix.graphql.dgs.DgsQuery;
import com.openframe.security.access.architecture.AccessArchitectureRules;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The shared access rules against small fixtures: each rule passes the right shape and names the wrong one.
 */
class AccessArchitectureRulesTest {

    @Test
    void operationsDeclareAccess_acceptsMethodAndClassAnnotations() {
        JavaClasses classes = importClasses(DeclaredOperations.class, ClassLevelOperations.class);

        assertThat(AccessArchitectureRules.report(AccessArchitectureRules.OPERATIONS_DECLARE_ACCESS, classes)).isEmpty();
    }

    @Test
    void operationsDeclareAccess_namesAnOperationWithout() {
        List<String> violations = AccessArchitectureRules.report(
                AccessArchitectureRules.OPERATIONS_DECLARE_ACCESS, importClasses(UndeclaredOperations.class));

        assertThat(violations).singleElement().asString().contains("UndeclaredOperations.list()");
    }

    @Test
    void onlyCatalogueAuthorities_namesUnknownPermissionsAndAuthorities() {
        List<String> violations = AccessArchitectureRules.report(
                AccessArchitectureRules.ONLY_CATALOGUE_AUTHORITIES, importClasses(UnknownAuthorities.class));

        assertThat(violations).hasSize(2)
                .anySatisfy(violation -> assertThat(violation).contains("requires DEVICES_EDIT"))
                .anySatisfy(violation -> assertThat(violation).contains("names ADMIN"));
    }

    @Test
    void onlyCatalogueAuthorities_acceptsTheCatalogueTheTypesAndTheAnnotationsThemselves() {
        JavaClasses classes = importClasses(DeclaredOperations.class, ClassLevelOperations.class,
                RequiresPermission.class, StaffOnly.class, StaffOrDevice.class, DeviceOnly.class, AccessExempt.class,
                PublicOperation.class);

        assertThat(AccessArchitectureRules.report(AccessArchitectureRules.ONLY_CATALOGUE_AUTHORITIES, classes)).isEmpty();
    }

    @Test
    void noRoleNames_namesHasRoleAndLegacyRoles() {
        List<String> violations = AccessArchitectureRules.report(
                AccessArchitectureRules.NO_ROLE_NAMES_IN_EXPRESSIONS, importClasses(RoleChecks.class));

        assertThat(violations).hasSize(2);
        assertThat(AccessArchitectureRules.report(AccessArchitectureRules.NO_ROLE_NAMES_IN_EXPRESSIONS,
                importClasses(DeclaredOperations.class))).isEmpty();
    }

    @Test
    void noPrincipalRoles_namesACallerOutsideTheSecurityModule() {
        List<String> violations = AccessArchitectureRules.report(
                AccessArchitectureRules.NO_PRINCIPAL_ROLES_OUTSIDE_SECURITY,
                new ClassFileImporter().importPackages("com.openframe.fixture.access"));

        assertThat(violations).singleElement().asString().contains("getRoles");
    }

    @Test
    void graphQl_rootOperationsNeedAccessAndFieldResolversMustNotCarryOne() {
        JavaClasses good = importClasses(GraphQlOperations.class);
        JavaClasses bad = importClasses(ClassLevelGraphQlOperations.class);

        assertThat(AccessArchitectureRules.report(AccessArchitectureRules.OPERATIONS_DECLARE_ACCESS, good)).isEmpty();
        assertThat(AccessArchitectureRules.report(AccessArchitectureRules.FIELD_RESOLVERS_DECLARE_NO_ACCESS, good))
                .isEmpty();
        assertThat(AccessArchitectureRules.report(AccessArchitectureRules.FIELD_RESOLVERS_DECLARE_NO_ACCESS, bad))
                .singleElement().asString().contains("ClassLevelGraphQlOperations.tags()").contains("from its class");
    }

    @Test
    void graphQl_aRootOperationWithoutAccessIsNamed() {
        List<String> violations = AccessArchitectureRules.report(AccessArchitectureRules.OPERATIONS_DECLARE_ACCESS,
                importClasses(UndeclaredGraphQlOperations.class));

        assertThat(violations).hasSize(2)
                .anySatisfy(violation -> assertThat(violation).contains("devices()"))
                .anySatisfy(violation -> assertThat(violation).contains("rename()"));
    }

    @Test
    void noPermissionLiterals_namesCataloguePermissionsInRawExpressions() {
        List<String> violations = AccessArchitectureRules.report(
                AccessArchitectureRules.NO_PERMISSION_LITERALS_IN_EXPRESSIONS, importClasses(PermissionLiterals.class));

        assertThat(violations).hasSize(2)
                .anySatisfy(violation -> assertThat(violation).contains("PermissionLiterals.edit").contains("DEVICES_MANAGE"))
                .anySatisfy(violation -> assertThat(violation).contains("PermissionLiterals.read").contains("DEVICES_VIEW"));
    }

    @Test
    void noPermissionLiterals_acceptsAnnotationsBeansAndPrincipalTypes() {
        JavaClasses classes = importClasses(DeclaredOperations.class, ClassLevelOperations.class,
                RequiresPermission.class, StaffOnly.class, StaffOrDevice.class, DeviceOnly.class, AccessExempt.class,
                PublicOperation.class);

        assertThat(AccessArchitectureRules.report(AccessArchitectureRules.NO_PERMISSION_LITERALS_IN_EXPRESSIONS,
                classes)).isEmpty();
    }

    @Test
    void knownAuthorities_areTheCatalogueAndThePrincipalTypes() {
        assertThat(AccessArchitectureRules.knownAuthorities()).contains(Permissions.DEVICES_VIEW, "STAFF", "DEVICE")
                .doesNotContain("ADMIN", "OWNER", "AGENT");
    }

    private static JavaClasses importClasses(Class<?>... classes) {
        return new ClassFileImporter().importClasses(classes);
    }

    static class DeclaredOperations {

        @GetMapping("/devices")
        @RequiresPermission(Permissions.DEVICES_VIEW)
        public String list() {
            return "devices";
        }

        @PostMapping("/time")
        @PreAuthorize("hasAuthority('STAFF') and @timeEntryAccess.canChange(#id, authentication)")
        public String edit(String id) {
            return id;
        }

        @GetMapping("/health")
        @PublicOperation(reason = "health check")
        public String health() {
            return "OK";
        }

        /** Not an operation: needs nothing. */
        public String helper() {
            return "helper";
        }
    }

    @RequiresPermission(Permissions.TICKETS_VIEW)
    static class ClassLevelOperations {

        @GetMapping("/tickets")
        public String list() {
            return "tickets";
        }

        @PostMapping("/tickets")
        @RequiresPermission(Permissions.TICKETS_MANAGE)
        public String create() {
            return "created";
        }
    }

    static class UndeclaredOperations {

        @GetMapping("/anything")
        public String list() {
            return "anything";
        }
    }

    static class UnknownAuthorities {

        @GetMapping("/devices")
        @RequiresPermission("DEVICES_EDIT")
        public String list() {
            return "devices";
        }

        @GetMapping("/admin")
        @PreAuthorize("hasAnyAuthority('STAFF', 'ADMIN')")
        public String admin() {
            return "admin";
        }
    }

    static class GraphQlOperations {

        @DgsQuery
        @RequiresPermission(Permissions.DEVICES_VIEW)
        public String devices() {
            return "devices";
        }

        @DgsData(parentType = "Mutation", field = "renameDevice")
        @RequiresPermission(Permissions.DEVICES_MANAGE)
        public String rename() {
            return "renamed";
        }

        @DgsData(parentType = "Machine", field = "tags")
        public String tags() {
            return "tags";
        }
    }

    @RequiresPermission(Permissions.DEVICES_VIEW)
    static class ClassLevelGraphQlOperations {

        @DgsQuery
        public String devices() {
            return "devices";
        }

        @DgsData(parentType = "Machine", field = "tags")
        public String tags() {
            return "tags";
        }
    }

    static class UndeclaredGraphQlOperations {

        @DgsQuery
        public String devices() {
            return "devices";
        }

        @DgsData(parentType = "Mutation", field = "renameDevice")
        public String rename() {
            return "renamed";
        }

        @DgsData(parentType = "Machine", field = "tags")
        public String tags() {
            return "tags";
        }
    }

    static class PermissionLiterals {

        @PostMapping("/edit")
        @PreAuthorize("hasAuthority('DEVICES_MANAGE') or @deviceAccess.isMine(#id, authentication)")
        public String edit(String id) {
            return id;
        }

        @GetMapping("/read")
        @PostAuthorize("hasAnyAuthority('STAFF', 'DEVICES_VIEW')")
        public String read() {
            return "read";
        }
    }

    static class RoleChecks {

        @GetMapping("/a")
        @PreAuthorize("hasRole('ADMIN')")
        public String a() {
            return "a";
        }

        @GetMapping("/b")
        @PreAuthorize("hasAuthority('OWNER')")
        public String b() {
            return "b";
        }
    }
}
