package com.openframe.data.document.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AuditActionPersonTest {

    @ParameterizedTest
    @CsvSource({
            "person.create,                Contact added,                PERSON",
            "person.update,                Profile updated,              PERSON",
            "person.delete,                Contact removed,              PERSON",
            "person.account.move_to_users, Account moved to Users,       PERSON",
            "person.leave_out,             Account moved to Left out,    PERSON",
            "person.account.unlink,        Account unlinked,             PERSON",
            "person.duplicate.dismiss,     Possible duplicate dismissed, PERSON",
            "person.join,                  Profiles joined,              PERSON",
            "device.primary_user.set,      Primary user set,             PERSON",
            "device.primary_user.clear,    Primary user cleared,         PERSON",
            "device.spare.mark,            Device marked spare,          DEVICE",
            "device.shared.mark,           Device marked shared,         DEVICE"})
    void values_actionOnAPerson_hasTheAgreedLabelAndTarget(String name, String label, AuditTargetType targetType) {
        // setup
        AuditAction[] actions = AuditAction.values();

        // execution
        var named = Arrays.stream(actions).filter(action -> action.getName().equals(name)).toList();

        // verifications
        assertThat(named)
                .extracting(AuditAction::getLabel, AuditAction::getKind, AuditAction::getTargetType)
                .containsExactly(tuple(label, AuditKind.CHANGE, targetType));
    }

    @Test
    void labelOf_personTarget_readsPerson() {
        // setup
        String targetType = "PERSON";

        // execution
        String label = AuditTargetType.labelOf(targetType);

        // verifications
        assertThat(label).isEqualTo("Person");
    }
}
