package com.openframe.stream.handler.software;

import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.model.HostSoftwareResponse;
import com.openframe.sdk.fleetmdm.model.HostSoftwareTitle;
import com.openframe.stream.service.FleetBaseUrlResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetHostSoftwareCacheTest {

    @Mock private IntegratedToolRepository integratedToolRepository;
    @Mock private FleetBaseUrlResolver fleetBaseUrlResolver;
    @Mock private FleetMdmClient client;

    private static final long HOST = 4644L;

    // the Fleet base URL must come from the per-tenant resolver on the shared plane, never from the tool's own
    // apiUrl (the tenant cluster's fleet-service address, which does not resolve there) — regression guard for the
    // shared-plane UnresolvedAddressException incident.
    @Test
    @DisplayName("shared plane: the per-tenant resolver supplies the Fleet base URL")
    void sharedPlane_usesResolver() {
        FleetHostSoftwareCache cache = new FleetHostSoftwareCache(integratedToolRepository, fleetBaseUrlResolver);
        ReflectionTestUtils.setField(cache, "baseUrl", "http://static-fallback:8080");
        when(fleetBaseUrlResolver.resolveBaseUrl("t-1")).thenReturn("https://fleet.tenant-1.example:443");

        assertThat(cache.baseUrlFor("t-1")).isEqualTo("https://fleet.tenant-1.example:443");
    }

    @Test
    @DisplayName("shared plane with no per-tenant URL: falls back to the static base url")
    void sharedPlane_blankResolution_fallsBackToStatic() {
        FleetHostSoftwareCache cache = new FleetHostSoftwareCache(integratedToolRepository, fleetBaseUrlResolver);
        ReflectionTestUtils.setField(cache, "baseUrl", "http://static-fallback:8080");
        when(fleetBaseUrlResolver.resolveBaseUrl("t-1")).thenReturn("");

        assertThat(cache.baseUrlFor("t-1")).isEqualTo("http://static-fallback:8080");
    }

    @Test
    @DisplayName("tenant cluster: no resolver bean, so the static fleet.mdm.base-url is used")
    void tenantCluster_noResolver_usesStatic() {
        FleetHostSoftwareCache cache = new FleetHostSoftwareCache(integratedToolRepository, null);
        ReflectionTestUtils.setField(cache, "baseUrl", "http://fleet-service.platform.svc.cluster.local:8080");

        assertThat(cache.baseUrlFor("t-1")).isEqualTo("http://fleet-service.platform.svc.cluster.local:8080");
    }

    @Test
    void hostSoftware_everyTitleOnOnePage_isACompleteAnswerReadOnce() {
        when(client.listHostSoftware(HOST, 0, 100)).thenReturn(page(true, title(1L), title(2L)));
        when(client.listHostSoftware(HOST, 1, 100)).thenReturn(page(false, title(3L)));

        FleetHostSoftware software = readerFor("t-1").hostSoftware("t-1", HOST, "c1");

        assertThat(software.complete()).isTrue();
        assertThat(ids(software)).containsExactly(1L, 2L, 3L);
        verify(client, times(1)).listHostSoftware(HOST, 0, 100);
    }

    @Test
    void hostSoftware_titleListedOnTwoPages_readsAgainAndReturnsTheSecondAnswer() {
        when(client.listHostSoftware(HOST, 0, 100))
                .thenReturn(page(true, title(1L), title(2L)))
                .thenReturn(page(true, title(1L), title(2L)));
        when(client.listHostSoftware(HOST, 1, 100))
                .thenReturn(page(false, title(2L)))
                .thenReturn(page(false, title(3L)));

        FleetHostSoftware software = readerFor("t-1").hostSoftware("t-1", HOST, "c1");

        assertThat(software.complete()).isTrue();
        assertThat(ids(software)).containsExactly(1L, 2L, 3L);
    }

    @Test
    void hostSoftware_titleListedOnTwoPagesTwice_isAnIncompleteAnswerWithEachTitleOnce() {
        when(client.listHostSoftware(HOST, 0, 100)).thenReturn(page(true, title(1L), title(2L)));
        when(client.listHostSoftware(HOST, 1, 100)).thenReturn(page(false, title(2L)));

        FleetHostSoftware software = readerFor("t-1").hostSoftware("t-1", HOST, "c1");

        assertThat(software.complete()).isFalse();
        assertThat(ids(software)).containsExactly(1L, 2L);
        verify(client, times(2)).listHostSoftware(HOST, 0, 100);
    }

    @Test
    void hostSoftware_titleWithoutId_isLeftOut() {
        when(client.listHostSoftware(HOST, 0, 100)).thenReturn(page(false, title(null), title(1L)));

        FleetHostSoftware software = readerFor("t-1").hostSoftware("t-1", HOST, "c1");

        assertThat(software.complete()).isTrue();
        assertThat(ids(software)).containsExactly(1L);
    }

    @Test
    void hostSoftware_hostGoneBeforeTheFirstPage_isACompleteEmptyAnswer() {
        when(client.listHostSoftware(HOST, 0, 100)).thenReturn(null);

        FleetHostSoftware software = readerFor("t-1").hostSoftware("t-1", HOST, "c1");

        assertThat(software.complete()).isTrue();
        assertThat(software.titles()).isEmpty();
    }

    @Test
    void hostSoftware_hostGoneAfterTheFirstPage_isAnIncompleteAnswer() {
        when(client.listHostSoftware(HOST, 0, 100)).thenReturn(page(true, title(1L)));
        when(client.listHostSoftware(HOST, 1, 100)).thenReturn(null);

        FleetHostSoftware software = readerFor("t-1").hostSoftware("t-1", HOST, "c1");

        assertThat(software.complete()).isFalse();
        assertThat(ids(software)).containsExactly(1L);
    }

    private FleetHostSoftwareCache readerFor(String tenantId) {
        FleetHostSoftwareCache reader = spy(new FleetHostSoftwareCache(integratedToolRepository, fleetBaseUrlResolver));
        doReturn(client).when(reader).clientFor(tenantId);
        return reader;
    }

    private static HostSoftwareResponse page(boolean hasNext, HostSoftwareTitle... titles) {
        HostSoftwareResponse.Meta meta = new HostSoftwareResponse.Meta();
        meta.setHasNextResults(hasNext);
        HostSoftwareResponse response = new HostSoftwareResponse();
        response.setSoftware(List.of(titles));
        response.setMeta(meta);
        return response;
    }

    private static HostSoftwareTitle title(Long id) {
        HostSoftwareTitle title = new HostSoftwareTitle();
        title.setId(id);
        title.setName("App " + id);
        return title;
    }

    private static List<Long> ids(FleetHostSoftware software) {
        return software.titles().stream().map(HostSoftwareTitle::getId).toList();
    }
}
