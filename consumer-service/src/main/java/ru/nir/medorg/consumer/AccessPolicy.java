package ru.nir.medorg.consumer;

import ru.nir.medorg.common.EmployeeStatus;

/**
 * Политика доступа сервиса: что именно сервис выдаёт сотруднику и отзывает при увольнении.
 * Портал управляет информационным доступом, СКУД — физическим; оба решения производны
 * от одной записи единого реестра, что и обеспечивает их согласованность.
 */
public final class AccessPolicy {

    public record Decision(boolean granted, String scope) {
    }

    private AccessPolicy() {
    }

    public static Decision decide(String service, EmployeeStatus status, String department) {
        boolean active = status == EmployeeStatus.ACTIVE;
        if (!active) {
            return new Decision(false, "");
        }
        return switch (service) {
            case "portal" -> new Decision(true, "ROLE_USER;channel:" + department);
            case "acs" -> new Decision(true, zones(department));
            case "directory" -> new Decision(true, "card:" + department);
            case "helpdesk" -> new Decision(true, "requester:" + department);
            case "accounting" -> new Decision(true, "payroll:" + department);
            default -> new Decision(true, department);
        };
    }

    /** Зоны прохода СКУД: общая зона для всех и режимная зона для отдельных подразделений. */
    static String zones(String department) {
        String restricted = switch (department) {
            case "Отделение реанимации" -> ";ZONE_ICU";
            case "Аптека" -> ";ZONE_PHARMACY";
            case "Клинико-диагностическая лаборатория" -> ";ZONE_LAB";
            case "Отдел информационных технологий" -> ";ZONE_SERVER_ROOM";
            default -> "";
        };
        return "ZONE_COMMON" + restricted;
    }
}
