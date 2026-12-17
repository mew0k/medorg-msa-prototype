package ru.nir.medorg.consumer;

import jakarta.annotation.PostConstruct;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import ru.nir.medorg.common.EmployeeEvent;
import ru.nir.medorg.common.EmployeeRecord;
import ru.nir.medorg.common.SeedData;

/**
 * Локальная проекция реестра сотрудников в хранилище сервиса-потребителя.
 * Первичных данных о сотрудниках сервис не ведёт: проекция меняется только кадровыми событиями.
 */
@Repository
public class ProjectionRepository {

    private static final Logger log = LoggerFactory.getLogger(ProjectionRepository.class);

    public enum ApplyResult {
        /** Событие применено. */
        APPLIED,
        /** Событие устарело или пришло повторно — пропущено (идемпотентность). */
        STALE
    }

    public record Access(String employeeId, boolean granted, String scope, long version) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String service;
    private final int count;
    private final long seed;

    public ProjectionRepository(JdbcTemplate jdbc, TransactionTemplate tx,
                                @Value("${consumer.name}") String service,
                                @Value("${consumer.count}") int count, @Value("${consumer.seed}") long seed) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.service = service;
        this.count = count;
        this.seed = seed;
    }

    @PostConstruct
    void init() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS projection (
                    employee_id VARCHAR(16) PRIMARY KEY,
                    department VARCHAR(200) NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    version BIGINT NOT NULL,
                    access_granted BOOLEAN NOT NULL,
                    access_scope VARCHAR(300) NOT NULL)""");
        jdbc.execute("CREATE TABLE IF NOT EXISTS sync_state (k VARCHAR(32) PRIMARY KEY, v BIGINT NOT NULL)");
        Long existing = jdbc.queryForObject("SELECT COUNT(*) FROM projection", Long.class);
        if (existing != null && existing == 0) {
            insertAll(SeedData.generate(count, seed));
            log.info("[{}] проекция заполнена начальным состоянием: {} записей", service, count);
        }
    }

    private void insertAll(List<EmployeeRecord> records) {
        jdbc.batchUpdate("INSERT INTO projection VALUES (?, ?, ?, ?, ?, ?)", records, 500, (ps, e) -> {
            AccessPolicy.Decision d = AccessPolicy.decide(service, e.status(), e.department());
            ps.setString(1, e.id());
            ps.setString(2, e.department());
            ps.setString(3, e.status().name());
            ps.setLong(4, e.version());
            ps.setBoolean(5, d.granted());
            ps.setString(6, d.scope());
        });
    }

    /** Применяет событие, если его версия новее сохранённой. Повтор и устаревшее событие безопасны. */
    public ApplyResult apply(EmployeeEvent event) {
        return tx.execute(status -> {
            List<Long> stored = jdbc.queryForList(
                    "SELECT version FROM projection WHERE employee_id = ? FOR UPDATE", Long.class, event.employeeId());
            AccessPolicy.Decision d = AccessPolicy.decide(service, event.status(), event.department());
            if (stored.isEmpty()) {
                jdbc.update("INSERT INTO projection VALUES (?, ?, ?, ?, ?, ?)", event.employeeId(),
                        event.department(), event.status().name(), event.version(), d.granted(), d.scope());
                return ApplyResult.APPLIED;
            }
            if (!VersionRule.isNewer(stored.get(0), event.version())) {
                return ApplyResult.STALE;
            }
            jdbc.update("""
                    UPDATE projection SET department = ?, status = ?, version = ?, access_granted = ?,
                    access_scope = ? WHERE employee_id = ?""", event.department(), event.status().name(),
                    event.version(), d.granted(), d.scope(), event.employeeId());
            return ApplyResult.APPLIED;
        });
    }

    public Optional<Access> access(String employeeId) {
        return jdbc.query("SELECT employee_id, access_granted, access_scope, version FROM projection WHERE employee_id = ?",
                (rs, n) -> new Access(rs.getString(1), rs.getBoolean(2), rs.getString(3), rs.getLong(4)),
                employeeId).stream().findFirst();
    }

    public long lastSeq() {
        List<Long> v = jdbc.queryForList("SELECT v FROM sync_state WHERE k = 'lastSeq'", Long.class);
        return v.isEmpty() ? 0L : v.get(0);
    }

    public void saveLastSeq(long seq) {
        jdbc.update("MERGE INTO sync_state (k, v) KEY (k) VALUES ('lastSeq', ?)", seq);
    }

    public Map<String, String> versions() {
        Map<String, String> result = new LinkedHashMap<>();
        jdbc.query("SELECT employee_id, version, status FROM projection ORDER BY employee_id", rs -> {
            result.put(rs.getString(1), rs.getLong(2) + ":" + rs.getString(3));
        });
        return result;
    }

    /** Полная сверка с реестром: заменяет проекцию снимком сервиса сотрудников. */
    public void replaceAll(List<EmployeeRecord> snapshot) {
        tx.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM projection");
            insertAll(snapshot);
        });
    }
}
