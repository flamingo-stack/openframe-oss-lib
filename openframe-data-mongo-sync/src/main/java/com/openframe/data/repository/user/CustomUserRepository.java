package com.openframe.data.repository.user;

import com.openframe.data.document.user.User;
import com.openframe.data.document.user.filter.UserQueryFilter;

import java.util.List;

public interface CustomUserRepository {

    List<User> findUsersBySearch(UserQueryFilter filter, int limit);

    /**
     * Users ordered by {@code (email, _id)}, starting after {@code cursor} (a {@link UserPageCursor}). With
     * {@code backward} the rows before the cursor are returned, nearest first; the caller reverses them for
     * display. The search does not match the synthetic email of a self-deleted user.
     */
    List<User> findUsersPage(UserListFilter filter, String cursor, boolean backward, int limit);

    long countUsers(UserListFilter filter);

    List<User> findUserPageAfter(UserQueryFilter filter, UserSortKey after, int limit);

    /**
     * Adds a customer to a person's stored customers in one atomic {@code $addToSet}, only while that person is
     * limited to named customers below Admin; true when the stored scope changed.
     */
    boolean addCustomerToScope(String userId, String organizationId);
}
