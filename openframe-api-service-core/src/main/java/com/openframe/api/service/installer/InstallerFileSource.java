package com.openframe.api.service.installer;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.service.tenant.TenantDomainService;
import com.openframe.data.document.installer.InstallerPlatform;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.regex.Pattern;

@Component
@Slf4j
public class InstallerFileSource {

    private static final String TENANT_DOMAIN_PLACEHOLDER = "{tenantDomain}";
    private static final String PLATFORM_PLACEHOLDER = "{platform}";
    private static final Pattern HOST_NAME = Pattern.compile("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*");
    private static final byte[] WINDOWS_SIGNATURE = {'M', 'Z'};
    private static final byte[] MACOS_SIGNATURE = {'x', 'a', 'r', '!'};

    private final InstallerFileClient installerFileClient;
    private final TenantDomainService tenantDomainService;
    private final InstallerFileProperties installerFileProperties;
    private final Cache<InstallerPlatform, byte[]> installerFiles;

    public InstallerFileSource(InstallerFileClient installerFileClient, TenantDomainService tenantDomainService,
                               InstallerFileProperties installerFileProperties) {
        this.installerFileClient = installerFileClient;
        this.tenantDomainService = tenantDomainService;
        this.installerFileProperties = installerFileProperties;
        this.installerFiles = Caffeine.newBuilder()
                .expireAfter(Expiry.creating((InstallerPlatform platform, byte[] file) ->
                        installerFileProperties.getCacheTtl()))
                .build();
    }

    public byte[] file(InstallerPlatform platform) {
        String tenantHost = requireTenantHost();
        return installerFiles.get(platform, requested -> fetch(requested, tenantHost));
    }

    private String requireTenantHost() {
        String tenantDomain = tenantDomainService.getTenantDomain();
        if (tenantDomain == null || !HOST_NAME.matcher(tenantDomain).matches()) {
            log.error("Installer file not served, the tenant domain is not a host name");
            throw new InstallerFileUnavailableException();
        }
        return tenantDomain;
    }

    private byte[] fetch(InstallerPlatform platform, String tenantHost) {
        String urlTemplate = requireUrlTemplate();
        String url = urlOf(urlTemplate, platform, tenantHost);
        byte[] content = fetchOrUnavailable(url, platform);
        if (!isInstallerFile(content, platform)) {
            log.error("Installer file source did not return a {} installer", platform.value());
            throw new InstallerFileUnavailableException();
        }
        return content;
    }

    private byte[] fetchOrUnavailable(String url, InstallerPlatform platform) {
        try {
            return installerFileClient.fetch(url);
        } catch (RuntimeException e) {
            log.error("Installer file for {} could not be fetched", platform.value(), e);
            throw new InstallerFileUnavailableException(e);
        }
    }

    private String requireUrlTemplate() {
        String urlTemplate = installerFileProperties.getUrlTemplate();
        if (!StringUtils.hasText(urlTemplate)) {
            log.error("Installer file not served, the file address is not configured");
            throw new InstallerFileUnavailableException();
        }
        return urlTemplate;
    }

    private static String urlOf(String urlTemplate, InstallerPlatform platform, String tenantHost) {
        return urlTemplate
                .replace(TENANT_DOMAIN_PLACEHOLDER, tenantHost)
                .replace(PLATFORM_PLACEHOLDER, platform.value());
    }

    private static boolean isInstallerFile(byte[] content, InstallerPlatform platform) {
        byte[] signature = signatureOf(platform);
        return content != null && content.length >= signature.length
                && Arrays.equals(content, 0, signature.length, signature, 0, signature.length);
    }

    private static byte[] signatureOf(InstallerPlatform platform) {
        return switch (platform) {
            case WINDOWS -> WINDOWS_SIGNATURE;
            case MACOS -> MACOS_SIGNATURE;
        };
    }
}
