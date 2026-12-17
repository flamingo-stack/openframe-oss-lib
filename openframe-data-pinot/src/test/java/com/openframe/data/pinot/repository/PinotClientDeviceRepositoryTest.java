package com.openframe.data.pinot.repository;

import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.pinot.repository.exception.PinotQueryException;
import org.apache.pinot.client.Connection;
import org.apache.pinot.client.ResultSet;
import org.apache.pinot.client.ResultSetGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PinotClientDeviceRepositoryTest {

    private static final String TENANT_ID = "uuid-aaa";

    @Mock
    private Connection pinotConnection;

    @Mock
    private ResultSetGroup resultSetGroup;

    @Mock
    private ResultSet resultSet;

    @Captor
    private ArgumentCaptor<String> queryCaptor;

    private PinotClientDeviceRepository repository;

    @BeforeEach
    void setUp() throws Exception {
        repository = new PinotClientDeviceRepository(pinotConnection, new ClientVersionThreshold("1.6.0"));
        setField(repository, "devicesTable", "devices");
    }

    @Nested
    @DisplayName("tenantId validation & propagation")
    class TenantIdValidation {

        @Test
        @DisplayName("getStatusFilterOptions throws when tenantId is null")
        void throwsOnNullTenant() {
            assertThrows(PinotQueryException.class, () ->
                    repository.getStatusFilterOptions(null, List.of(), List.of(), null, List.of(), List.of(),
                            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));
        }

        @Test
        @DisplayName("getFilteredDeviceCount throws when tenantId is blank")
        void countThrowsOnBlankTenant() {
            assertThrows(PinotQueryException.class, () ->
                    repository.getFilteredDeviceCount("  ", List.of(), List.of(), null, List.of(), List.of(),
                            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));
        }

        @Test
        @DisplayName("all facet queries include tenantId filter")
        void allFacetQueriesIncludeTenant() {
            whenQueryReturnsEmptyRows();

            repository.getStatusFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getDeviceTypeFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getOsTypeFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getOrganizationFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getTagKeyFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getDirectorySourceFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getUserLinkFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getMdmStatusFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            repository.getDiskEncryptionStateFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(pinotConnection, org.mockito.Mockito.times(10)).execute(captor.capture());
            for (String query : captor.getAllValues()) {
                assertTrue(query.contains("tenantId = 'uuid-aaa'"),
                        "Query missing tenantId: " + query);
            }
        }
    }

    @Nested
    @DisplayName("facet query structure")
    class FacetQueryStructure {

        @Test
        @DisplayName("getStatusFilterOptions groups by status and orders by count desc")
        void statusFacetStructure() {
            whenQueryReturnsEmptyRows();
            repository.getStatusFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("SELECT status, COUNT(*) as count"), "was: " + query);
            assertTrue(query.contains("GROUP BY status"), "was: " + query);
            assertTrue(query.contains("ORDER BY count DESC"), "was: " + query);
        }

        @Test
        @DisplayName("getOrganizationFilterOptions groups by organizationId")
        void organizationFacetStructure() {
            whenQueryReturnsEmptyRows();
            repository.getOrganizationFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("SELECT organizationId, COUNT(*) as count"));
            assertTrue(query.contains("GROUP BY organizationId"));
        }

        @Test
        @DisplayName("all facet queries exclude DELETED devices")
        void excludesDeletedDevices() {
            whenQueryReturnsEmptyRows();
            repository.getStatusFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("status != 'DELETED'"), "was: " + query);
        }
    }

    @Nested
    @DisplayName("faceted filtering (excludeField behavior)")
    class ExcludeFieldBehavior {

        @Test
        @DisplayName("status facet does NOT filter by status from user selection")
        void statusFacetSkipsStatusFilter() {
            whenQueryReturnsEmptyRows();
            repository.getStatusFilterOptions(TENANT_ID, List.of("ACTIVE"), List.of(),
                    null,
                    List.of("LAPTOP"), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            // deviceType filter should be applied
            assertTrue(query.contains("deviceType = 'LAPTOP'"), "deviceType missing: " + query);
            // status filter should NOT be applied (but the DELETED exclusion still is)
            assertTrue(query.contains("status != 'DELETED'"));
            assertTrue(!query.contains("status = 'ACTIVE'"), "status = ACTIVE should be excluded: " + query);
        }

        @Test
        @DisplayName("deviceType facet does NOT filter by deviceType from user selection")
        void deviceTypeFacetSkipsDeviceTypeFilter() {
            whenQueryReturnsEmptyRows();
            repository.getDeviceTypeFilterOptions(TENANT_ID, List.of(), List.of(),
                    null,
                    List.of("LAPTOP"), List.of("WINDOWS"), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            // osType filter applied
            assertTrue(query.contains("osType = 'WINDOWS'"), "osType missing: " + query);
            // deviceType filter NOT applied
            assertTrue(!query.contains("deviceType = 'LAPTOP'"),
                    "deviceType should be excluded: " + query);
        }

        @Test
        @DisplayName("explicitly selecting DELETED lifts the base guard so DELETED rows are counted")
        void statusFilterWithDeletedLiftsBaseGuard() {
            whenQueryReturnsEmptyRows();
            repository.getDeviceTypeFilterOptions(TENANT_ID, List.of("ACTIVE", "DELETED"), List.of(),
                    null,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            // The user's selection is applied verbatim (no status is silently dropped)...
            assertTrue(query.contains("status = 'ACTIVE'"), "was: " + query);
            assertTrue(query.contains("status = 'DELETED'"), "was: " + query);
            // ...and explicitly requesting DELETED opts into counting those rows.
            assertTrue(!query.contains("status != 'DELETED'"), "base guard should be lifted: " + query);
        }

        @Test
        @DisplayName("selecting only DELETED counts exactly the DELETED devices")
        void statusFilterDeletedOnly() {
            whenQueryReturnsEmptyRows();
            repository.getDeviceTypeFilterOptions(TENANT_ID, List.of("DELETED"), List.of(),
                    null,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(!query.contains("status != 'DELETED'"), "base guard should be lifted: " + query);
            assertTrue(query.contains("status = 'DELETED'"), "was: " + query);
        }
    }

    @Nested
    @DisplayName("connectivity filter and facet")
    class Connectivity {

        @Test
        @DisplayName("getConnectivityFilterOptions groups by connectivity and keeps the DELETED guard")
        void connectivityFacetStructure() {
            whenQueryReturnsEmptyRows();
            repository.getConnectivityFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("SELECT connectivity, COUNT(*) as count"), "was: " + query);
            assertTrue(query.contains("GROUP BY connectivity"), "was: " + query);
            assertTrue(query.contains("status != 'DELETED'"), "was: " + query);
        }

        @Test
        @DisplayName("connectivity facet does NOT filter by connectivity from user selection but keeps status")
        void connectivityFacetSkipsConnectivityFilter() {
            whenQueryReturnsEmptyRows();
            repository.getConnectivityFilterOptions(TENANT_ID, List.of("ACTIVE"), List.of("ONLINE"),
                    null,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("status = 'ACTIVE'"), "status missing: " + query);
            assertTrue(!query.contains("connectivity = 'ONLINE'"), "connectivity should be excluded: " + query);
        }

        @Test
        @DisplayName("other facets and the count apply the connectivity selection as an OR over the values")
        void connectivityFilterAppliedElsewhere() {
            whenQueryReturnsEmptyRows();
            repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of("ONLINE", "OFFLINE"),
                    null,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("(connectivity = 'ONLINE' OR connectivity = 'OFFLINE')"), "was: " + query);
        }

        @Test
        @DisplayName("the active (organization) facet applies the connectivity selection too")
        void connectivityFilterAppliedOnActiveFacet() {
            whenQueryReturnsEmptyRows();
            repository.getOrganizationFilterOptions(TENANT_ID, List.of(), List.of("ONLINE"),
                    null,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("connectivity = 'ONLINE'"), "was: " + query);
            assertTrue(query.contains("status IN ('MANAGED', 'ONLINE', 'OFFLINE')"), "was: " + query);
        }

        @Test
        @DisplayName("connectivity facet drops the \"null\" group of rows published before the column existed")
        void connectivityFacetDropsPinotNullGroup() {
            when(pinotConnection.execute(anyString())).thenReturn(resultSetGroup);
            when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
            when(resultSet.getRowCount()).thenReturn(2);
            when(resultSet.getString(0, 0)).thenReturn("null");
            when(resultSet.getString(1, 0)).thenReturn("OFFLINE");
            when(resultSet.getLong(1, 1)).thenReturn(2L);

            Map<String, Integer> result = repository.getConnectivityFilterOptions(TENANT_ID, List.of(), List.of(),
                    null,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            assertEquals(Map.of("OFFLINE", 2), result);
        }

        @Test
        @DisplayName("a null connectivity list adds no connectivity condition")
        void nullConnectivityIgnored() {
            whenQueryReturnsEmptyRows();
            repository.getFilteredDeviceCount(TENANT_ID, List.of(), null,
                    null,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(!query.contains("connectivity"), "was: " + query);
        }
    }

    @Nested
    @DisplayName("clientOutdated filter and facet")
    class ClientOutdated {

        private static final String OUTDATED = "(agentVersionKey >= 0 AND agentVersionKey < 1000006000000)";
        private static final String NOT_OUTDATED =
                "(agentVersionKey < 0 OR agentVersionKey >= 1000006000000 OR agentVersionKey IS NULL)";

        @Test
        void getFilteredDeviceCount_clientOutdatedTrue_keysBelowThresholdOnly() {
            // setup
            whenQueryReturnsEmptyRows();

            // execution
            repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of(), Boolean.TRUE, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            // verifications
            String query = captureQuery();
            assertTrue(query.contains(OUTDATED), "was: " + query);
            assertFalse(query.contains(NOT_OUTDATED), "was: " + query);
        }

        @Test
        void getFilteredDeviceCount_clientOutdatedFalse_supportedAndUnknownKeys() {
            // setup
            whenQueryReturnsEmptyRows();

            // execution
            repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of(), Boolean.FALSE, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            // verifications
            String query = captureQuery();
            assertTrue(query.contains(NOT_OUTDATED), "was: " + query);
            assertFalse(query.contains(OUTDATED), "was: " + query);
        }

        @Test
        void getFilteredDeviceCount_clientOutdatedNull_noVersionCondition() {
            // setup
            whenQueryReturnsEmptyRows();

            // execution
            repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            // verifications
            String query = captureQuery();
            assertFalse(query.contains("agentVersionKey"), "was: " + query);
        }

        @Test
        void getStatusFilterOptions_clientOutdatedTrue_otherFacetsApplyIt() {
            // setup
            whenQueryReturnsEmptyRows();

            // execution
            repository.getStatusFilterOptions(TENANT_ID, List.of(), List.of(), Boolean.TRUE, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            // verifications
            String query = captureQuery();
            assertTrue(query.contains(OUTDATED), "was: " + query);
            assertTrue(query.contains("GROUP BY status"), "was: " + query);
        }

        @Test
        void getOrganizationFilterOptions_clientOutdatedTrue_activeFacetAppliesIt() {
            // setup
            whenQueryReturnsEmptyRows();

            // execution
            repository.getOrganizationFilterOptions(TENANT_ID, List.of(), List.of(), Boolean.TRUE, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            // verifications
            String query = captureQuery();
            assertTrue(query.contains(OUTDATED), "was: " + query);
            assertTrue(query.contains("status IN ('MANAGED', 'ONLINE', 'OFFLINE')"), "was: " + query);
        }

        @Test
        void getClientOutdatedFilterOptions_otherFilters_countsBothSidesUnderThem() {
            // setup
            when(pinotConnection.execute(anyString())).thenReturn(resultSetGroup);
            when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
            when(resultSet.getRowCount()).thenReturn(1);
            when(resultSet.getLong(0, 0)).thenReturn(4L, 11L);

            // execution
            Map<String, Integer> result = repository.getClientOutdatedFilterOptions(TENANT_ID, List.of(),
                    List.of("ONLINE"), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            // verifications
            assertEquals(List.of(Map.entry("true", 4), Map.entry("false", 11)), List.copyOf(result.entrySet()));
            verify(pinotConnection, times(2)).execute(queryCaptor.capture());
            List<String> queries = queryCaptor.getAllValues();
            assertTrue(queries.stream().allMatch(query -> query.startsWith("SELECT COUNT(*)")
                    && query.contains("connectivity = 'ONLINE'")
                    && query.contains("status != 'DELETED'")
                    && query.contains("tenantId = '" + TENANT_ID + "'")), "was: " + queries);
            String outdatedQuery = queries.getFirst();
            String notOutdatedQuery = queries.getLast();
            assertTrue(outdatedQuery.contains(OUTDATED) && !outdatedQuery.contains(NOT_OUTDATED), "was: " + outdatedQuery);
            assertTrue(notOutdatedQuery.contains(NOT_OUTDATED) && !notOutdatedQuery.contains(OUTDATED), "was: " + notOutdatedQuery);
        }

        @Test
        void getClientOutdatedFilterOptions_noDevices_bothBucketsWithZero() {
            // setup
            whenQueryReturnsEmptyRows();

            // execution
            Map<String, Integer> result = repository.getClientOutdatedFilterOptions(TENANT_ID, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            // verifications
            assertEquals(List.of(Map.entry("true", 0), Map.entry("false", 0)), List.copyOf(result.entrySet()));
        }

        @Test
        void getClientOutdatedFilterOptions_blankTenant_throws() {
            // execution
            PinotQueryException ex = assertThrows(PinotQueryException.class, () ->
                    repository.getClientOutdatedFilterOptions(" ", List.of(), List.of(), List.of(), List.of(),
                            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));

            // verifications
            assertTrue(ex.getMessage().contains("tenantId is required"), "was: " + ex.getMessage());
        }
    }

    @Nested
    @DisplayName("count and result mapping")
    class CountAndMapping {

        @Test
        @DisplayName("getFilteredDeviceCount returns long count from first cell")
        void countReturnsFromFirstCell() {
            when(pinotConnection.execute(anyString())).thenReturn(resultSetGroup);
            when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
            when(resultSet.getRowCount()).thenReturn(1);
            when(resultSet.getLong(0, 0)).thenReturn(42L);

            int count = repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            assertEquals(42, count);
        }

        @Test
        @DisplayName("getStatusFilterOptions maps rows to Map<value, count>")
        void facetMapsRowsToMap() {
            when(pinotConnection.execute(anyString())).thenReturn(resultSetGroup);
            when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
            when(resultSet.getRowCount()).thenReturn(2);
            when(resultSet.getString(0, 0)).thenReturn("ACTIVE");
            when(resultSet.getLong(0, 1)).thenReturn(10L);
            when(resultSet.getString(1, 0)).thenReturn("OFFLINE");
            when(resultSet.getLong(1, 1)).thenReturn(5L);

            Map<String, Integer> result = repository.getStatusFilterOptions(
                    TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            assertEquals(2, result.size());
            assertEquals(10, result.get("ACTIVE"));
            assertEquals(5, result.get("OFFLINE"));
        }

        @Test
        @DisplayName("getFilteredDeviceCount returns 0 when no rows")
        void countReturnsZeroOnEmpty() {
            when(pinotConnection.execute(anyString())).thenReturn(resultSetGroup);
            when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
            when(resultSet.getRowCount()).thenReturn(0);

            int count = repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            assertEquals(0, count);
        }
    }

    @Nested
    @DisplayName("SQL injection protection")
    class SqlInjection {

        @Test
        @DisplayName("tenantId single quotes are escaped in WHERE clause")
        void tenantIdEscaped() {
            whenQueryReturnsEmptyRows();
            repository.getFilteredDeviceCount("evil'; DROP TABLE devices;--",
                    List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("tenantId = 'evil''; DROP TABLE devices;--'"),
                    "Quotes not escaped: " + query);
        }
    }

    @Nested
    @DisplayName("directory summary: SOURCES and USER facets and filters")
    class DirectoryFacets {

        @Test
        @DisplayName("getDirectorySourceFilterOptions groups by the multi-value directorySources column")
        void directorySourceFacetStructure() {
            whenQueryReturnsEmptyRows();
            repository.getDirectorySourceFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("SELECT directorySources, COUNT(*) as count"), "was: " + query);
            assertTrue(query.contains("GROUP BY directorySources"), "was: " + query);
            assertTrue(query.contains("status != 'DELETED'"), "was: " + query);
        }

        @Test
        @DisplayName("getUserLinkFilterOptions groups by directoryUserLink")
        void userLinkFacetStructure() {
            whenQueryReturnsEmptyRows();
            repository.getUserLinkFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("SELECT directoryUserLink, COUNT(*) as count"), "was: " + query);
            assertTrue(query.contains("GROUP BY directoryUserLink"), "was: " + query);
        }

        @Test
        @DisplayName("the filtered count applies both directory filters")
        void countAppliesDirectoryFilters() {
            whenQueryReturnsEmptyRows();
            repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of("MICROSOFT_365"), List.of("PRIMARY", "NONE"), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("(directorySources = 'MICROSOFT_365')"), "was: " + query);
            assertTrue(query.contains("(directoryUserLink = 'PRIMARY' OR directoryUserLink = 'NONE')"),
                    "was: " + query);
        }

        @Test
        @DisplayName("the USER facet skips its own filter and keeps the SOURCES one")
        void userLinkFacetSkipsItsOwnFilter() {
            whenQueryReturnsEmptyRows();
            repository.getUserLinkFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of("MICROSOFT_365"), List.of("PRIMARY"), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("directorySources = 'MICROSOFT_365'"), "was: " + query);
            assertFalse(query.contains("directoryUserLink = 'PRIMARY'"), "own filter must be skipped: " + query);
        }

        @Test
        @DisplayName("the SOURCES facet skips its own filter and keeps the USER one")
        void directorySourceFacetSkipsItsOwnFilter() {
            whenQueryReturnsEmptyRows();
            repository.getDirectorySourceFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of("MICROSOFT_365"), List.of("SHARED"), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("directoryUserLink = 'SHARED'"), "was: " + query);
            assertFalse(query.contains("directorySources = 'MICROSOFT_365'"), "own filter must be skipped: " + query);
        }

        @Test
        @DisplayName("the other facets honour both directory filters, the active-only organization facet included")
        void otherFacetsApplyDirectoryFilters() {
            whenQueryReturnsEmptyRows();
            repository.getOrganizationFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of("MICROSOFT_365"), List.of("SHARED"), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("directorySources = 'MICROSOFT_365'"), "was: " + query);
            assertTrue(query.contains("directoryUserLink = 'SHARED'"), "was: " + query);
        }
    }

    @Nested
    @DisplayName("MDM and disk encryption facets and filters")
    class MdmFacets {

        @Test
        void getMdmStatusFilterOptions_groupsByTheMdmStatusColumn() {
            whenQueryReturnsEmptyRows();
            repository.getMdmStatusFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("SELECT mdmStatus, COUNT(*) as count"), "was: " + query);
            assertTrue(query.contains("GROUP BY mdmStatus"), "was: " + query);
            assertTrue(query.contains("status != 'DELETED'"), "was: " + query);
        }

        @Test
        void getDiskEncryptionStateFilterOptions_groupsByTheDiskEncryptionStateColumn() {
            whenQueryReturnsEmptyRows();
            repository.getDiskEncryptionStateFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
            String query = captureQuery();
            assertTrue(query.contains("SELECT diskEncryptionState, COUNT(*) as count"), "was: " + query);
            assertTrue(query.contains("GROUP BY diskEncryptionState"), "was: " + query);
        }

        @Test
        void getDiskEncryptionStateFilterOptions_rows_givesTheCountOfEachState() {
            when(pinotConnection.execute(anyString())).thenReturn(resultSetGroup);
            when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
            when(resultSet.getRowCount()).thenReturn(2);
            when(resultSet.getString(0, 0)).thenReturn("ENCRYPTED");
            when(resultSet.getLong(0, 1)).thenReturn(7L);
            when(resultSet.getString(1, 0)).thenReturn("NOT_MANAGED");
            when(resultSet.getLong(1, 1)).thenReturn(3L);

            Map<String, Integer> result = repository.getDiskEncryptionStateFilterOptions(TENANT_ID, List.of(), List.of(),
                    null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            assertEquals(Map.of("ENCRYPTED", 7, "NOT_MANAGED", 3), result);
        }

        @Test
        void getFilteredDeviceCount_mdmFilters_bothApplied() {
            whenQueryReturnsEmptyRows();
            repository.getFilteredDeviceCount(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of("LOCKED", "WIPED"), List.of("FAILED"));
            String query = captureQuery();
            assertTrue(query.contains("(mdmStatus = 'LOCKED' OR mdmStatus = 'WIPED')"), "was: " + query);
            assertTrue(query.contains("(diskEncryptionState = 'FAILED')"), "was: " + query);
        }

        @Test
        void getMdmStatusFilterOptions_mdmFilters_skipsItsOwnAndKeepsTheDiskOne() {
            whenQueryReturnsEmptyRows();
            repository.getMdmStatusFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of("LOCKED"), List.of("FAILED"));
            String query = captureQuery();
            assertFalse(query.contains("mdmStatus = 'LOCKED'"), "own filter must be skipped: " + query);
            assertTrue(query.contains("diskEncryptionState = 'FAILED'"), "was: " + query);
        }

        @Test
        void getDiskEncryptionStateFilterOptions_mdmFilters_skipsItsOwnAndKeepsTheMdmOne() {
            whenQueryReturnsEmptyRows();
            repository.getDiskEncryptionStateFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of("LOCKED"), List.of("FAILED"));
            String query = captureQuery();
            assertTrue(query.contains("mdmStatus = 'LOCKED'"), "was: " + query);
            assertFalse(query.contains("diskEncryptionState = 'FAILED'"), "own filter must be skipped: " + query);
        }

        @Test
        void getOrganizationFilterOptions_mdmFilters_activeFacetAppliesThem() {
            whenQueryReturnsEmptyRows();
            repository.getOrganizationFilterOptions(TENANT_ID, List.of(), List.of(), null, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of("LOCKED"), List.of("FAILED"));
            String query = captureQuery();
            assertTrue(query.contains("mdmStatus = 'LOCKED'"), "was: " + query);
            assertTrue(query.contains("diskEncryptionState = 'FAILED'"), "was: " + query);
        }

        @Test
        void getMdmStatusFilterOptions_rowWrittenBeforeTheColumn_notAnOption() {
            when(pinotConnection.execute(anyString())).thenReturn(resultSetGroup);
            when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
            when(resultSet.getRowCount()).thenReturn(2);
            when(resultSet.getString(0, 0)).thenReturn("LOCKED");
            when(resultSet.getLong(0, 1)).thenReturn(3L);
            when(resultSet.getString(1, 0)).thenReturn("");

            Map<String, Integer> options = repository.getMdmStatusFilterOptions(TENANT_ID, List.of(), List.of(), null,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());

            assertEquals(Map.of("LOCKED", 3), options);
        }
    }

    // ----- helpers -----

    private void whenQueryReturnsEmptyRows() {
        when(pinotConnection.execute(anyString())).thenReturn(resultSetGroup);
        when(resultSetGroup.getResultSet(0)).thenReturn(resultSet);
        when(resultSet.getRowCount()).thenReturn(0);
    }

    private String captureQuery() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(pinotConnection).execute(captor.capture());
        return captor.getValue();
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
