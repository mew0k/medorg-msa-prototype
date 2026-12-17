package ru.nir.medorg.consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import ru.nir.medorg.common.EmployeeStatus;

class ConsumerRulesTest {

    @Test
    void newerVersionIsApplied() {
        assertTrue(VersionRule.isNewer(3, 4));
    }

    @Test
    void repeatedAndStaleEventsAreSkipped() {
        assertFalse(VersionRule.isNewer(4, 4), "повторная доставка того же события");
        assertFalse(VersionRule.isNewer(5, 4), "событие, пришедшее позже более нового");
    }

    @Test
    void dismissalRevokesAccessInEveryService() {
        for (String service : new String[] {"portal", "acs", "directory", "helpdesk", "accounting"}) {
            AccessPolicy.Decision d = AccessPolicy.decide(service, EmployeeStatus.DISMISSED, "Аптека");
            assertFalse(d.granted(), service);
            assertEquals("", d.scope(), service);
        }
    }

    @Test
    void portalGrantsInformationAccessToDepartmentChannel() {
        AccessPolicy.Decision d = AccessPolicy.decide("portal", EmployeeStatus.ACTIVE, "Регистратура");
        assertTrue(d.granted());
        assertEquals("ROLE_USER;channel:Регистратура", d.scope());
    }

    @Test
    void acsGrantsRestrictedZoneOnlyToItsDepartment() {
        assertEquals("ZONE_COMMON;ZONE_ICU",
                AccessPolicy.decide("acs", EmployeeStatus.ACTIVE, "Отделение реанимации").scope());
        assertEquals("ZONE_COMMON", AccessPolicy.decide("acs", EmployeeStatus.ACTIVE, "Бухгалтерия").scope());
    }

    @Test
    void transferBetweenDepartmentsChangesPhysicalZones() {
        String before = AccessPolicy.decide("acs", EmployeeStatus.ACTIVE, "Аптека").scope();
        String after = AccessPolicy.decide("acs", EmployeeStatus.ACTIVE, "Регистратура").scope();
        assertTrue(before.contains("ZONE_PHARMACY"));
        assertFalse(after.contains("ZONE_PHARMACY"));
    }
}
