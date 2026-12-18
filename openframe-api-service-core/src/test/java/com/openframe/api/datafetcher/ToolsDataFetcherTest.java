package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.mapper.GraphQLToolMapper;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.ToolService;
import com.openframe.data.document.tool.IntegratedTool;
import com.openframe.data.document.tool.ToolCredentials;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.DataFetchingFieldSelectionSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.support.GenericApplicationContext;

import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ToolsDataFetcherTest {

    @Mock private ToolService toolService;
    @Mock private GraphQLToolMapper toolMapper;
    @Mock private ApiServiceAudit apiServiceAudit;
    @Mock private DataFetchingFieldSelectionSet selection;
    @Captor private ArgumentCaptor<Predicate<String>> askedCaptor;
    @InjectMocks private ToolsDataFetcher dataFetcher;

    private final IntegratedTool tool = fleetTool();

    @Test
    void credentials_storedPasswordAsked_storesTheViewOfThePassword() {
        when(selection.contains("password")).thenReturn(true);

        dataFetcher.credentials(toolField());

        verify(apiServiceAudit).viewToolCredentials(same(tool), askedCaptor.capture());
        assertThat(askedCaptor.getValue().test("password")).isTrue();
    }

    private DgsDataFetchingEnvironment toolField() {
        DataFetchingEnvironment environment = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .source(tool)
                .selectionSet(selection)
                .build();
        return new DgsDataFetchingEnvironment(environment, new GenericApplicationContext());
    }

    private static IntegratedTool fleetTool() {
        ToolCredentials credentials = new ToolCredentials();
        credentials.setUsername("admin");
        credentials.setPassword("s3cret");
        IntegratedTool tool = new IntegratedTool();
        tool.setId("fleetmdm-server");
        tool.setCredentials(credentials);
        return tool;
    }
}
