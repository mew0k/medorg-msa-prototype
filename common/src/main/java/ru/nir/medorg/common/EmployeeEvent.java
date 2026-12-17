package ru.nir.medorg.common;

/**
 * Кадровое событие — единственный контракт между сервисом сотрудников и потребителями.
 * Один и тот же объект передаётся всеми тремя способами распространения (события, синхронный вызов, опрос),
 * поэтому сравнение способов идёт на одинаковой полезной нагрузке.
 *
 * @param eventId    уникальный идентификатор события
 * @param seq        порядковый номер в журнале изменений (outbox) сервиса сотрудников
 * @param type       тип события
 * @param employeeId идентификатор сотрудника (общий ключ контура)
 * @param fullName   ФИО (синтетическое)
 * @param department подразделение после события
 * @param position   должность после события
 * @param status     статус сотрудника после события
 * @param version    версия записи о сотруднике; потребитель применяет событие, только если версия новее
 * @param traceId    сквозной идентификатор трассировки запроса
 */
public record EmployeeEvent(
        String eventId,
        long seq,
        EventType type,
        String employeeId,
        String fullName,
        String department,
        String position,
        EmployeeStatus status,
        long version,
        String traceId) {

    public EmployeeEvent withSeq(long newSeq) {
        return new EmployeeEvent(eventId, newSeq, type, employeeId, fullName, department, position, status,
                version, traceId);
    }
}
