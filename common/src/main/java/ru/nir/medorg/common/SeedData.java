package ru.nir.medorg.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Детерминированный генератор синтетического реестра сотрудников.
 * Персональных данных нет: ФИО собираются из коротких списков, идентификаторы порядковые.
 * Один и тот же seed даёт одинаковый реестр в сервисе сотрудников и во всех потребителях,
 * поэтому начальное состояние контура согласовано без первичной синхронизации.
 */
public final class SeedData {

    public static final List<String> DEPARTMENTS = List.of(
            "Приёмное отделение", "Терапевтическое отделение № 1", "Терапевтическое отделение № 2",
            "Отделение реанимации", "Дневной стационар", "Клинико-диагностическая лаборатория",
            "Отделение функциональной диагностики", "Аптека", "Отдел кадров", "Бухгалтерия",
            "Отдел информационных технологий", "Хозяйственная служба", "Регистратура", "Служба охраны",
            "Административно-управленческий аппарат", "Пищеблок");

    public static final List<String> POSITIONS = List.of(
            "Врач", "Заведующий отделением", "Старшая медицинская сестра", "Медицинская сестра",
            "Санитар", "Лаборант", "Провизор", "Специалист", "Инженер", "Администратор", "Оператор");

    private static final List<String> SURNAMES = List.of(
            "Алексеев", "Борисов", "Васильев", "Григорьев", "Дмитриев", "Егоров", "Захаров", "Ильин",
            "Кириллов", "Леонов", "Максимов", "Николаев", "Орлов", "Павлов", "Романов", "Степанов",
            "Тимофеев", "Фёдоров", "Яковлев", "Андреев");

    private static final List<String> NAMES = List.of(
            "Александр", "Борис", "Виктор", "Григорий", "Денис", "Евгений", "Игорь", "Константин",
            "Леонид", "Михаил", "Николай", "Олег", "Пётр", "Роман", "Сергей", "Тимур");

    private static final List<String> PATRONYMICS = List.of(
            "Александрович", "Борисович", "Викторович", "Григорьевич", "Денисович", "Евгеньевич",
            "Игоревич", "Константинович", "Леонидович", "Михайлович", "Николаевич", "Олегович");

    private SeedData() {
    }

    public static String employeeId(int index) {
        return String.format("E%05d", index);
    }

    public static List<EmployeeRecord> generate(int count, long seed) {
        Random rnd = new Random(seed);
        List<EmployeeRecord> result = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            String fio = SURNAMES.get(rnd.nextInt(SURNAMES.size())) + " "
                    + NAMES.get(rnd.nextInt(NAMES.size())) + " "
                    + PATRONYMICS.get(rnd.nextInt(PATRONYMICS.size()));
            String department = DEPARTMENTS.get(rnd.nextInt(DEPARTMENTS.size()));
            String position = POSITIONS.get(rnd.nextInt(POSITIONS.size()));
            // около 5 % записей — уже уволенные сотрудники
            EmployeeStatus status = rnd.nextInt(100) < 5 ? EmployeeStatus.DISMISSED : EmployeeStatus.ACTIVE;
            result.add(new EmployeeRecord(employeeId(i), fio, department, position, status, 1L));
        }
        return result;
    }
}
