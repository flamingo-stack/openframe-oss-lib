package com.openframe.notification.spec;

import lombok.Getter;

import java.util.Set;

@Getter
public final class Recipients {

    private final Set<String> users;
    private final Set<String> machines;

    /** The customers the notification is about ({@link Audience#forCustomer}); empty for none. */
    private final Set<String> customers;

    private Recipients(Set<String> users, Set<String> machines, Set<String> customers) {
        this.users = users;
        this.machines = machines;
        this.customers = customers;
    }

    public static Recipients of(Set<String> users, Set<String> machines) {
        return of(users, machines, Set.of());
    }

    /** Recipients of a notification about {@code customers}. */
    public static Recipients of(Set<String> users, Set<String> machines, Set<String> customers) {
        return new Recipients(Set.copyOf(users), Set.copyOf(machines), Set.copyOf(customers));
    }

    public boolean isEmpty() {
        return users.isEmpty() && machines.isEmpty();
    }
}
