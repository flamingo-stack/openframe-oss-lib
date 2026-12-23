package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.openframe.security.oauth.exception.person.PersonAuthRefusal.DEVICE_TOKEN_REQUIRED;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;

@Component
@ConditionalOnPersonAuth
public class DeviceBearerParser {

    private static final Pattern BEARER_WITH_THREE_PART_TOKEN =
            Pattern.compile("Bearer ([A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+)");
    private static final int TOKEN_GROUP = 1;
    private static final int SINGLE_HEADER = 1;

    public String parse(HttpHeaders headers) {
        List<String> values = headers.getOrEmpty(AUTHORIZATION);
        if (values.size() != SINGLE_HEADER) {
            throw PersonAuthRefusedException.of(DEVICE_TOKEN_REQUIRED);
        }
        String value = values.getFirst();
        Matcher bearer = BEARER_WITH_THREE_PART_TOKEN.matcher(value);
        if (!bearer.matches()) {
            throw PersonAuthRefusedException.of(DEVICE_TOKEN_REQUIRED);
        }
        return bearer.group(TOKEN_GROUP);
    }
}
