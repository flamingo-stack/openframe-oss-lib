package com.openframe.sdk.fleetmdm;

import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.model.AddQueryHostsResult;
import com.openframe.sdk.fleetmdm.model.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for Fleet MDM Client query-related methods
 */
public class FleetMdmClientQueryTest {

    private FleetMdmClient client;
    private HttpClient mockHttpClient;

    @BeforeEach
    public void setUp() {
        mockHttpClient = mock(HttpClient.class);
        client = new FleetMdmClient("https://fleet.test.com", "test-token", mockHttpClient);
    }

    @Test
    public void testGetQueryById_Success() throws IOException, InterruptedException {
        // Arrange
        String jsonResponse = """
            {
              "query": {
                "id": 2,
                "name": "System Info Query",
                "description": "Get system info",
                "query": "SELECT * FROM system_info",
                "created_at": "2024-01-02T12:00:00Z",
                "updated_at": "2024-01-02T12:00:00Z",
                "saved": true,
                "interval": 0,
                "automations_enabled": false
              }
            }
            """;
        
        @SuppressWarnings("unchecked")
        HttpResponse<String> mockResponse = (HttpResponse<String>) mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(jsonResponse);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
            .thenReturn(mockResponse);
        
        // Act
        Query query = client.getQueryById(2L);
        
        // Assert
        assertNotNull(query);
        assertEquals(2L, query.getId());
        assertEquals("System Info Query", query.getName());
        assertEquals("Get system info", query.getDescription());
        assertEquals("SELECT * FROM system_info", query.getQuery());
        assertTrue(query.getSaved());
        assertEquals(0, query.getInterval());
        assertFalse(query.getAutomationsEnabled());
        assertFalse(query.isScheduled()); // Not scheduled because interval is 0
    }

    @Test
    public void testGetQueryById_NotFound() throws IOException, InterruptedException {
        // Arrange
        @SuppressWarnings("unchecked")
        HttpResponse<String> mockResponse = (HttpResponse<String>) mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(404);
        when(mockResponse.body()).thenReturn("{\"message\":\"Query not found\"}");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
            .thenReturn(mockResponse);
        
        // Act
        Query query = client.getQueryById(999L);
        
        // Assert
        assertNull(query);
    }

    @Test
    public void testGetQueryById_Unauthorized() throws IOException, InterruptedException {
        // Arrange
        @SuppressWarnings("unchecked")
        HttpResponse<String> mockResponse = (HttpResponse<String>) mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(401);
        when(mockResponse.body()).thenReturn("{\"message\":\"Unauthorized\"}");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
            .thenReturn(mockResponse);
        
        // Act & Assert
        FleetMdmApiException exception = assertThrows(FleetMdmApiException.class, () -> {
            client.getQueryById(1L);
        });
        assertTrue(exception.getMessage().contains("Authentication failed"));
    }

    @Test
    public void listScheduledQueries_includeManaged_addsQueryParamAndParsesAssignedHosts() throws IOException, InterruptedException {
        String jsonResponse = """
            {
              "queries": [
                {
                  "id": 11,
                  "name": "[OpenFrame] resource-uptime",
                  "interval": 3600,
                  "hosts_include_any": [ { "id": 1 }, { "id": 2 } ]
                }
              ]
            }
            """;

        @SuppressWarnings("unchecked")
        HttpResponse<String> mockResponse = (HttpResponse<String>) mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn(jsonResponse);

        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        when(mockHttpClient.send(captor.capture(), any(HttpResponse.BodyHandler.class)))
            .thenReturn(mockResponse);

        List<Query> queries = client.listScheduledQueries(true);

        assertEquals(1, queries.size());
        Query query = queries.get(0);
        assertEquals(11L, query.getId());
        assertEquals(2, query.getHostsIncludeAny().size());
        assertTrue(captor.getValue().uri().toString().endsWith("/api/v1/fleet/queries?include_openframe_managed=1"));
    }

    @Test
    public void addQueryHosts_sync_postsHostIdsAndReturnsAddedCount() throws IOException, InterruptedException {
        @SuppressWarnings("unchecked")
        HttpResponse<String> mockResponse = (HttpResponse<String>) mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("{\"added\":2}");

        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        when(mockHttpClient.send(captor.capture(), any(HttpResponse.BodyHandler.class)))
            .thenReturn(mockResponse);

        long added = client.addQueryHosts(11L, List.of(1L, 2L));

        assertEquals(2L, added);
        assertTrue(captor.getValue().uri().toString().endsWith("/api/v1/fleet/queries/11/hosts"));
        assertEquals("POST", captor.getValue().method());
    }

    @Test
    public void addQueryHosts_sync_doesNotSendSkipUnknown() throws IOException, InterruptedException {
        ArgumentCaptor<HttpRequest> captor = respondWith(200, "{\"added\":2}");

        client.addQueryHosts(11L, List.of(1L, 2L));

        assertEquals("{\"host_ids\":[1,2]}", bodyOf(captor.getValue()));
    }

    @Test
    public void addQueryHostsSkippingUnknown_sendsFlagAndReturnsUnknownHosts() throws IOException, InterruptedException {
        ArgumentCaptor<HttpRequest> captor = respondWith(200, "{\"added\":2,\"unknown_host_ids\":[99]}");

        AddQueryHostsResult result = client.addQueryHostsSkippingUnknown(11L, List.of(1L, 2L, 99L));

        assertEquals(2L, result.added());
        assertEquals(List.of(99L), result.unknownHostIds());
        assertEquals("POST", captor.getValue().method());
        assertTrue(captor.getValue().uri().toString().endsWith("/api/v1/fleet/queries/11/hosts"));
        assertEquals("{\"skip_unknown\":true,\"host_ids\":[1,2,99]}", bodyOf(captor.getValue()));
    }

    @Test
    public void addQueryHostsSkippingUnknown_returnsNoUnknownHostsWhenFleetOmitsThem() throws IOException, InterruptedException {
        respondWith(200, "{\"added\":2}");

        AddQueryHostsResult result = client.addQueryHostsSkippingUnknown(11L, List.of(1L, 2L));

        assertEquals(2L, result.added());
        assertTrue(result.unknownHostIds().isEmpty());
    }

    @Test
    public void addQueryHostsSkippingUnknown_throwsApiExceptionOn400() throws IOException, InterruptedException {
        respondWith(400, "{\"message\":\"Bad request\"}");

        FleetMdmApiException error = assertThrows(FleetMdmApiException.class,
                () -> client.addQueryHostsSkippingUnknown(11L, List.of(1L, 99L)));

        assertEquals(400, error.getStatusCode());
    }

    private ArgumentCaptor<HttpRequest> respondWith(int status, String body) throws IOException, InterruptedException {
        @SuppressWarnings("unchecked")
        HttpResponse<String> response = (HttpResponse<String>) mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        when(mockHttpClient.send(captor.capture(), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        return captor;
    }

    private static String bodyOf(HttpRequest request) {
        HttpResponse.BodySubscriber<String> subscriber = HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscriber.onSubscribe(subscription);
            }

            @Override
            public void onNext(ByteBuffer item) {
                subscriber.onNext(List.of(item));
            }

            @Override
            public void onError(Throwable throwable) {
                subscriber.onError(throwable);
            }

            @Override
            public void onComplete() {
                subscriber.onComplete();
            }
        });
        return subscriber.getBody().toCompletableFuture().join();
    }

    @Test
    public void deleteScheduledQuery_sync_usesDeleteOnIdPath() throws IOException, InterruptedException {
        @SuppressWarnings("unchecked")
        HttpResponse<String> mockResponse = (HttpResponse<String>) mock(HttpResponse.class);
        when(mockResponse.statusCode()).thenReturn(200);
        when(mockResponse.body()).thenReturn("");

        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        when(mockHttpClient.send(captor.capture(), any(HttpResponse.BodyHandler.class)))
            .thenReturn(mockResponse);

        client.deleteScheduledQuery(99L);

        assertTrue(captor.getValue().uri().toString().endsWith("/api/v1/fleet/queries/id/99"));
        assertEquals("DELETE", captor.getValue().method());
    }

}

