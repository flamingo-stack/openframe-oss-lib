package com.openframe.data.repository.rmm.software;

import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.software.FleetSource;
import com.openframe.data.document.rmm.software.PackageMatchState;
import com.openframe.data.document.rmm.software.Software;
import com.openframe.data.document.rmm.software.SoftwareAutoUpdateStatus;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.ReplaceOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.springframework.util.StringUtils.hasText;

@Repository
@RequiredArgsConstructor
public class CustomSoftwareRepositoryImpl implements CustomSoftwareRepository {

    private static final String TENANT_ID = "tenantId";
    private static final String SOURCE = "source";
    private static final String MATCH = "packageMatch";
    private static final String MATCH_STATE = "packageMatch.state";
    private static final String MATCH_MANAGER = "packageMatch.manager";
    private static final String ADOPTION_STATE = "adoptionMatch.state";
    private static final String ADOPTION_MANAGER = "adoptionMatch.manager";
    private static final String TITLE_ID = "softwareTitleId";
    private static final List<String> BREW_SOURCES =
            List.of(FleetSource.HOMEBREW_PACKAGES.getFleetName(), FleetSource.HOMEBREW_CASKS.getFleetName());

    private final MongoTemplate mongoTemplate;

    // count takes the query's skip and limit into account, so it runs before the page is applied
    @Override
    public Page<Software> findTitles(SoftwareTitleQuery titles, Pageable pageable) {
        Criteria criteria = criteria(titles);
        long total = mongoTemplate.count(Query.query(criteria), Software.class);
        Query page = Query.query(criteria).with(pageable);
        List<Software> content = mongoTemplate.find(page, Software.class);
        return new PageImpl<>(content, pageable, total);
    }

    @Override
    public void upsertByTitle(Software software) {
        Criteria key = Criteria.where(TENANT_ID).is(software.getTenantId())
                .and(TITLE_ID).is(software.getSoftwareTitleId());
        Document replacement = MongoReplacements.withoutId(mongoTemplate, software);
        String collection = mongoTemplate.getCollectionName(Software.class);
        mongoTemplate.replace(Query.query(key), replacement, ReplaceOptions.replaceOptions().upsert(), collection);
    }

    @Override
    public boolean writeSummaries(String tenantId, List<Long> keys,
                   Map<Long, Instant> previous, Map<Long, Software> summaries) {
        return new SummaryBatch<Long, Software>(mongoTemplate, Software.class, TITLE_ID, tenantId)
                .write(keys, previous, summaries);
    }

    private static Criteria criteria(SoftwareTitleQuery titles) {
        Criteria criteria = Criteria.where(TENANT_ID).is(titles.getTenantId()).and("devicesCount").gt(0);
        if (hasText(titles.getNameLower())) {
            criteria.and("nameLower").regex(Pattern.quote(titles.getNameLower()));
        }
        if (titles.isVulnerableOnly()) {
            criteria.and("cveCount").gt(0);
        }
        List<Criteria> narrowed = new ArrayList<>();
        Boolean manageable = titles.getManageable();
        if (manageable != null) {
            Criteria byManager = manageable ? managed(titles) : unmanaged(titles);
            narrowed.add(byManager);
        }
        if (titles.getOsSources() != null) {
            Criteria bySystem = Criteria.where(SOURCE).in(titles.getOsSources());
            narrowed.add(bySystem);
        }
        if (titles.getInstallerSources() != null) {
            Criteria bySource = chosenSources(titles);
            narrowed.add(bySource);
        }
        if (titles.getAutoUpdateStatuses() != null) {
            Criteria byAutoUpdate = chosenAutoUpdate(titles);
            narrowed.add(byAutoUpdate);
        }
        return narrowed.isEmpty() ? criteria : criteria.andOperator(narrowed);
    }

    private static Criteria managed(SoftwareTitleQuery titles) {
        return new Criteria().orOperator(
                Criteria.where(SOURCE).in(titles.getManagerSources()),
                Criteria.where(MATCH_STATE).is(PackageMatchState.MATCHED));
    }

    // $ne also takes a title the matcher never saw
    private static Criteria unmanaged(SoftwareTitleQuery titles) {
        return new Criteria().andOperator(
                Criteria.where(SOURCE).nin(titles.getManagerSources()),
                Criteria.where(MATCH_STATE).ne(PackageMatchState.MATCHED));
    }

    private static Criteria chosenSources(SoftwareTitleQuery titles) {
        List<Criteria> chosen = new ArrayList<>();
        Criteria installed = Criteria.where(SOURCE).in(titles.getInstallerSources());
        chosen.add(installed);
        if (titles.isMatchedChosen()) {
            Criteria matched = Criteria.where(MATCH_STATE).is(PackageMatchState.MATCHED)
                    .and(MATCH_MANAGER).is(PackageManagerType.WINGET);
            chosen.add(matched);
        }
        if (titles.isUnmanagedChosen()) {
            Criteria unmanaged = unmanaged(titles);
            chosen.add(unmanaged);
        }
        return new Criteria().orOperator(chosen);
    }

    private static Criteria chosenAutoUpdate(SoftwareTitleQuery titles) {
        List<Criteria> chosen = titles.getAutoUpdateStatuses().stream()
                .map(status -> autoUpdate(status, titles))
                .toList();
        return new Criteria().orOperator(chosen);
    }

    // a brew title projected before brew titles were matched has no match state yet and stays OFF until its next sync
    private static Criteria autoUpdate(SoftwareAutoUpdateStatus status, SoftwareTitleQuery titles) {
        return switch (status) {
            case ON -> Criteria.where(TITLE_ID).in(titles.getEnabledPolicyTitleIds());
            case OFF -> new Criteria().orOperator(
                    Criteria.where(TITLE_ID).in(titles.getPolicyTitleIds()).nin(titles.getEnabledPolicyTitleIds()),
                    withoutPolicy(titles).orOperator(
                            Criteria.where(MATCH_STATE).is(PackageMatchState.MATCHED),
                            Criteria.where(SOURCE).in(BREW_SOURCES).and(MATCH_STATE).ne(PackageMatchState.NO_PACKAGE)));
            case NO_PACKAGE -> new Criteria().andOperator(
                    withoutPolicy(titles),
                    withoutPackage(),
                    new Criteria().norOperator(adoptable(titles)));
            case NEEDS_ADOPTION -> new Criteria().andOperator(
                    withoutPolicy(titles).and(MATCH_STATE).ne(PackageMatchState.MATCHED),
                    adoptable(titles));
        };
    }

    // no matcher of a managing package takes a Mac app: without a packageMatch its adoption match is the answer
    private static Criteria withoutPackage() {
        return new Criteria().orOperator(
                Criteria.where(MATCH_STATE).is(PackageMatchState.NO_PACKAGE),
                Criteria.where(MATCH).isNull().and(ADOPTION_STATE).is(PackageMatchState.NO_PACKAGE));
    }

    private static Criteria adoptable(SoftwareTitleQuery titles) {
        return Criteria.where(ADOPTION_STATE).is(PackageMatchState.MATCHED)
                .and(ADOPTION_MANAGER).in(titles.getAdoptionManagers());
    }

    private static Criteria withoutPolicy(SoftwareTitleQuery titles) {
        return Criteria.where(TITLE_ID).nin(titles.getPolicyTitleIds());
    }
}
