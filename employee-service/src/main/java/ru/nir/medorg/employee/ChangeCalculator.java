package ru.nir.medorg.employee;

import ru.nir.medorg.common.EmployeeRecord;
import ru.nir.medorg.common.EmployeeStatus;
import ru.nir.medorg.common.EventType;

/** Чистая функция: как кадровое событие меняет запись реестра. Вынесена отдельно ради модульных тестов. */
public final class ChangeCalculator {

    private ChangeCalculator() {
    }

    public static EmployeeRecord apply(EmployeeRecord current, EventType type, String department, String position) {
        String newDepartment = current.department();
        String newPosition = current.position();
        EmployeeStatus newStatus = current.status();
        switch (type) {
            case DISMISSED -> newStatus = EmployeeStatus.DISMISSED;
            case HIRED -> {
                newStatus = EmployeeStatus.ACTIVE;
                newDepartment = orDefault(department, newDepartment);
                newPosition = orDefault(position, newPosition);
            }
            case TRANSFERRED -> {
                newDepartment = orDefault(department, newDepartment);
                newPosition = orDefault(position, newPosition);
            }
        }
        return new EmployeeRecord(current.id(), current.fullName(), newDepartment, newPosition, newStatus,
                current.version() + 1);
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
