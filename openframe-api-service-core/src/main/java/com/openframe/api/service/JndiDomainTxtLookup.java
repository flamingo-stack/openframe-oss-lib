package com.openframe.api.service;

import com.openframe.core.sso.SsoDomainVerificationProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.naming.Context;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import java.util.Collections;
import java.util.Hashtable;
import java.util.List;

/**
 * Asks the resolver of the host for TXT records, through the DNS provider that ships with the JDK.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JndiDomainTxtLookup implements DomainTxtLookup {

    private static final String TXT = "TXT";
    private static final String DNS_CONTEXT_FACTORY = "com.sun.jndi.dns.DnsContextFactory";
    private static final String TIMEOUT_KEY = "com.sun.jndi.dns.timeout.initial";
    private static final String RETRIES_KEY = "com.sun.jndi.dns.timeout.retries";
    private static final String RETRIES = "1";

    private final SsoDomainVerificationProperties properties;

    @Override
    public List<String> txtRecords(String name) {
        try {
            DirContext context = new InitialDirContext(environment());
            try {
                Attributes attributes = context.getAttributes(name, new String[]{TXT});
                Attribute records = attributes.get(TXT);
                if (records == null) {
                    return List.of();
                }
                List<?> values = Collections.list(records.getAll());
                return values.stream()
                        .map(String::valueOf)
                        .map(JndiDomainTxtLookup::unquoted)
                        .toList();
            } finally {
                context.close();
            }
        } catch (NamingException e) {
            // A name with no record ends here too: the caller treats both as "not found".
            log.info("No TXT record read for {}: {}", name, e.getMessage());
            return List.of();
        }
    }

    private Hashtable<String, String> environment() {
        Hashtable<String, String> environment = new Hashtable<>();
        String timeout = String.valueOf(properties.getLookupTimeoutMs());
        environment.put(Context.INITIAL_CONTEXT_FACTORY, DNS_CONTEXT_FACTORY);
        environment.put(TIMEOUT_KEY, timeout);
        environment.put(RETRIES_KEY, RETRIES);
        return environment;
    }

    /**
     * A resolver may hand a TXT value back in quotes, and a long one as several quoted pieces.
     */
    static String unquoted(String value) {
        return value.replace("\" \"", "").replace("\"", "").trim();
    }
}
