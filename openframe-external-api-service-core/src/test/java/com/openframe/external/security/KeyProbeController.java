package com.openframe.external.security;

import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.CallerCustomers;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Answers who the chain says the caller is, on a key-only path and on an open one. */
@RestController
class KeyProbeController {

    static final String API_PATH = "/api/v1/probe";
    static final String TOOLS_PATH = "/tools/fleet/api/v1/hosts";
    static final String DOCS_PATH = "/api-docs/external";
    static final String MANAGE_PATH = "/api/v1/probe/manage";
    static final String CUSTOMERS_PATH = "/api/v1/probe/customers";

    @GetMapping(API_PATH)
    String api() {
        return caller();
    }

    @GetMapping(TOOLS_PATH)
    String tools() {
        return caller();
    }

    @GetMapping(DOCS_PATH)
    String docs() {
        return caller();
    }

    @PostMapping(MANAGE_PATH)
    @RequiresPermission(Permissions.DEVICES_MANAGE)
    String manage() {
        return caller();
    }

    /** The customers the request is limited to, sorted, or {@code every customer}. */
    @GetMapping(CUSTOMERS_PATH)
    String customers() {
        return CallerCustomers.restriction()
                .map(customers -> String.join(",", customers.stream().sorted().toList()))
                .orElse("every customer");
    }

    /** {@code key:<owner>} for an API key, {@code none} otherwise. */
    private static String caller() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof AccessAuthentication key) {
            return "key:" + key.getName();
        }
        return "none";
    }
}
