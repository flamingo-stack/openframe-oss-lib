package com.openframe.api.mapper;

import com.openframe.api.dto.access.CustomerRef;
import com.openframe.api.dto.access.CustomersInput;
import com.openframe.api.dto.access.CustomersView;
import com.openframe.data.document.organization.Organization;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.CustomerScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.openframe.graphql.relay.NodeType.ORGANIZATION;
import static com.openframe.graphql.relay.NodeType.USER;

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

    /** The customers an input names; null is every customer. */
    public CustomerScope toScope(CustomersInput customers) {
        boolean everyCustomer = customers == null || customers.isAll();
        if (everyCustomer) {
            return CustomerScope.allCustomers();
        }
        return CustomerScope.of(customers.getIds() == null ? Set.of() : toOrganizationIds(customers.getIds()));
    }

    /** A person's global id as their raw user id. */
    public String toUserId(String globalId) {
        return relayIdCodec.decode(globalId, USER);
    }

    /** An invitation's global id, or its raw id, as its raw id. */
    public String toInvitationId(String id) {
        return relayIdCodec.decode(id, NodeType.INVITATION);
    }

    /** Global Organization ids as raw organization ids. */
    public Set<String> toOrganizationIds(Collection<String> globalIds) {
        return new LinkedHashSet<>(relayIdCodec.decodeAll(List.copyOf(globalIds), ORGANIZATION));
    }
}
