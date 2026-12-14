package com.openframe.api.service.mdm;

import com.openframe.core.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WindowsProfilePayloadValidatorTest {

    private static final String CAMERA = "./Device/Vendor/MSFT/Policy/Config/Camera/AllowCamera";
    private static final String USB = "./Device/Vendor/MSFT/Policy/Config/Storage/RemovableDiskDenyWriteAccess";
    private final WindowsProfilePayloadValidator validator = new WindowsProfilePayloadValidator();

    @Test
    void extractsSettingsInFileOrder() {
        String fragment = command("Replace", CAMERA) + command("Add", USB);

        validator.validate(fragment);
        assertThat(WindowsProfilePayloadValidator.readLocUris(fragment)).containsExactly(CAMERA, USB);
    }

    @Test
    void rejectsCommandsOtherThanAddOrReplace() {
        assertThatThrownBy(() -> validator.validate(command("Exec", CAMERA)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Add");
    }

    @Test
    void rejectsBitLockerEvenWhenCaseDiffers() {
        String fragment = command("Replace", "./Device/Vendor/MSFT/bitlocker/RequireDeviceEncryption");

        assertThatThrownBy(() -> validator.validate(fragment))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("BitLocker");
    }

    @Test
    void rejectsLocUriOutsideItsTargetBeforeFleet() {
        String fragment = command("Replace", CAMERA).replace("</Target>", "</Target><LocURI/>");

        assertThatThrownBy(() -> validator.validate(fragment))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("LocURI");
    }

    @Test
    void rejectsLocUriSplitByCommentBeforeFleet() {
        String fragment = command("Replace", CAMERA.replace("./Device", "./Device<!--comment-->"));

        assertThatThrownBy(() -> validator.validate(fragment))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("LocURI");
    }

    @Test
    void rejectsNestedSyncMlCommandsBeforeFleet() {
        String fragment = command("Replace", CAMERA).replaceFirst("<Item>", "<Replace/><Item>");

        assertThatThrownBy(() -> validator.validate(fragment))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("top-level");
    }

    @Test
    void rejectsAnItemWithNoData() {
        String fragment = "<Replace><Item><Target><LocURI>" + CAMERA + "</LocURI></Target></Item></Replace>";

        assertThatThrownBy(() -> validator.validate(fragment))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Data");
    }

    @Test
    void rejectsUnsupportedTargetPathsBeforeFleet() {
        assertThatThrownBy(() -> validator.validate(command("Replace", "./Device/../Settings")))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("parent paths");
        assertThatThrownBy(() -> validator.validate(command("Add", "./Device/Vendor/MSFT/Policy/Config/Update/AllowAutoUpdate")))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Windows Update");
    }

    @Test
    void rejectsDocumentTypesAndExternalEntities() {
        String fragment = "<!DOCTYPE Replace [<!ENTITY outside SYSTEM 'file:///path-not-used'>]>" + command("Replace", CAMERA);

        assertThatThrownBy(() -> validator.validate(fragment))
                .isInstanceOf(BadRequestException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<?xml version=\"1.0\"?>", "<?openframe test?>"})
    void rejectsProcessingInstructionsBeforeFleet(String prefix) {
        String fragment = prefix + command("Replace", CAMERA);

        assertThatThrownBy(() -> validator.validate(fragment))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("processing instructions");
    }

    @Test
    void rejectsProcessingInstructionsInsideDataBeforeFleet() {
        String fragment = command("Replace", CAMERA).replace("<Data>0</Data>", "<Data><?openframe test?>0</Data>");

        assertThatThrownBy(() -> validator.validate(fragment))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("processing instructions");
    }

    private static String command(String operation, String location) {
        return """
                <%s><Item><Target><LocURI>%s</LocURI></Target><Data>0</Data></Item></%s>
                """.formatted(operation, location, operation);
    }
}
