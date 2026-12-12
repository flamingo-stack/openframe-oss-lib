package com.openframe.api.service;

import com.openframe.core.sso.SsoDomainVerificationProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import java.util.ArrayList;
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

    private final SsoDomainVerificationProperties properties;

    @Override
    public List<String> txtRecords(String name) {
        try {
            DirContext context = new InitialDirContext(environment());
            try {
                Attributes attributes = context.getAttributes(name, new String[]{TXT});
                return valuesOf(attributes.get(TXT));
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
        environment.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.dns.DnsContextFactory");
        environment.put("com.sun.jndi.dns.timeout.initial", String.valueOf(properties.getLookupTimeoutMs()));
        environment.put("com.sun.jndi.dns.timeout.retries", "1");
        return environment;
    }

    private List<String> valuesOf(Attribute attribute) throws NamingException {
        List<String> values = new ArrayList<>();
        if (attribute == null) {
            return values;
        }
        NamingEnumeration<?> records = attribute.getAll();
        while (records.hasMore()) {
            String value = String.valueOf(records.next());
            values.add(value.replace("\"", "").trim());
        }
        return values;
    }
}
