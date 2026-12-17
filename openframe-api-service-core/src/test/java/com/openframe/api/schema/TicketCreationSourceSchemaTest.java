package com.openframe.api.schema;

import com.openframe.data.document.ticket.TicketCreationSource;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

// A source the Java enum knows and the schema does not fails the whole ticket list for the dashboard.
class TicketCreationSourceSchemaTest {

    private static final String SCHEMA_RESOURCE = "/schema/assignment.graphqls";
    private static final Pattern ENUM_BODY = Pattern.compile("enum\\s+TicketCreationSource\\s*\\{([^}]*)}", Pattern.DOTALL);

    @Test
    void theSchemaOffersEveryCreationSourceTheEnumCanProduce() {
        List<String> known = Arrays.stream(TicketCreationSource.values()).map(Enum::name).toList();

        assertThat(sourcesInSchema()).containsExactlyElementsOf(known);
    }

    private List<String> sourcesInSchema() {
        Matcher matcher = ENUM_BODY.matcher(readSchema());
        assertThat(matcher.find()).as("TicketCreationSource is declared in %s", SCHEMA_RESOURCE).isTrue();
        return matcher.group(1).lines()
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .filter(line -> !line.startsWith("#"))
                .toList();
    }

    private String readSchema() {
        try (InputStream stream = getClass().getResourceAsStream(SCHEMA_RESOURCE)) {
            assertThat(stream).as("%s is on the test classpath", SCHEMA_RESOURCE).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Could not read " + SCHEMA_RESOURCE, e);
        }
    }
}
