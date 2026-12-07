package com.openframe.data.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Component
public class OsUpdatePolicyChooser {

    private static final Comparator<Instant> NO_DATE_LAST = Comparator.nullsLast(Comparator.naturalOrder());
    private static final Comparator<OsUpdatePolicy> CREATED_FIRST = Comparator
            .comparing(OsUpdatePolicy::getCreatedAt, NO_DATE_LAST)
            .thenComparing(OsUpdatePolicy::getId);

    // The policy a device without one joins by itself: the policy of its product type that takes its
    // organization; none = the policy of its product type that takes every organization. Several fit = the one
    // created first. A disabled policy is chosen as an enabled one.
    // Null = the product type of the device is not reported, or no policy fits.
    public OsUpdatePolicy choose(DeviceOsState deviceOsState, Collection<OsUpdatePolicy> osUpdatePolicies) {
        OsProductType osProductType = deviceOsState.getOsProductType();
        if (osProductType == null) {
            return null;
        }
        String organizationId = deviceOsState.getOrganizationId();
        List<OsUpdatePolicy> policiesOfProductType = osUpdatePolicies.stream()
                .filter(osUpdatePolicy -> osUpdatePolicy.getOsProductType() == osProductType)
                .sorted(CREATED_FIRST)
                .toList();
        return policiesOfProductType.stream()
                .filter(osUpdatePolicy -> takesOrganization(osUpdatePolicy, organizationId))
                .findFirst()
                .or(() -> findOfEveryOrganization(policiesOfProductType))
                .orElse(null);
    }

    private Optional<OsUpdatePolicy> findOfEveryOrganization(List<OsUpdatePolicy> osUpdatePolicies) {
        return osUpdatePolicies.stream()
                .filter(osUpdatePolicy -> CollectionUtils.isEmpty(osUpdatePolicy.getOrganizationIds()))
                .findFirst();
    }

    private boolean takesOrganization(OsUpdatePolicy osUpdatePolicy, String organizationId) {
        List<String> organizationIds = osUpdatePolicy.getOrganizationIds();
        return organizationId != null && organizationIds != null && organizationIds.contains(organizationId);
    }
}
