package com.openframe.audit;

import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.Test;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

class AuditExpressionsTest {

    private static final Method ARCHIVE = ReflectionUtils.findMethod(TicketEndpoints.class, "archive", String.class);
    private static final Method CREATE = ReflectionUtils.findMethod(TicketEndpoints.class, "create", String.class);
    private static final Method ADD_TAG =
            ReflectionUtils.findMethod(TicketEndpoints.class, "addTag", String.class, String.class);
    private static final Method ARCHIVE_ALL = ReflectionUtils.findMethod(TicketEndpoints.class, "archiveAll", List.class);
    private static final Object[] TAG_ARGUMENTS = {"ticket-1", "tag-9"};
    private static final List<DetailExpression> TAG_DETAILS = List.of(new DetailExpression("tagId", "#tagId", false),
            new DetailExpression("ticketTitle", "#result?.ticket?.title", false));
    private static final TicketView TICKET = new TicketView("ticket-1", "Printer offline", "org-1");

    private final AuditExpressions expressions = new AuditExpressions(new RelayIdCodec());

    @Test
    void isFromResult_expressionOverArguments_isFalse() {
        assertThat(expressions.isFromResult("#input.ticketId")).isFalse();
    }

    @Test
    void isFromResult_expressionOverResult_isTrue() {
        assertThat(expressions.isFromResult("#result.ticket.id")).isTrue();
    }

    @Test
    void isFromResult_parameterNameStartingWithResult_isFalse() {
        assertThat(expressions.isFromResult("#resultId")).isFalse();
    }

    @Test
    void evaluate_parameterName_returnsThatArgument() {
        assertThat(expressions.evaluate("#tagId", ADD_TAG, TAG_ARGUMENTS, null)).isEqualTo("tag-9");
    }

    @Test
    void evaluate_expressionOverResult_returnsTheValueFromTheResult() {
        assertThat(expressions.evaluate("#result.ticket.id", CREATE, new Object[]{"Printer offline"},
                new TicketPayload(TICKET, true))).isEqualTo("ticket-1");
    }

    @Test
    void evaluate_expressionOverResultWithoutResult_returnsNull() {
        assertThat(expressions.evaluate("#result.ticket.id", CREATE, new Object[]{"Printer offline"}, null)).isNull();
    }

    @Test
    void evaluate_valueIsANumber_returnsItsText() {
        assertThat(expressions.evaluate("#result", CREATE, new Object[]{"Printer offline"}, 42)).isEqualTo("42");
    }

    @Test
    void evaluate_valueIsAWholeRecord_throws() {
        assertThatThrownBy(() -> expressions.evaluate("#result.ticket", CREATE, new Object[]{"Printer offline"},
                new TicketPayload(TICKET, true)))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void evaluate_valueIsABlankText_returnsNull() {
        assertThat(expressions.evaluate("#tagId", ADD_TAG, new Object[]{"ticket-1", " "}, null)).isNull();
    }

    @Test
    void evaluate_rawIdOfGlobalId_returnsTheRawId() {
        assertThat(expressions.evaluate("rawId(#id)", ARCHIVE, new Object[]{"VGlja2V0OnJhdy03"}, null))
                .isEqualTo("raw-7");
    }

    @Test
    void evaluate_rawIdOfPlainId_returnsTheIdUnchanged() {
        assertThat(expressions.evaluate("rawId(#id)", ARCHIVE, new Object[]{"671a9e03c2f4"}, null))
                .isEqualTo("671a9e03c2f4");
    }

    @Test
    void evaluate_singleDeviceOfOneId_returnsThatId() {
        assertThat(expressions.evaluate("singleDevice(#ids)", ARCHIVE_ALL, new Object[]{List.of("m-1")}, null))
                .isEqualTo("m-1");
    }

    @Test
    void evaluate_singleDeviceOfSeveralIds_returnsNull() {
        assertThat(expressions.evaluate("singleDevice(#ids)", ARCHIVE_ALL, new Object[]{List.of("m-1", "m-2")}, null))
                .isNull();
    }

    @Test
    void isConditionMet_conditionTrue_returnsTrue() {
        assertThat(expressions.isConditionMet("#result.changed", ADD_TAG, TAG_ARGUMENTS, new TicketPayload(TICKET, true)))
                .isTrue();
    }

    @Test
    void isConditionMet_conditionFalse_returnsFalse() {
        assertThat(expressions.isConditionMet("#result.changed", ADD_TAG, TAG_ARGUMENTS, new TicketPayload(TICKET, false)))
                .isFalse();
    }

    @Test
    void evaluate_noResultAndTheExpressionFallsBackToAnArgument_returnsTheArgument() {
        assertThat(expressions.evaluate("#result?.ticket?.id ?: #ticketId", ADD_TAG, TAG_ARGUMENTS, null))
                .isEqualTo("ticket-1");
    }

    @Test
    void isConditionMet_conditionNull_returnsFalse() {
        assertThat(expressions.isConditionMet("#result.changed", ADD_TAG, TAG_ARGUMENTS, new TicketPayload(TICKET, null)))
                .isFalse();
    }

    @Test
    void details_entriesOverArgumentsAndResult_mapsEachKeyToItsValue() {
        assertThat(expressions.details(TAG_DETAILS, ADD_TAG, TAG_ARGUMENTS, new TicketPayload(TICKET, true)))
                .containsExactly(entry("tagId", "tag-9"), entry("ticketTitle", "Printer offline"));
    }

    @Test
    void details_noResult_skipsEntriesReadingResult() {
        assertThat(expressions.details(TAG_DETAILS, ADD_TAG, TAG_ARGUMENTS, null))
                .containsOnly(entry("tagId", "tag-9"));
    }

    @Test
    void details_noResultAndAnEntryFallsBackToAnArgument_keepsIt() {
        // setup
        List<DetailExpression> fallingBack =
                List.of(new DetailExpression("ticketId", "#result?.ticket?.id ?: #ticketId", false));

        // execution
        Map<String, Object> details = expressions.details(fallingBack, ADD_TAG, TAG_ARGUMENTS, null);

        // verifications
        assertThat(details).containsOnly(entry("ticketId", "ticket-1"));
    }

    @Test
    void details_onlyWhenNoResultAndNoResult_keepsIt() {
        // setup
        List<DetailExpression> onlyWhenNoResult = List.of(new DetailExpression("tagId", "#tagId", true));

        // execution
        Map<String, Object> details = expressions.details(onlyWhenNoResult, ADD_TAG, TAG_ARGUMENTS, null);

        // verifications
        assertThat(details).containsOnly(entry("tagId", "tag-9"));
    }

    @Test
    void details_onlyWhenNoResultAndAResult_leavesItOut() {
        // setup
        List<DetailExpression> onlyWhenNoResult = List.of(new DetailExpression("tagId", "#tagId", true));

        // execution
        Map<String, Object> details = expressions.details(onlyWhenNoResult, ADD_TAG, TAG_ARGUMENTS,
                new TicketPayload(TICKET, true));

        // verifications
        assertThat(details).isEmpty();
    }

    @Test
    void details_rawIdOfAListOfIds_mapsEachId() {
        // setup
        List<DetailExpression> rawIds = List.of(new DetailExpression("ticketIds", "rawId(#ids)", false),
                new DetailExpression("projected", "#ids.![#root.rawId(#this)]", false));
        Object[] ids = {List.of("VGlja2V0OnJhdy03", "671a9e03c2f4")};

        // execution
        Map<String, Object> details = expressions.details(rawIds, ARCHIVE_ALL, ids, null);

        // verifications
        assertThat(details).containsExactly(
                entry("ticketIds", List.of("raw-7", "671a9e03c2f4")),
                entry("projected", List.of("raw-7", "671a9e03c2f4")));
    }

    @Test
    void details_oneExpressionFails_keepsTheOtherDetails() {
        // setup
        List<DetailExpression> failingFirst = List.of(
                new DetailExpression("ticketTitle", "#result.ticket.title", false),
                new DetailExpression("tagId", "#tagId", false));
        TicketPayload withoutTicket = new TicketPayload(null, false);

        // execution
        Map<String, Object> details = expressions.details(failingFirst, ADD_TAG, TAG_ARGUMENTS, withoutTicket);

        // verifications
        assertThat(details).containsOnly(entry("tagId", "tag-9"));
    }

    record TicketView(String id, String title, String organizationId) {
    }

    record TicketPayload(TicketView ticket, Boolean changed) {
    }

    static class TicketEndpoints {

        String archive(String id) {
            return id;
        }

        TicketPayload create(String title) {
            return null;
        }

        TicketPayload addTag(String ticketId, String tagId) {
            return null;
        }

        void archiveAll(List<String> ids) {
        }
    }
}
