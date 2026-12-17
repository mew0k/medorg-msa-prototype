package ru.nir.medorg.employee;

import jakarta.annotation.PostConstruct;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import ru.nir.medorg.common.EmployeeEvent;
import ru.nir.medorg.common.EmployeeRecord;
import ru.nir.medorg.common.EmployeeStatus;
import ru.nir.medorg.common.EventJson;
import ru.nir.medorg.common.EventType;
import ru.nir.medorg.common.SeedData;

/**
 * Единый реестр сотрудников и журнал изменений (outbox).
 * Запись реестра и строка журнала фиксируются одной локальной транзакцией: событие не может
 * потеряться или появиться без изменения данных.
 */
@Repository
public class EmployeeRepository {

    private static final Logger log = LoggerFactory.getLogger(EmployeeRepository.class);

    private static final RowMapper<EmployeeRecord> EMPLOYEE = (rs, n) -> new EmployeeRecord(
            rs.getString("id"), rs.getString("full_name"), rs.getString("department"),
            rs.getString("job_position"), EmployeeStatus.valueOf(rs.getString("status")), rs.getLong("version"));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final int count;
    private final long seed;

    public EmployeeRepository(JdbcTemplate jdbc, TransactionTemplate tx,
                              @Value("${employee.count}") int count, @Value("${employee.seed}") long seed) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.count = count;
        this.seed = seed;
    }

    @PostConstruct
    void init() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS employee (
                    id VARCHAR(16) PRIMARY KEY,
                    full_name VARCHAR(200) NOT NULL,
                    department VARCHAR(200) NOT NULL,
                    job_position VARCHAR(100) NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    version BIGINT NOT NULL)""");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS outbox (
                    seq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                    event_id VARCHAR(64) NOT NULL,
                    payload VARCHAR(2000) NOT NULL,
                    relay_pending BOOLEAN NOT NULL)""");
        Long existing = jdbc.queryForObject("SELECT COUNT(*) FROM employee", Long.class);
        if (existing != null && existing == 0) {
            List<EmployeeRecord> seedData = SeedData.generate(count, seed);
            jdbc.batchUpdate("INSERT INTO employee VALUES (?, ?, ?, ?, ?, ?)", seedData, 500, (ps, e) -> {
                ps.setString(1, e.id());
                ps.setString(2, e.fullName());
                ps.setString(3, e.department());
                ps.setString(4, e.position());
                ps.setString(5, e.status().name());
                ps.setLong(6, e.version());
            });
            log.info("Реестр сотрудников заполнен: {} записей, seed={}", count, seed);
        }
    }

    public Optional<EmployeeRecord> find(String id) {
        return jdbc.query("SELECT * FROM employee WHERE id = ?", EMPLOYEE, id).stream().findFirst();
    }

    /**
     * Применяет кадровое событие: меняет запись реестра и пишет строку журнала в одной транзакции.
     *
     * @param relayPending нужно ли публиковать событие в брокер (только в режиме EVENTS)
     * @return событие с присвоенным порядковым номером либо пусто, если сотрудника нет
     */
    public Optional<EmployeeEvent> applyChange(String employeeId, EventType type, String department,
                                               String position, String traceId, boolean relayPending) {
        return tx.execute(status -> {
            List<EmployeeRecord> rows = jdbc.query("SELECT * FROM employee WHERE id = ? FOR UPDATE", EMPLOYEE,
                    employeeId);
            if (rows.isEmpty()) {
                return Optional.<EmployeeEvent>empty();
            }
            EmployeeRecord updated = ChangeCalculator.apply(rows.get(0), type, department, position);
            jdbc.update("UPDATE employee SET department = ?, job_position = ?, status = ?, version = ? WHERE id = ?",
                    updated.department(), updated.position(), updated.status().name(), updated.version(),
                    updated.id());
            EmployeeEvent event = new EmployeeEvent(UUID.randomUUID().toString(), 0L, type, updated.id(),
                    updated.fullName(), updated.department(), updated.position(), updated.status(),
                    updated.version(), traceId);
            String payload = EventJson.toJson(event);
            GeneratedKeyHolder keys = new GeneratedKeyHolder();
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO outbox (event_id, payload, relay_pending) VALUES (?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, event.eventId());
                ps.setString(2, payload);
                ps.setBoolean(3, relayPending);
                return ps;
            }, keys);
            long seq = keys.getKey().longValue();
            return Optional.of(event.withSeq(seq));
        });
    }

    /** Журнал изменений для потребителей, работающих опросом. */
    public List<EmployeeEvent> changesAfter(long afterSeq, int limit) {
        return jdbc.query("SELECT seq, payload FROM outbox WHERE seq > ? ORDER BY seq LIMIT ?",
                (rs, n) -> EventJson.fromJson(rs.getString("payload")).withSeq(rs.getLong("seq")), afterSeq, limit);
    }

    /** События, зафиксированные в режиме EVENTS, но ещё не подтверждённые брокером. */
    public List<EmployeeEvent> pendingRelay() {
        return jdbc.query("SELECT seq, payload FROM outbox WHERE relay_pending = TRUE ORDER BY seq",
                (rs, n) -> EventJson.fromJson(rs.getString("payload")).withSeq(rs.getLong("seq")));
    }

    public void markRelayed(long seq) {
        jdbc.update("UPDATE outbox SET relay_pending = FALSE WHERE seq = ?", seq);
    }

    public long maxSeq() {
        Long v = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) FROM outbox", Long.class);
        return v == null ? 0 : v;
    }

    public List<EmployeeRecord> snapshot() {
        return jdbc.query("SELECT * FROM employee ORDER BY id", EMPLOYEE);
    }

    /** Отпечаток состояния реестра для проверки согласованности: идентификатор -> «версия:статус». */
    public Map<String, String> versions() {
        Map<String, String> result = new LinkedHashMap<>();
        jdbc.query("SELECT id, version, status FROM employee ORDER BY id", rs -> {
            result.put(rs.getString(1), rs.getLong(2) + ":" + rs.getString(3));
        });
        return result;
    }
}
