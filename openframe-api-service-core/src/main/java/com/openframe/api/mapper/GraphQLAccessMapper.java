package com.openframe.api.mapper;

import com.openframe.api.dto.access.CustomerRef;
import com.openframe.api.dto.access.CustomersView;
import com.openframe.data.document.organization.Organization;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.CustomerScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.openframe.graphql.relay.NodeType.ORGANIZATION;

/** Customer ids between GraphQL (global Organization ids) and a stored scope (raw organization ids). */
@Component
@RequiredArgsConstructor
public class GraphQLAccessMapper {

    private final RelayIdCodec relayIdCodec;

    /** A scope as GraphQL shows it, with the names of the customers it lists. */
    public CustomersView toCustomers(CustomerScope scope, List<Organization> customers) {
        if (scope.all()) {
            return CustomersView.allCustomers();
        }
        return new CustomersView(false, customers.stream()
                .map(customer -> new CustomerRef(
                        relayIdCodec.encode(ORGANIZATION, customer.getOrganizationId()), customer.getName()))
                .toList());
    }

    /** Global Organization ids as raw organization ids. */
    public Set<String> toOrganizationIds(Collection<String> globalIds) {
        return new LinkedHashSet<>(relayIdCodec.decodeAll(List.copyOf(globalIds), ORGANIZATION));
    }
}
