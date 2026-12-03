package com.openframe.data.repository.tool;

import com.openframe.data.document.tool.ToolType;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.repository.ReadPreference;

import static org.assertj.core.api.Assertions.assertThat;

class ToolConnectionRepositoryReadPreferenceTest {

    @Test
    void fleetProfileDeliveryCanSeeTheLatestRegisteredConnection() {
        var method = ToolConnectionRepository.class.getDeclaredMethods();
        assertThat(method).filteredOn(candidate -> candidate.getName().equals(
                        "findFirstOnPrimaryByTenantIdAndToolTypeAndAgentToolIdOrderByConnectedAtDesc"))
                .singleElement().satisfies(candidate -> {
                    assertThat(candidate.getParameterTypes()).containsExactly(String.class, ToolType.class, String.class);
                    assertThat(candidate.getAnnotation(ReadPreference.class)).isNotNull().extracting(ReadPreference::value)
                            .isEqualTo("primary");
                });
    }
}
