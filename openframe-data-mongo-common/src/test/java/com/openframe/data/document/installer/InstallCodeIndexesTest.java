package com.openframe.data.document.installer;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.index.CompoundIndex;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class InstallCodeIndexesTest {

    @Test
    void indexes_linkTokenHash_uniquePerTenantAndOnlyOnCodesThatHaveOne() {
        // setup

        // execution
        List<CompoundIndex> indexes = Arrays.asList(InstallCode.class.getAnnotationsByType(CompoundIndex.class));

        // verifications
        assertThat(indexes)
                .extracting(CompoundIndex::name, CompoundIndex::def, CompoundIndex::unique, CompoundIndex::sparse,
                        CompoundIndex::partialFilter)
                .contains(tuple("tenant_linkTokenHash_idx", "{'tenantId':1,'linkTokenHash':1}", true, false,
                        "{'linkTokenHash': {'$exists': true}}"));
    }

    @Test
    void indexes_codeHash_keptUniquePerTenant() {
        // setup

        // execution
        List<CompoundIndex> indexes = Arrays.asList(InstallCode.class.getAnnotationsByType(CompoundIndex.class));

        // verifications
        assertThat(indexes)
                .extracting(CompoundIndex::name, CompoundIndex::def, CompoundIndex::unique)
                .contains(tuple("tenant_codeHash_idx", "{'tenantId':1,'codeHash':1}", true));
    }
}
