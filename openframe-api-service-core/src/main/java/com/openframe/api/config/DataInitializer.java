package com.openframe.api.config;

import com.openframe.api.service.ApiServiceAudit;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.repository.oauth.OAuthClientRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class DataInitializer {

    private final Environment env;

    @Bean
    CommandLineRunner initOAuthClients(OAuthClientRepository clientRepository, ApiServiceAudit apiServiceAudit) {
        return _ -> {
            String clientId = env.getProperty("oauth.client.default.id");
            String clientSecret = env.getProperty("oauth.client.default.secret");

            log.info("Initializing OAuth client - ID: {}", clientId);
            log.debug("Client secret length: {}", clientSecret != null ? clientSecret.length() : 0);

            clientRepository.findByClientId(clientId).ifPresentOrElse(
                    client -> updateDefaultClientSecret(client, clientSecret, clientRepository, apiServiceAudit),
                    () -> createDefaultClient(clientId, clientSecret, clientRepository, apiServiceAudit));
        };
    }

    private static void updateDefaultClientSecret(OAuthClient client, String clientSecret,
                                                  OAuthClientRepository clientRepository,
                                                  ApiServiceAudit apiServiceAudit) {
        String clientId = client.getClientId();
        if (client.getClientSecret().equals(clientSecret)) {
            log.info("OAuth client already exists with correct configuration: {}", clientId);
            return;
        }
        apiServiceAudit.updateOAuthClientSecret(client, () -> saveSecret(client, clientSecret, clientRepository));
        log.info("Updated OAuth client secret: {}", clientId);
    }

    private static void saveSecret(OAuthClient client, String clientSecret, OAuthClientRepository clientRepository) {
        client.setClientSecret(clientSecret);
        clientRepository.save(client);
    }

    private static void createDefaultClient(String clientId, String clientSecret,
                                            OAuthClientRepository clientRepository,
                                            ApiServiceAudit apiServiceAudit) {
        OAuthClient client = new OAuthClient();
        client.setClientId(clientId);
        client.setClientSecret(clientSecret);
        client.setGrantTypes(new String[]{"password", "refresh_token"});
        client.setScopes(new String[]{"read", "write"});
        apiServiceAudit.createOAuthClient(client, () -> clientRepository.save(client));
        log.info("Created OAuth client: {}", clientId);
    }
}
