package com.openframe.data.repository.rmm.osupdate;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.mongodb.repository.Aggregation;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateStabilityRepositoryTest {

    // Parameters are quoted to parse the stages: ?0 becomes '?0'.
    @Test
    void averageOwnBaselines_pipeline_newestInstallsOnlyThenLatestBaselineOfEachMachineBeforeTheAverage() throws NoSuchMethodException {
        // setup
        Aggregation aggregation = OsUpdateStabilityRepository.class
                .getMethod("averageOwnBaselines", String.class, String.class, double.class, int.class)
                .getAnnotation(Aggregation.class);

        // execution
        List<Document> stages = Arrays.stream(aggregation.pipeline())
                .map(stage -> stage.replaceAll("\\?(\\d)", "'?$1'"))
                .map(Document::parse)
                .toList();

        // verifications
        assertThat(stages).extracting(stage -> stage.keySet().iterator().next())
                .containsExactly("$match", "$sort", "$limit", "$group", "$group", "$project");
        assertThat(stages.get(0).get("$match", Document.class).getString("tenantId")).isEqualTo("?0");
        assertThat(stages.get(1).get("$sort", Document.class)).isEqualTo(new Document("installedAt", -1));
        assertThat(stages.get(2).get("$limit")).isEqualTo("?3");
        assertThat(stages.get(3).get("$group", Document.class))
                .isEqualTo(new Document("_id", "$machineId")
                        .append("baseline", new Document("$first", "$baseline")));
        assertThat(stages.get(4).get("$group", Document.class).get("_id")).isNull();
    }

    @ParameterizedTest
    @MethodSource("tenantAggregations")
    void tenantAggregation_pipeline_tenantMatchedFirstThenTheLatestInstallOfEachDevice(Method method) {
        // setup
        Aggregation aggregation = method.getAnnotation(Aggregation.class);

        // execution
        List<Document> stages = Arrays.stream(aggregation.pipeline())
                .map(stage -> stage.replaceAll("\\?(\\d)", "'?$1'"))
                .map(Document::parse)
                .toList();

        // verifications
        assertThat(stages.get(0).get("$match", Document.class).getString("tenantId")).isEqualTo("?0");
        assertThat(stages.get(1).get("$sort", Document.class).get("installedAt")).isEqualTo(-1);
    }

    static Stream<Method> tenantAggregations() throws NoSuchMethodException {
        return Stream.of(
                OsUpdateStabilityRepository.class.getMethod("countLatestInstalls",
                        String.class, Collection.class, Instant.class, Collection.class),
                OsUpdateStabilityRepository.class.getMethod("countInstalledTogether",
                        String.class, Collection.class, Collection.class),
                OsUpdateStabilityRepository.class.getMethod("findTitles", String.class, Collection.class));
    }
}
