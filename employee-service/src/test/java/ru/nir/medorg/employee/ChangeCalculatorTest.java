package ru.nir.medorg.employee;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import ru.nir.medorg.common.EmployeeRecord;
import ru.nir.medorg.common.EmployeeStatus;
import ru.nir.medorg.common.EventType;

class ChangeCalculatorTest {

    private final EmployeeRecord active = new EmployeeRecord("E00001", "Орлов Пётр Игоревич", "Аптека",
            "Провизор", EmployeeStatus.ACTIVE, 4);

    @Test
    void dismissalRevokesStatusAndBumpsVersion() {
        EmployeeRecord r = ChangeCalculator.apply(active, EventType.DISMISSED, null, null);
        assertEquals(EmployeeStatus.DISMISSED, r.status());
        assertEquals(5, r.version());
        assertEquals("Аптека", r.department());
    }

    @Test
    void transferChangesDepartmentButKeepsStatus() {
        EmployeeRecord r = ChangeCalculator.apply(active, EventType.TRANSFERRED, "Регистратура", "Администратор");
        assertEquals(EmployeeStatus.ACTIVE, r.status());
        assertEquals("Регистратура", r.department());
        assertEquals("Администратор", r.position());
        assertEquals(5, r.version());
    }

    @Test
    void transferWithoutDepartmentKeepsCurrentOne() {
        EmployeeRecord r = ChangeCalculator.apply(active, EventType.TRANSFERRED, " ", null);
        assertEquals("Аптека", r.department());
        assertEquals("Провизор", r.position());
    }

    @Test
    void hireRestoresActiveStatus() {
        EmployeeRecord dismissed = ChangeCalculator.apply(active, EventType.DISMISSED, null, null);
        EmployeeRecord r = ChangeCalculator.apply(dismissed, EventType.HIRED, "Бухгалтерия", "Специалист");
        assertEquals(EmployeeStatus.ACTIVE, r.status());
        assertEquals("Бухгалтерия", r.department());
        assertEquals(6, r.version());
    }
}
