package com.openframe.api.controller;

import com.openframe.api.service.CustomerScopeGuard;
import com.openframe.data.service.OrganizationService;
import com.openframe.api.service.installer.InstallerFilesService;
import com.openframe.api.service.installer.InstallerLinkFileService;
import com.openframe.api.service.installer.InstallerLinkRateLimiter;
import com.openframe.api.service.installer.InstallerLinkService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class InstallerLinkControllersWiringTest {

    private static final String URL_TEMPLATE_KEY = "openframe.installer.file.url-template";
    private static final String URL_TEMPLATE =
            "https://{tenantDomain}/v0/api/assets/download?agent=installer&platform={platform}";

    @Mock private InstallerLinkService installerLinkService;
    @Mock private InstallerFilesService installerFilesService;
    @Mock private InstallerLinkFileService installerLinkFileService;
    @Mock private InstallerLinkRateLimiter installerLinkRateLimiter;
    @Mock private OrganizationService organizationService;

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.registerBean(InstallerLinkService.class, () -> installerLinkService);
        context.registerBean(InstallerFilesService.class, () -> installerFilesService);
        context.registerBean(InstallerLinkFileService.class, () -> installerLinkFileService);
        context.registerBean(InstallerLinkRateLimiter.class, () -> installerLinkRateLimiter);
        context.registerBean(CustomerScopeGuard.class, () -> new CustomerScopeGuard(organizationService));
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {URL_TEMPLATE, ""})
    void register_urlTemplateKeyPresent_bothControllersRegistered(String urlTemplate) {
        // setup
        TestPropertyValues.of(URL_TEMPLATE_KEY + "=" + urlTemplate).applyTo(context);

        // execution
        context.register(InstallCodeController.class, InstallerLinkController.class);
        context.refresh();
        String[] admin = context.getBeanNamesForType(InstallCodeController.class);
        String[] anonymous = context.getBeanNamesForType(InstallerLinkController.class);

        // verifications
        assertThat(admin).hasSize(1);
        assertThat(anonymous).hasSize(1);
    }

    @Test
    void register_urlTemplateKeyAbsent_noControllerRegistered() {
        // setup

        // execution
        context.register(InstallCodeController.class, InstallerLinkController.class);
        context.refresh();
        String[] admin = context.getBeanNamesForType(InstallCodeController.class);
        String[] anonymous = context.getBeanNamesForType(InstallerLinkController.class);

        // verifications
        assertThat(admin).isEmpty();
        assertThat(anonymous).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE"})
    void register_urlTemplateKeyFalse_noControllerRegistered(String urlTemplate) {
        // setup
        TestPropertyValues.of(URL_TEMPLATE_KEY + "=" + urlTemplate).applyTo(context);

        // execution
        context.register(InstallCodeController.class, InstallerLinkController.class);
        context.refresh();
        String[] admin = context.getBeanNamesForType(InstallCodeController.class);
        String[] anonymous = context.getBeanNamesForType(InstallerLinkController.class);

        // verifications
        assertThat(admin).isEmpty();
        assertThat(anonymous).isEmpty();
    }
}
