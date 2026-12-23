package com.openframe.stream.handler.software.mirror;

import com.openframe.data.document.fleet.software.FleetHostSoftwareEntry;
import com.openframe.data.document.fleet.software.FleetHostSoftwareWindowsDetails;
import com.openframe.data.document.fleet.software.FleetSoftwareCve;
import com.openframe.data.document.fleet.software.FleetSoftwareTitle;
import com.openframe.data.document.fleet.software.FleetSoftwareVersion;
import com.openframe.data.repository.fleet.software.FleetSoftwareMirrorRepository;
import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class FleetSoftwareMirrorWriterTest {

    private static final String HOST_SOFTWARE_ROW = "{\"host_id\":7,\"software_id\":9}";
    private static final FleetHostSoftwareEntry HOST_SOFTWARE = new FleetHostSoftwareEntry("7:9", 7L, 9L);

    private final ObjectMapper mapper = new JsonMapper();

    @Mock private FleetSoftwareMirrorRepository repository;
    @InjectMocks private FleetSoftwareMirrorWriter writer;

    @ParameterizedTest
    @ValueSource(strings = {"c", "u", "r"})
    void write_insertUpdateOrSnapshotRead_savesTheRowByItsKey(String operation) {
        writer.write(List.of(event("host_software", operation, null, HOST_SOFTWARE_ROW)));

        verifyWritten(FleetHostSoftwareEntry.class, Map.of("7:9", HOST_SOFTWARE), Set.of());
    }

    @Test
    void write_delete_removesTheRowOfTheBeforeImage() {
        writer.write(List.of(event("host_software", "d", HOST_SOFTWARE_ROW, null)));

        verifyWritten(FleetHostSoftwareEntry.class, Map.of(), Set.of("7:9"));
    }

    @Test
    void write_windowsDetails_mapsTheColumns() {
        writer.write(List.of(event("host_software_windows_details", "c", null, """
                {"host_id":7,"software_id":9,"arp_key":"{A-1}","package_family_name":"","system_component":1,
                 "installer_type":"msi","install_scope":"machine","install_arch":"x64","winget_id":null}""")));

        verifyWritten(FleetHostSoftwareWindowsDetails.class, Map.of("7:9", FleetHostSoftwareWindowsDetails.builder()
                .id("7:9").hostId(7L).softwareId(9L).arpKey("{A-1}").systemComponent(true).installerType("msi")
                .installScope("machine").installArch("x64").build()), Set.of());
    }

    @Test
    void write_software_mapsTheColumns() {
        writer.write(List.of(event("software", "c", null, """
                {"id":9,"title_id":3,"name":"Zoom","version":"6.1","source":"programs","vendor":"Zoom Inc","release":"",
                 "arch":"x86_64","bundle_identifier":"","extension_id":"","extension_for":"","application_id":null,
                 "upgrade_code":"{U-1}"}""")));

        verifyWritten(FleetSoftwareVersion.class, Map.of(9L, FleetSoftwareVersion.builder()
                .id(9L).titleId(3L).name("Zoom").version("6.1").source("programs").vendor("Zoom Inc").arch("x86_64")
                .upgradeCode("{U-1}").build()), Set.of());
    }

    @Test
    void write_softwareTitle_mapsTheColumns() {
        writer.write(List.of(event("software_titles", "c", null, """
                {"id":3,"name":"Zoom","source":"apps","extension_for":"","bundle_identifier":"us.zoom.xos",
                 "is_kernel":0,"application_id":null,"upgrade_code":null}""")));

        verifyWritten(FleetSoftwareTitle.class, Map.of(3L, FleetSoftwareTitle.builder()
                .id(3L).name("Zoom").source("apps").bundleIdentifier("us.zoom.xos").kernel(false).build()), Set.of());
    }

    @Test
    void write_softwareCve_mapsTheColumns() {
        writer.write(List.of(event("software_cve", "c", null, """
                {"id":5,"cve":"CVE-2026-1","source":2,"software_id":9,"resolved_in_version":"6.2"}""")));

        verifyWritten(FleetSoftwareCve.class,
                Map.of(5L, new FleetSoftwareCve(5L, 9L, "CVE-2026-1", 2, "6.2")), Set.of());
    }

    @Test
    void write_rowDeletedAndInsertedAgain_keepsTheRow() {
        writer.write(List.of(
                event("host_software", "d", HOST_SOFTWARE_ROW, null),
                event("host_software", "c", null, HOST_SOFTWARE_ROW)));

        verifyWritten(FleetHostSoftwareEntry.class, Map.of("7:9", HOST_SOFTWARE), Set.of());
    }

    @Test
    void write_rowInsertedAndDeleted_deletesTheRow() {
        writer.write(List.of(
                event("host_software", "c", null, HOST_SOFTWARE_ROW),
                event("host_software", "d", HOST_SOFTWARE_ROW, null)));

        verifyWritten(FleetHostSoftwareEntry.class, Map.of(), Set.of("7:9"));
    }

    @Test
    void write_rowUpdatedTwice_savesTheLastState() {
        writer.write(List.of(
                event("software_titles", "u", null, "{\"id\":3,\"name\":\"Old\"}"),
                event("software_titles", "u", null, "{\"id\":3,\"name\":\"New\"}")));

        verifyWritten(FleetSoftwareTitle.class,
                Map.of(3L, FleetSoftwareTitle.builder().id(3L).name("New").build()), Set.of());
    }

    @Test
    void write_softwareDeleted_removesItsWindowsDetailsAfterTheBatchIsStored() {
        writer.write(List.of(
                event("software", "d", "{\"id\":9}", null),
                event("host_software_windows_details", "c", null, HOST_SOFTWARE_ROW)));

        InOrder order = inOrder(repository);
        order.verify(repository).write(eq(FleetHostSoftwareWindowsDetails.class), any(), any());
        order.verify(repository).deleteWindowsDetailsOf(List.of(9L));
    }

    @Test
    void write_noSoftwareDeleted_leavesTheWindowsDetails() {
        writer.write(List.of(event("software_titles", "d", "{\"id\":9}", null)));

        verify(repository, never()).deleteWindowsDetailsOf(any());
    }

    @Test
    void write_unreadableEvents_areSkippedAndTheRestIsStored() {
        writer.write(Arrays.asList(
                null,
                new CommonDebeziumMessage(),
                event("hosts", "c", null, "{\"id\":1}"),
                event("host_software", "c", null, "{\"host_id\":7}"),
                event("host_software", "c", null, null),
                event("host_software", "t", null, null),
                event("host_software", "c", null, HOST_SOFTWARE_ROW)));

        verifyWritten(FleetHostSoftwareEntry.class, Map.of("7:9", HOST_SOFTWARE), Set.of());
    }

    @Test
    void write_mongoFails_throwsForKafkaToRedeliver() {
        var failure = new DataAccessResourceFailureException("Mongo unavailable");
        doThrow(failure).when(repository).write(any(), any(), any());

        assertThatThrownBy(() -> writer.write(List.of(event("host_software", "c", null, HOST_SOFTWARE_ROW))))
                .isSameAs(failure);
    }

    private <T> void verifyWritten(Class<T> type, Map<?, T> saved, Set<?> deleted) {
        verify(repository).write(type, saved, deleted);
    }

    private CommonDebeziumMessage event(String table, String operation, String before, String after) {
        return mapper.readValue("""
                {"payload":{"op":"%s","source":{"table":"%s","file":"mysql-bin.000012","pos":376},
                 "before":%s,"after":%s}}""".formatted(operation, table, before, after), CommonDebeziumMessage.class);
    }
}
