package com.openframe.api.service;

import com.openframe.core.email.PublicMailDomains;
import com.openframe.core.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class DomainValidationService {

    private final DomainExistenceValidator domainExistenceValidator;

    /**
     * Whether another tenant already holds any of the domains.
     */
    public boolean isHeldElsewhere(List<String> domains) {
        return !domains.isEmpty() && domainExistenceValidator.anyExists(domains);
    }

    public void validateExists(List<String> domains) {
        if (isHeldElsewhere(domains)) {
            throw new BadRequestException("One or more domains already exist in the system");
        }
    }

    public void validateGenericPublicDomain(List<String> domains) {
        if (domains.isEmpty()) {
            return;
        }
        Set<String> publicDomains = PublicMailDomains.names();
        List<String> found = domains.stream()
                .filter(publicDomains::contains)
                .toList();

        if (!found.isEmpty()) {
            throw new BadRequestException("Generic domains not allowed: " + found);
        }
    }

    public boolean isGenericPublicDomain(String domain) {
        return PublicMailDomains.names().contains(domain);
    }
}
