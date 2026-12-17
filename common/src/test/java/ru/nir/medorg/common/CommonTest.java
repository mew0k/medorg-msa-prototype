package ru.nir.medorg.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CommonTest {

    @Test
    void seedIsDeterministic() {
        List<EmployeeRecord> a = SeedData.generate(500, 42);
        List<EmployeeRecord> b = SeedData.generate(500, 42);
        assertEquals(a, b);
    }

    @Test
    void differentSeedGivesDifferentRegistry() {
        assertNotEquals(SeedData.generate(500, 42), SeedData.generate(500, 43));
    }

    @Test
    void seedContainsBothStatuses() {
        List<EmployeeRecord> list = SeedData.generate(5000, 42);
        long dismissed = list.stream().filter(e -> e.status() == EmployeeStatus.DISMISSED).count();
        assertTrue(dismissed > 100 && dismissed < 500, "доля уволенных около 5 %: " + dismissed);
        assertEquals("E00001", list.get(0).id());
        assertEquals("E05000", list.get(4999).id());
    }

    @Test
    void eventSurvivesJsonRoundTrip() {
        EmployeeEvent event = new EmployeeEvent("ev-1", 17, EventType.DISMISSED, "E00042",
                "Орлов Пётр Игоревич", "Аптека", "Провизор", EmployeeStatus.DISMISSED, 3, "trace-1");
        assertEquals(event, EventJson.fromJson(EventJson.toJson(event)));
    }

    @Test
    void microsAreMonotonicEnough() {
        long a = Micros.now();
        long b = Micros.now();
        assertTrue(b >= a);
        assertTrue(a > 1_700_000_000_000_000L);
    }
}
