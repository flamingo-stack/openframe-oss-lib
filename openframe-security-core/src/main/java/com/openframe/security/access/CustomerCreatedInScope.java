package com.openframe.security.access;

/**
 * A person limited to some customers created a customer (decision 7): the access module adds it to their scope, so
 * they can open what they made. Published after the customer is saved.
 *
 * @param personId       the user id of the creator
 * @param organizationId the new customer's organization id
 */
public record CustomerCreatedInScope(String personId, String organizationId) {
}
