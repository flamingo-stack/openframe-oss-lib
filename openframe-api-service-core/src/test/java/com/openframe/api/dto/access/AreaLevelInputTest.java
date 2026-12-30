package com.openframe.api.dto.access;

import com.openframe.core.exception.ValidationException;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A role edit's levels: a client's mistake is a validation error, never an internal one. */
class AreaLevelInputTest {

    @Test
    void toLevels_completeDistinctEntries_levelsOfTheRole() {
        // execution
        AccessLevels levels = AreaLevelInput.toLevels(List.of(
                new AreaLevelInput(Area.DEVICES, Level.MANAGE), new AreaLevelInput(Area.TICKETS, Level.VIEW)));

        // verifications
        assertThat(levels.level(Area.DEVICES)).isEqualTo(Level.MANAGE);
        assertThat(levels.level(Area.TICKETS)).isEqualTo(Level.VIEW);
    }

    @Test
    void toLevels_entryWithoutLevel_validationError() {
        // execution & verifications
        assertThatThrownBy(() -> AreaLevelInput.toLevels(List.of(new AreaLevelInput(Area.DEVICES, null))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("needs an area and a level");
    }

    @Test
    void toLevels_areaListedTwice_validationError() {
        // execution & verifications
        assertThatThrownBy(() -> AreaLevelInput.toLevels(List.of(
                new AreaLevelInput(Area.DEVICES, Level.VIEW), new AreaLevelInput(Area.DEVICES, Level.MANAGE))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("listed twice");
    }

    @Test
    void toLevels_levelTheAreaDoesNotHave_validationError() {
        // execution & verifications
        assertThatThrownBy(() -> AreaLevelInput.toLevels(List.of(
                new AreaLevelInput(Area.UNATTENDED_ACCESS, Level.VIEW))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("UNATTENDED_ACCESS has no VIEW level");
    }

    @Test
    void toLevels_auditLogNoneOrView_accepted() {
        // execution
        AccessLevels view = AreaLevelInput.toLevels(List.of(new AreaLevelInput(Area.AUDIT_LOG, Level.VIEW)));
        AccessLevels none = AreaLevelInput.toLevels(List.of(new AreaLevelInput(Area.AUDIT_LOG, Level.NONE)));

        // verifications
        assertThat(view.level(Area.AUDIT_LOG)).isEqualTo(Level.VIEW);
        assertThat(none.level(Area.AUDIT_LOG)).isEqualTo(Level.NONE);
        assertThat(AreaLevelInput.toLevels(List.of()).level(Area.AUDIT_LOG)).isEqualTo(Level.NONE);
    }

    @Test
    void toLevels_auditLogManage_validationError() {
        // execution & verifications
        assertThatThrownBy(() -> AreaLevelInput.toLevels(List.of(new AreaLevelInput(Area.AUDIT_LOG, Level.MANAGE))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("AUDIT_LOG has no MANAGE level");
    }
}
