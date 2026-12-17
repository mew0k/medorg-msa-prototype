package ru.nir.medorg.employee;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.nir.medorg.common.EmployeeEvent;
import ru.nir.medorg.common.EmployeeRecord;
import ru.nir.medorg.common.EventType;
import ru.nir.medorg.common.Micros;

@RestController
public class EmployeeController {

    public record ChangeRequest(EventType type, String department, String position) {
    }

    private final EmployeeRepository repository;
    private final PropagationSettings settings;
    private final OutboxRelay relay;
    private final SyncFanout fanout;
    private final WriteStats stats;

    public EmployeeController(EmployeeRepository repository, PropagationSettings settings, OutboxRelay relay,
                              SyncFanout fanout, WriteStats stats) {
        this.repository = repository;
        this.settings = settings;
        this.relay = relay;
        this.fanout = fanout;
        this.stats = stats;
    }

    /** Синхронный контур чтения: справочные данные о сотруднике по запросу. */
    @GetMapping("/employees/{id}")
    ResponseEntity<EmployeeRecord> get(@PathVariable String id) {
        return repository.find(id).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Кадровое событие: приём, перевод, увольнение. */
    @PostMapping("/employees/{id}/events")
    ResponseEntity<Map<String, Object>> change(@PathVariable String id, @RequestBody ChangeRequest request,
                                               @RequestHeader(value = "X-Trace-Id", required = false) String trace) {
        long started = System.nanoTime();
        String traceId = trace == null || trace.isBlank() ? UUID.randomUUID().toString() : trace;
        PropagationMode mode = settings.mode();

        Optional<EmployeeEvent> result = repository.applyChange(id, request.type(), request.department(),
                request.position(), traceId, mode == PropagationMode.EVENTS);
        if (result.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        EmployeeEvent event = result.get();
        long committed = Micros.now();

        int failed = 0;
        switch (mode) {
            case EVENTS -> relay.enqueue(event);                             // запрос брокера не ждёт
            case SYNC -> failed = fanout.deliver(event, settings.syncTargets()); // запрос ждёт всех потребителей
            case POLL -> { }                                                 // потребители заберут сами
        }

        stats.add(new WriteStats.Entry(event.eventId(), event.seq(), committed,
                (System.nanoTime() - started) / 1_000L, failed));
        return ResponseEntity.ok(Map.of(
                "eventId", event.eventId(),
                "seq", event.seq(),
                "version", event.version(),
                "status", event.status().name()));
    }

    /** Журнал изменений для потребителей, работающих периодическим опросом. */
    @GetMapping("/employees/changes")
    List<EmployeeEvent> changes(@RequestParam(defaultValue = "0") long afterSeq,
                                @RequestParam(defaultValue = "500") int limit) {
        return repository.changesAfter(afterSeq, Math.min(limit, 2000));
    }
}
