package ru.nir.medorg.common;

/** Запись единого реестра сотрудников. */
public record EmployeeRecord(
        String id,
        String fullName,
        String department,
        String position,
        EmployeeStatus status,
        long version) {
}
