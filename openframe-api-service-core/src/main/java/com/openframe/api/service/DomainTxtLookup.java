package com.openframe.api.service;

import java.util.List;

/**
 * Reads the TXT records published under a DNS name.
 */
public interface DomainTxtLookup {

    /**
     * The values of the TXT records under the name; empty when there are none or the lookup failed.
     */
    List<String> txtRecords(String name);
}
