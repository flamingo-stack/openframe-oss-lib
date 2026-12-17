package com.openframe.data.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdatePolicyChooserTest {

    private static final String MACHINE_ID = "machine-new";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String OTHER_ORGANIZATION_ID = "org-2";
    private static final String NO_ORGANIZATION = null;
    private static final List<String> EVERY_ORGANIZATION = List.of();
    private static final List<String> ITS_ORGANIZATION = List.of(ORGANIZATION_ID);
    private static final List<String> ITS_AND_ANOTHER_ORGANIZATION = List.of(OTHER_ORGANIZATION_ID, ORGANIZATION_ID);
    private static final List<String> ANOTHER_ORGANIZATION = List.of(OTHER_ORGANIZATION_ID);
    private static final Instant CREATED_FIRST = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant CREATED_SECOND = Instant.parse("2026-10-02T00:00:00Z");
    private static final Instant NO_CREATION_TIME = null;
    private static final OsProductType NOT_REPORTED = null;
    private static final OsProductType NO_PRODUCT_TYPE = null;

    private final OsUpdatePolicyChooser osUpdatePolicyChooser = new OsUpdatePolicyChooser();

    private DeviceOsState workstation;

    @BeforeEach
    void setUp() {
        workstation = deviceOsState(ORGANIZATION_ID, OsProductType.WORKSTATION);
    }

    @Test
    void choose_policyOfItsProductTypeThatTakesItsOrganization_thatPolicyAmongThoseOfOtherTypesAndOrganizations() {
        // setup
        OsUpdatePolicy serversOfItsOrganization =
                policy("policy-a", CREATED_FIRST, OsProductType.SERVER, ITS_ORGANIZATION);
        OsUpdatePolicy workstationsOfAnotherOrganization =
                policy("policy-b", CREATED_FIRST, OsProductType.WORKSTATION, ANOTHER_ORGANIZATION);
        OsUpdatePolicy workstationsOfItsOrganization =
                policy("policy-c", CREATED_SECOND, OsProductType.WORKSTATION, ITS_AND_ANOTHER_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(
                serversOfItsOrganization, workstationsOfAnotherOrganization, workstationsOfItsOrganization);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(workstationsOfItsOrganization);
    }

    @Test
    void choose_policyOfItsOrganizationAndOlderPolicyOfEveryOrganization_thePolicyOfItsOrganization() {
        // setup
        OsUpdatePolicy workstationsOfEveryOrganization =
                policy("policy-a", CREATED_FIRST, OsProductType.WORKSTATION, EVERY_ORGANIZATION);
        OsUpdatePolicy workstationsOfItsOrganization =
                policy("policy-b", CREATED_SECOND, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies =
                List.of(workstationsOfEveryOrganization, workstationsOfItsOrganization);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(workstationsOfItsOrganization);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void choose_noPolicyTakesItsOrganization_thePolicyOfItsProductTypeThatTakesEveryOrganization(
            List<String> everyOrganization) {
        // setup
        OsUpdatePolicy serversOfEveryOrganization =
                policy("policy-a", CREATED_FIRST, OsProductType.SERVER, everyOrganization);
        OsUpdatePolicy workstationsOfAnotherOrganization =
                policy("policy-b", CREATED_FIRST, OsProductType.WORKSTATION, ANOTHER_ORGANIZATION);
        OsUpdatePolicy workstationsOfEveryOrganization =
                policy("policy-c", CREATED_SECOND, OsProductType.WORKSTATION, everyOrganization);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(
                serversOfEveryOrganization, workstationsOfAnotherOrganization, workstationsOfEveryOrganization);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(workstationsOfEveryOrganization);
    }

    @Test
    void choose_noPolicyOfItsProductTypeTakesItsOrganizationOrEveryOrganization_noPolicy() {
        // setup
        OsUpdatePolicy workstationsOfAnotherOrganization =
                policy("policy-a", CREATED_FIRST, OsProductType.WORKSTATION, ANOTHER_ORGANIZATION);
        OsUpdatePolicy serversOfItsOrganization =
                policy("policy-b", CREATED_FIRST, OsProductType.SERVER, ITS_ORGANIZATION);
        OsUpdatePolicy serversOfEveryOrganization =
                policy("policy-c", CREATED_FIRST, OsProductType.SERVER, EVERY_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies =
                List.of(workstationsOfAnotherOrganization, serversOfItsOrganization, serversOfEveryOrganization);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isNull();
    }

    @Test
    void choose_severalPoliciesTakeItsOrganization_theOneCreatedFirstWhateverTheOrderGiven() {
        // setup
        OsUpdatePolicy createdSecond = policy("policy-a", CREATED_SECOND, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        OsUpdatePolicy createdFirst =
                policy("policy-b", CREATED_FIRST, OsProductType.WORKSTATION, ITS_AND_ANOTHER_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(createdSecond, createdFirst);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(createdFirst);
    }

    @Test
    void choose_severalPoliciesOfEveryOrganization_theOneCreatedFirstWhateverTheOrderGiven() {
        // setup
        OsUpdatePolicy createdSecond =
                policy("policy-a", CREATED_SECOND, OsProductType.WORKSTATION, EVERY_ORGANIZATION);
        OsUpdatePolicy createdFirst = policy("policy-b", CREATED_FIRST, OsProductType.WORKSTATION, EVERY_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(createdSecond, createdFirst);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(createdFirst);
    }

    @Test
    void choose_policiesCreatedAtTheSameTime_theOneWithTheSmallerId() {
        // setup
        OsUpdatePolicy greaterId = policy("policy-b", CREATED_FIRST, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        OsUpdatePolicy smallerId = policy("policy-a", CREATED_FIRST, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(greaterId, smallerId);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(smallerId);
    }

    @Test
    void choose_policyWithoutACreationTime_afterThePoliciesThatHaveOne() {
        // setup
        OsUpdatePolicy withoutACreationTime =
                policy("policy-a", NO_CREATION_TIME, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        OsUpdatePolicy withACreationTime =
                policy("policy-b", CREATED_SECOND, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(withoutACreationTime, withACreationTime);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(withACreationTime);
    }

    @Test
    void choose_deviceInNoOrganization_thePolicyOfEveryOrganizationNotAnOlderOneOfChosenOrganizations() {
        // setup
        DeviceOsState workstationInNoOrganization = deviceOsState(NO_ORGANIZATION, OsProductType.WORKSTATION);
        OsUpdatePolicy workstationsOfChosenOrganizations =
                policy("policy-a", CREATED_FIRST, OsProductType.WORKSTATION, ITS_AND_ANOTHER_ORGANIZATION);
        OsUpdatePolicy workstationsOfEveryOrganization =
                policy("policy-b", CREATED_SECOND, OsProductType.WORKSTATION, EVERY_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies =
                List.of(workstationsOfChosenOrganizations, workstationsOfEveryOrganization);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstationInNoOrganization, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(workstationsOfEveryOrganization);
    }

    @Test
    void choose_deviceInNoOrganizationAndOnlyPoliciesOfChosenOrganizations_noPolicy() {
        // setup
        DeviceOsState workstationInNoOrganization = deviceOsState(NO_ORGANIZATION, OsProductType.WORKSTATION);
        OsUpdatePolicy workstationsOfChosenOrganizations =
                policy("policy-a", CREATED_FIRST, OsProductType.WORKSTATION, ITS_AND_ANOTHER_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(workstationsOfChosenOrganizations);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstationInNoOrganization, osUpdatePolicies);

        // verifications
        assertThat(chosen).isNull();
    }

    @Test
    void choose_policiesWithoutAProductType_noPolicyAsNoDeviceJoinsThemByItself() {
        // setup
        OsUpdatePolicy ofItsOrganization = policy("policy-a", CREATED_FIRST, NO_PRODUCT_TYPE, ITS_ORGANIZATION);
        OsUpdatePolicy ofEveryOrganization = policy("policy-b", CREATED_FIRST, NO_PRODUCT_TYPE, EVERY_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(ofItsOrganization, ofEveryOrganization);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isNull();
    }

    @Test
    void choose_productTypeOfTheDeviceNotReported_noPolicyEvenAmongThoseWithoutAProductType() {
        // setup
        DeviceOsState deviceOfAnOldAgent = deviceOsState(ORGANIZATION_ID, NOT_REPORTED);
        OsUpdatePolicy withoutAProductType = policy("policy-a", CREATED_FIRST, NO_PRODUCT_TYPE, ITS_ORGANIZATION);
        OsUpdatePolicy workstationsOfEveryOrganization =
                policy("policy-b", CREATED_FIRST, OsProductType.WORKSTATION, EVERY_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(withoutAProductType, workstationsOfEveryOrganization);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(deviceOfAnOldAgent, osUpdatePolicies);

        // verifications
        assertThat(chosen).isNull();
    }

    @Test
    void choose_server_thePolicyOfServersNotAnOlderOneOfWorkstations() {
        // setup
        DeviceOsState server = deviceOsState(ORGANIZATION_ID, OsProductType.SERVER);
        OsUpdatePolicy workstationsOfItsOrganization =
                policy("policy-a", CREATED_FIRST, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        OsUpdatePolicy serversOfEveryOrganization =
                policy("policy-b", CREATED_SECOND, OsProductType.SERVER, EVERY_ORGANIZATION);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(workstationsOfItsOrganization, serversOfEveryOrganization);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(server, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(serversOfEveryOrganization);
    }

    @Test
    void choose_disabledPolicy_chosenAsAnEnabledOne() {
        // setup
        OsUpdatePolicy disabledPolicy = policy("policy-a", CREATED_FIRST, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        OsUpdatePolicy enabledPolicy = policy("policy-b", CREATED_SECOND, OsProductType.WORKSTATION, ITS_ORGANIZATION);
        disabledPolicy.setEnabled(false);
        enabledPolicy.setEnabled(true);
        List<OsUpdatePolicy> osUpdatePolicies = List.of(enabledPolicy, disabledPolicy);

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, osUpdatePolicies);

        // verifications
        assertThat(chosen).isSameAs(disabledPolicy);
    }

    @Test
    void choose_noPolicy_noPolicy() {
        // setup
        List<OsUpdatePolicy> noPolicy = List.of();

        // execution
        OsUpdatePolicy chosen = osUpdatePolicyChooser.choose(workstation, noPolicy);

        // verifications
        assertThat(chosen).isNull();
    }

    private static OsUpdatePolicy policy(String id, Instant createdAt, OsProductType osProductType,
                                         List<String> organizationIds) {
        return OsUpdatePolicy.builder()
                .id(id)
                .name(id)
                .createdAt(createdAt)
                .osProductType(osProductType)
                .organizationIds(organizationIds)
                .build();
    }

    private static DeviceOsState deviceOsState(String organizationId, OsProductType osProductType) {
        return DeviceOsState.builder()
                .machineId(MACHINE_ID)
                .organizationId(organizationId)
                .osProductType(osProductType)
                .build();
    }
}
