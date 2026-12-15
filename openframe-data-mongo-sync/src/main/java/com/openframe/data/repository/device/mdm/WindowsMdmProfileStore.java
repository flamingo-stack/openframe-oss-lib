package com.openframe.data.repository.device.mdm;

import com.mongodb.ReadPreference;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsMdmProfile.PendingAssignment;
import com.openframe.data.document.device.mdm.WindowsMdmProfileFailurePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.AggregationUpdate;
import org.springframework.data.mongodb.core.aggregation.ComparisonOperators;
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
import org.springframework.data.mongodb.core.aggregation.LiteralOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.ACTIVE;
import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.CREATING;
import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.DELETING;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/** Persists Windows profiles, customer selections, and incident rules for workspaces. */
@Repository
@RequiredArgsConstructor
public class WindowsMdmProfileStore {

    private static final String TENANT = "tenantId";
    private static final String STATE = "state";
    private static final String LEASE_OWNER = "leaseOwner";
    private static final String LEASE_UNTIL = "leaseUntil";
    private static final String ASSIGNMENT_GENERATION = "assignmentGeneration";
    private static final String ORGANIZATIONS = "organizationIds";
    private static final String INCIDENT_RULE = "incidentRule";
    private static final String AUTOMATIC_TICKET_ENABLED = INCIDENT_RULE + ".automaticTicket.enabled";
    private static final String AUTOMATIC_TICKET_ENABLED_AT = "automaticTicketEnabledAt";
    private static final String PENDING_ASSIGNMENT = "pendingAssignment";
    private static final String PENDING_RULE = PENDING_ASSIGNMENT + ".incidentRule";
    private final MongoTemplate mongo;

    public WindowsMdmProfile reserve(WindowsMdmProfile profile) {
        return mongo.insert(profile);
    }

    public Optional<WindowsMdmProfile> active(String tenantId, String profileId) {
        return Optional.ofNullable(mongo.findOne(primary(profile(tenantId, profileId).and(STATE).is(ACTIVE)),
                WindowsMdmProfile.class));
    }

    public Optional<WindowsMdmProfile> forFailure(String tenantId, String profileId) {
        return Optional.ofNullable(mongo.findOne(primary(profile(tenantId, profileId).and(STATE).in(ACTIVE, CREATING)),
                WindowsMdmProfile.class));
    }

    public List<WindowsMdmProfile> active(String tenantId) {
        return mongo.find(primary(where(TENANT).is(tenantId).and(STATE).is(ACTIVE))
                .with(Sort.by("nameKey", "_id")), WindowsMdmProfile.class);
    }

    public List<String> activeProfileOrganizationIds(String tenantId) {
        return mongo.findDistinct(primary(where(TENANT).is(tenantId).and(STATE).is(ACTIVE)),
                ORGANIZATIONS, WindowsMdmProfile.class, String.class);
    }

    public List<WindowsMdmProfile> forReconciliation(String tenantId) {
        return mongo.find(primary(where(TENANT).is(tenantId)), WindowsMdmProfile.class);
    }

    public Optional<WindowsMdmProfile> acquire(String tenantId, String profileId, WindowsMdmProfile.State state,
                                               String owner, Instant now, Instant until) {
        Criteria existing = profile(tenantId, profileId).and(STATE).is(state);
        Criteria available = new Criteria().orOperator(where(LEASE_UNTIL).isNull(), where(LEASE_UNTIL).lte(now));
        Query access = new Query(new Criteria().andOperator(existing, available));
        Update lock = new Update().set(LEASE_OWNER, owner).set(LEASE_UNTIL, until).inc(ASSIGNMENT_GENERATION, 1L);
        return Optional.ofNullable(mongo.findAndModify(access, lock, FindAndModifyOptions.options().returnNew(true),
                WindowsMdmProfile.class));
    }

    public boolean activate(String tenantId, String profileId, String owner) {
        return changeState(tenantId, profileId, owner, CREATING, ACTIVE);
    }

    public boolean startDelete(String tenantId, String profileId, String owner) {
        return changeState(tenantId, profileId, owner, ACTIVE, DELETING);
    }

    public boolean restore(String tenantId, String profileId, String owner) {
        return changeState(tenantId, profileId, owner, DELETING, ACTIVE);
    }

    public void discard(String tenantId, String profileId, String owner) {
        mongo.remove(new Query(owned(tenantId, profileId, owner).and(STATE).in(CREATING, DELETING)),
                WindowsMdmProfile.class);
    }

    public void release(String tenantId, String profileId, String owner) {
        mongo.updateFirst(new Query(owned(tenantId, profileId, owner)), new Update().unset(LEASE_OWNER).unset(LEASE_UNTIL),
                WindowsMdmProfile.class);
    }

    public boolean update(String tenantId, String profileId, String owner, List<String> organizations,
                          Optional<MdmProfileIncidentRule> rule, Instant now) {
        UpdateDefinition changes = assignmentChanges(organizations, rule, now);
        return mongo.updateFirst(new Query(owned(tenantId, profileId, owner).and(STATE).is(ACTIVE)), changes,
                WindowsMdmProfile.class).getMatchedCount() == 1;
    }

    private UpdateDefinition assignmentChanges(List<String> organizations, Optional<MdmProfileIncidentRule> rule, Instant now) {
        if (rule.isEmpty()) {
            return new Update().set(ORGANIZATIONS, organizations);
        }
        return ruleChanges(rule.orElseThrow(), now).set(ORGANIZATIONS).toValue(organizations);
    }

    public boolean stageAssignment(String tenantId, String profileId, String owner, PendingAssignment pending) {
        Query available = new Query(owned(tenantId, profileId, owner).and(STATE).is(ACTIVE)
                .and(PENDING_ASSIGNMENT).isNull());
        Update stage = new Update().set(PENDING_ASSIGNMENT, pending);
        return mongo.updateFirst(available, stage, WindowsMdmProfile.class).getMatchedCount() == 1;
    }

    public Optional<WindowsMdmProfile> commitAssignment(String tenantId, String profileId, String owner,
                                                         PendingAssignment pending) {
        if (pending.incidentRule() == null) {
            return commitAssignmentKeepingRule(tenantId, profileId, owner, pending.organizationIds());
        }
        Query withPendingRule = pendingAssignment(tenantId, profileId, owner).addCriteria(where(PENDING_RULE).ne(null));
        var changes = ruleChanges(pending.incidentRule(), pending.requestedAt())
                .set(ORGANIZATIONS).toValue(pending.organizationIds()).unset(PENDING_ASSIGNMENT);
        return saveAssignment(withPendingRule, changes)
                .or(() -> commitAssignmentKeepingRule(tenantId, profileId, owner, pending.organizationIds()));
    }

    private Optional<WindowsMdmProfile> commitAssignmentKeepingRule(String tenantId, String profileId, String owner,
                                                                    List<String> organizationIds) {
        Query withoutPendingRule = pendingAssignment(tenantId, profileId, owner).addCriteria(where(PENDING_RULE).isNull());
        Update changes = new Update().set(ORGANIZATIONS, organizationIds).unset(PENDING_ASSIGNMENT);
        return saveAssignment(withoutPendingRule, changes);
    }

    private Optional<WindowsMdmProfile> saveAssignment(Query query, UpdateDefinition changes) {
        return Optional.ofNullable(mongo.findAndModify(query, changes, FindAndModifyOptions.options().returnNew(true),
                WindowsMdmProfile.class));
    }

    public void discardAssignment(String tenantId, String profileId, String owner) {
        mongo.updateFirst(pendingAssignment(tenantId, profileId, owner), new Update().unset(PENDING_ASSIGNMENT),
                WindowsMdmProfile.class);
    }

    public Optional<MdmProfileIncidentRule> findTenantFailurePolicy(String tenantId) {
        return Optional.ofNullable(mongo.findOne(primary(where("_id").is(tenantId).and(TENANT).is(tenantId)),
                WindowsMdmProfileFailurePolicy.class)).map(WindowsMdmProfileFailurePolicy::getRule);
    }

    public void saveTenantFailurePolicy(String tenantId, MdmProfileIncidentRule rule) {
        mongo.save(new WindowsMdmProfileFailurePolicy(tenantId, tenantId, rule));
    }

    public void applyTenantFailurePolicyToActiveProfiles(String tenantId, MdmProfileIncidentRule rule, Instant now) {
        mongo.updateMulti(new Query(where(TENANT).is(tenantId).and(STATE).is(ACTIVE)),
                ruleChanges(rule, now).unset(PENDING_RULE), WindowsMdmProfile.class);
    }

    private AggregationUpdate ruleChanges(MdmProfileIncidentRule rule, Instant now) {
        AggregationUpdate changes = AggregationUpdate.update();
        if (rule.createTicket()) {
            var alreadyEnabled = ComparisonOperators.Eq.valueOf(AUTOMATIC_TICKET_ENABLED).equalToValue(true);
            var enabledAt = ConditionalOperators.ifNull(AUTOMATIC_TICKET_ENABLED_AT).thenValueOf("createdAt");
            changes.set(AUTOMATIC_TICKET_ENABLED_AT).toValue(ConditionalOperators.when(alreadyEnabled)
                    .then(enabledAt).otherwise(Date.from(now)));
        } else {
            changes.unset(AUTOMATIC_TICKET_ENABLED_AT);
        }
        Object storedRule = mongo.getConverter().convertToMongoType(rule);
        return changes.set(INCIDENT_RULE).toValue(LiteralOperators.Literal.asLiteral(storedRule));
    }

    private boolean changeState(String tenantId, String profileId, String owner,
                                WindowsMdmProfile.State from, WindowsMdmProfile.State to) {
        return mongo.updateFirst(new Query(owned(tenantId, profileId, owner).and(STATE).is(from)),
                new Update().set(STATE, to), WindowsMdmProfile.class).getMatchedCount() == 1;
    }

    private static Criteria owned(String tenantId, String profileId, String owner) {
        return profile(tenantId, profileId).and(LEASE_OWNER).is(owner);
    }

    private static Query pendingAssignment(String tenantId, String profileId, String owner) {
        return new Query(owned(tenantId, profileId, owner).and(STATE).is(ACTIVE).and(PENDING_ASSIGNMENT).ne(null));
    }

    private static Criteria profile(String tenantId, String profileId) {
        return where("_id").is(profileId).and(TENANT).is(tenantId);
    }

    private static Query primary(Criteria criteria) {
        return new Query(criteria).withReadPreference(ReadPreference.primary());
    }
}
