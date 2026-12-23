package com.openframe.data.repository.user;

import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.document.user.filter.UserQueryFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.springframework.util.StringUtils.hasText;

@RequiredArgsConstructor
@Slf4j
public class CustomUserRepositoryImpl implements CustomUserRepository {

    private static final String FIELD_EMAIL = "email";
    private static final String FIELD_FIRST_NAME = "firstName";
    private static final String FIELD_LAST_NAME = "lastName";
    private static final String FIELD_STATUS = "status";
    private static final String FIELD_ROLES = "roles";
    private static final String FIELD_CREATED_AT = "createdAt";
    private static final String FIELD_ID = "id";
    private static final String REGEX_FLAG_CASE_INSENSITIVE = "i";

    // Shared by both reads, so a cursor taken from one page lands in the same order on the next. The
    // row id is there to break ties: createdAt alone is not unique.
    private static final Sort PAGE_SORT =
            Sort.by(Sort.Order.desc(FIELD_CREATED_AT), Sort.Order.desc(FIELD_ID));

    private final MongoTemplate mongoTemplate;

    @Override
    public List<User> findUsersBySearch(UserQueryFilter filter, int limit) {
        Query query = pageQuery(buildQuery(filter), limit);
        log.debug("Executing MongoDB user search query: {}", query);
        return mongoTemplate.find(query, User.class);
    }

    @Override
    public List<User> findUsersPage(UserListFilter filter, String cursor, boolean backward, int limit) {
        List<Criteria> criteria = listCriteria(filter);
        UserPageCursor.parse(cursor)
                .map(position -> pastPosition(position, backward))
                .ifPresent(criteria::add);
        Sort.Direction fetchDirection = backward ? Sort.Direction.DESC : Sort.Direction.ASC;
        Sort sort = Sort.by(fetchDirection, FIELD_EMAIL, FIELD_ID);
        Query query = toQuery(criteria)
                .with(sort)
                .limit(limit);
        log.debug("Executing MongoDB user page query: {}", query);
        return mongoTemplate.find(query, User.class);
    }

    private static Criteria pastPosition(UserPageCursor position, boolean backward) {
        Criteria email = Criteria.where(FIELD_EMAIL);
        Criteria pastEmail = backward ? email.lt(position.email()) : email.gt(position.email());
        Criteria id = Criteria.where(FIELD_ID);
        Criteria pastId = backward ? id.lt(position.id()) : id.gt(position.id());
        Criteria sameEmail = Criteria.where(FIELD_EMAIL).is(position.email());
        Criteria sameEmailPastId = new Criteria().andOperator(sameEmail, pastId);
        return new Criteria().orOperator(pastEmail, sameEmailPastId);
    }

    @Override
    public long countUsers(UserListFilter filter) {
        return mongoTemplate.count(toQuery(listCriteria(filter)), User.class);
    }

    private List<Criteria> listCriteria(UserListFilter filter) {
        List<Criteria> criteria = new ArrayList<>();
        if (filter.statuses() != null && !filter.statuses().isEmpty()) {
            criteria.add(Criteria.where(FIELD_STATUS).in(filter.statuses()));
        }
        if (filter.roles() != null && !filter.roles().isEmpty()) {
            criteria.add(Criteria.where(FIELD_ROLES).in(filter.roles()));
        }
        if (filter.excludeIds() != null && !filter.excludeIds().isEmpty()) {
            criteria.add(Criteria.where(FIELD_ID).nin(filter.excludeIds()));
        }
        String search = filter.search();
        if (hasText(search)) {
            for (String token : search.trim().split("\\s+")) {
                String pattern = Pattern.quote(token);
                criteria.add(new Criteria().orOperator(
                        Criteria.where(FIELD_FIRST_NAME).regex(pattern, REGEX_FLAG_CASE_INSENSITIVE),
                        Criteria.where(FIELD_LAST_NAME).regex(pattern, REGEX_FLAG_CASE_INSENSITIVE),
                        new Criteria().andOperator(
                                Criteria.where(FIELD_EMAIL).regex(pattern, REGEX_FLAG_CASE_INSENSITIVE),
                                Criteria.where(FIELD_STATUS).ne(UserStatus.SELF_DELETED))));
            }
        }
        return criteria;
    }

    // One keyless $and: the tenant template adds its own keyed tenantId criteria next to it.
    private static Query toQuery(List<Criteria> criteria) {
        return criteria.isEmpty() ? new Query() : new Query(new Criteria().andOperator(criteria));
    }

    @Override
    public List<User> findUserPageAfter(UserQueryFilter filter, UserSortKey after, int limit) {
        Query query = pageQuery(buildQuery(filter).addCriteria(afterCriteria(after)), limit);
        log.debug("Executing MongoDB user search query after {}: {}", after.id(), query);
        return mongoTemplate.find(query, User.class);
    }

    private static Query pageQuery(Query query, int limit) {
        return query.with(PAGE_SORT).limit(limit);
    }

    private static Criteria afterCriteria(UserSortKey after) {
        if (after.createdAt() == null) {
            // Already among the rows that carry no creation date, so only the id moves on.
            return new Criteria().andOperator(
                    Criteria.where(FIELD_CREATED_AT).is(null),
                    Criteria.where(FIELD_ID).lt(after.id()));
        }
        // A range query never matches a missing createdAt, so those rows are named on their own.
        // They sort last, so they are reached only once the dated rows run out.
        return new Criteria().orOperator(
                Criteria.where(FIELD_CREATED_AT).lt(after.createdAt()),
                new Criteria().andOperator(
                        Criteria.where(FIELD_CREATED_AT).is(after.createdAt()),
                        Criteria.where(FIELD_ID).lt(after.id())),
                Criteria.where(FIELD_CREATED_AT).is(null));
    }

    private Query buildQuery(UserQueryFilter filter) {
        Query query = new Query();
        if (filter == null) {
            return query;
        }
        if (filter.getStatus() != null) {
            query.addCriteria(Criteria.where(FIELD_STATUS).is(filter.getStatus()));
        }
        if (hasText(filter.getEmailRegex())) {
            query.addCriteria(Criteria.where(FIELD_EMAIL)
                    .regex(Pattern.quote(filter.getEmailRegex()), REGEX_FLAG_CASE_INSENSITIVE));
        }
        if (hasText(filter.getNameRegex())) {
            String pattern = Pattern.quote(filter.getNameRegex());
            query.addCriteria(new Criteria().orOperator(
                    Criteria.where(FIELD_FIRST_NAME).regex(pattern, REGEX_FLAG_CASE_INSENSITIVE),
                    Criteria.where(FIELD_LAST_NAME).regex(pattern, REGEX_FLAG_CASE_INSENSITIVE)
            ));
        }
        return query;
    }

    @Override
    public boolean addCustomerToScope(String userId, String organizationId) {
        Query limitedPerson = Query.query(Criteria.where("_id").is(userId)
                .and("access.scope.type").is("ORGANIZATIONS")
                .and("access.roleId").nin("OWNER", "ADMIN")
                .and("access.scope.organizationIds").ne(organizationId));
        Update addCustomer = new Update().addToSet("access.scope.organizationIds", organizationId);
        // matched, not modified: a versioned entity's update always bumps the version
        return mongoTemplate.updateFirst(limitedPerson, addCustomer, User.class).getMatchedCount() > 0;
    }
}
