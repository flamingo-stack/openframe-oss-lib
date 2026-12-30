package com.openframe.data.integration.repository.notification;

import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.integration.BaseMongoIntegrationTest;
import com.openframe.data.integration.support.IntegrationTestApplication;
import com.openframe.data.integration.support.NotificationFixtures;
import com.openframe.data.repository.notification.CategoryCount;
import com.openframe.data.repository.notification.NotificationReadStateFilter;
import com.openframe.data.repository.notification.NotificationReadStateRepository;
import com.openframe.data.repository.notification.NotificationRepository;
import com.openframe.data.repository.notification.NotificationWithStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One person's notifications about customer A, customer B, both, and no customer, plus one stored before rows named
 * their customers: the reads of a person limited to A leave out the one about B only; with no customers given, as
 * for a person with every customer, every row is read as before.
 */
@SpringBootTest(classes = IntegrationTestApplication.class)
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class NotificationCustomerScopeIT extends BaseMongoIntegrationTest {

    private static final String ALICE = "user-alice";
    private static final String ORG_A = "org-a";
    private static final String ORG_B = "org-b";
    private static final RecipientType U = RecipientType.USER;
    private static final Set<String> LIMITED_TO_A = Set.of(ORG_A);

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationReadStateRepository readStateRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void seed() {
        mongoTemplate.dropCollection(Notification.class);
        mongoTemplate.dropCollection(NotificationReadState.class);
        send("about-a", NotificationCategory.TICKETS, List.of(ORG_A));
        send("about-b", NotificationCategory.DEVICES, List.of(ORG_B));
        send("about-a-and-b", NotificationCategory.DEVICES, List.of(ORG_A, ORG_B));
        send("about-nobody", NotificationCategory.BILLING, null);
    }

    @Test
    @DisplayName("Given notifications about A, B, A and B, and nobody, when a person limited to A lists and counts them, then the one about B only is left out")
    void limitedToA_leavesOutTheNotificationAboutBOnly() {
        NotificationReadStateFilter filter = NotificationReadStateFilter.builder().customers(LIMITED_TO_A).build();

        assertThat(titles(filter)).containsExactlyInAnyOrder("about-a", "about-a-and-b", "about-nobody");
        assertThat(notificationRepository.countForRecipient(ALICE, U, filter)).isEqualTo(3);
        assertThat(counts(readStateRepository.unreadCountsByCategoryForCustomers(ALICE, U, LIMITED_TO_A)))
                .isEqualTo(Map.of(NotificationCategory.TICKETS, 1L, NotificationCategory.DEVICES, 1L,
                        NotificationCategory.BILLING, 1L));
        assertThat(readStateRepository.existsUnreadForCustomers(ALICE, U, LIMITED_TO_A)).isTrue();
    }

    @Test
    @DisplayName("Given only the notification about B is unread, when a person limited to A asks for unread ones, then there is none; with every customer there is one")
    void limitedToA_onlyBUnread_nothingUnread() {
        mongoTemplate.findAll(NotificationReadState.class).stream()
                .filter(row -> !"about-b".equals(row.getTitle()))
                .forEach(row -> readStateRepository.markAsRead(ALICE, U, row.getNotificationId(),
                        List.of(ReadStatus.UNREAD)));

        assertThat(readStateRepository.existsUnreadForCustomers(ALICE, U, LIMITED_TO_A)).isFalse();
        assertThat(readStateRepository.unreadCountsByCategoryForCustomers(ALICE, U, LIMITED_TO_A)).isEmpty();
        assertThat(readStateRepository.existsByRecipientIdAndRecipientTypeAndStatus(ALICE, U, ReadStatus.UNREAD))
                .isTrue();
    }

    @Test
    @DisplayName("Given the same notifications, when read without customers, as for a person with every customer, then all four are listed and counted, as today")
    void everyCustomer_readsEveryRow() {
        assertThat(titles(NotificationReadStateFilter.NONE))
                .containsExactlyInAnyOrder("about-a", "about-b", "about-a-and-b", "about-nobody");
        assertThat(notificationRepository.countForRecipient(ALICE, U, NotificationReadStateFilter.NONE)).isEqualTo(4);
        assertThat(counts(readStateRepository.unreadCountsByCategory(ALICE, U, NotificationFixtures.TENANT_ID)))
                .isEqualTo(Map.of(NotificationCategory.TICKETS, 1L, NotificationCategory.DEVICES, 2L,
                        NotificationCategory.BILLING, 1L));
    }

    private void send(String title, NotificationCategory category, List<String> customers) {
        Notification notification = notificationRepository.save(NotificationFixtures.basic(title));
        mongoTemplate.save(NotificationReadState.builder()
                .tenantId(NotificationFixtures.TENANT_ID)
                .recipientId(ALICE)
                .recipientType(U)
                .notificationId(notification.getId())
                .status(ReadStatus.UNREAD)
                .category(category)
                .title(title)
                .organizationIds(customers)
                .build());
    }

    private List<String> titles(NotificationReadStateFilter filter) {
        return notificationRepository.findPageForRecipient(ALICE, U, filter, null, false, Sort.Direction.DESC, 10)
                .items().stream()
                .map(NotificationWithStatus::notification)
                .map(Notification::getTitle)
                .toList();
    }

    private static Map<NotificationCategory, Long> counts(List<CategoryCount> rows) {
        return rows.stream().collect(Collectors.toMap(CategoryCount::category, CategoryCount::count));
    }
}
