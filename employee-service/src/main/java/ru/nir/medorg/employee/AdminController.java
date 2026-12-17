package ru.nir.medorg.employee;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import ru.nir.medorg.common.EmployeeRecord;

/** Служебные операции стенда: переключение способа распространения, выгрузка замеров, сверка состояния. */
@RestController
public class AdminController {

    public record ModeRequest(PropagationMode mode, List<String> targets) {
    }

    private final EmployeeRepository repository;
    private final PropagationSettings settings;
    private final OutboxRelay relay;
    private final WriteStats stats;

    public AdminController(EmployeeRepository repository, PropagationSettings settings, OutboxRelay relay,
                           WriteStats stats) {
        this.repository = repository;
        this.settings = settings;
        this.relay = relay;
        this.stats = stats;
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "UP", "service", "employee-service");
    }

    @GetMapping("/admin/state")
    Map<String, Object> state() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", settings.mode().name());
        result.put("targets", settings.syncTargets());
        result.put("maxSeq", repository.maxSeq());
        result.put("relayBacklog", relay.backlog());
        return result;
    }

    @PostMapping("/admin/mode")
    Map<String, Object> mode(@RequestBody ModeRequest request) {
        settings.set(request.mode(), request.targets());
        return state();
    }

    /** Выгружает и очищает журнал операций записи. */
    @GetMapping("/admin/stats")
    List<WriteStats.Entry> stats() {
        return stats.drain();
    }

    @GetMapping("/admin/versions")
    Map<String, String> versions() {
        return repository.versions();
    }

    /** Полный снимок реестра: нужен только для принудительной сверки потребителя после серии с потерями. */
    @GetMapping("/admin/snapshot")
    List<EmployeeRecord> snapshot() {
        return repository.snapshot();
    }
}
