package com.openframe.api.controller;

import com.openframe.data.service.OrganizationService;
import com.openframe.api.service.CustomerScopeGuard;
import com.openframe.api.service.installer.InstallerDownloadService;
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
class InstallerDownloadControllerWiringTest {

    private static final String URL_TEMPLATE_KEY = "openframe.installer.file.url-template";
    private static final String URL_TEMPLATE =
            "https://{tenantDomain}/v0/api/assets/download?agent=installer&platform={platform}";

    @Mock private InstallerDownloadService installerDownloadService;
    @Mock private OrganizationService organizationService;

    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.registerBean(InstallerDownloadService.class, () -> installerDownloadService);
        context.registerBean(CustomerScopeGuard.class, () -> new CustomerScopeGuard(organizationService));
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {URL_TEMPLATE, ""})
    void register_urlTemplateKeyPresent_controllerRegistered(String urlTemplate) {
        // setup
        TestPropertyValues.of(URL_TEMPLATE_KEY + "=" + urlTemplate).applyTo(context);

        // execution
        context.register(InstallerDownloadController.class);
        context.refresh();
        String[] controllers = context.getBeanNamesForType(InstallerDownloadController.class);

        // verifications
        assertThat(controllers).hasSize(1);
    }

    @Test
    void register_urlTemplateKeyAbsent_controllerNotRegistered() {
        // setup

        // execution
        context.register(InstallerDownloadController.class);
        context.refresh();
        String[] controllers = context.getBeanNamesForType(InstallerDownloadController.class);

        // verifications
        assertThat(controllers).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE"})
    void register_urlTemplateKeyFalse_controllerNotRegistered(String urlTemplate) {
        // setup
        TestPropertyValues.of(URL_TEMPLATE_KEY + "=" + urlTemplate).applyTo(context);

        // execution
        context.register(InstallerDownloadController.class);
        context.refresh();
        String[] controllers = context.getBeanNamesForType(InstallerDownloadController.class);

        // verifications
        assertThat(controllers).isEmpty();
    }
}
