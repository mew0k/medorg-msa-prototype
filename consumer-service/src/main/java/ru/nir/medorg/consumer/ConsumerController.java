package ru.nir.medorg.consumer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import ru.nir.medorg.common.EventJson;

@RestController
public class ConsumerController {

    public record ModeRequest(ConsumerMode mode, Long pollIntervalMs, Long afterSeq) {
    }

    public record FaultRequest(long delayMs) {
    }

    private final ProjectionRepository repository;
    private final EventApplier applier;
    private final AppliedLog appliedLog;
    private final IntakeManager intake;
    private final RestClient master;
    private final String service;

    public ConsumerController(ProjectionRepository repository, EventApplier applier, AppliedLog appliedLog,
                              IntakeManager intake, RestClient.Builder builder,
                              @Value("${consumer.master-url}") String masterUrl,
                              @Value("${consumer.name}") String service) {
        this.repository = repository;
        this.applier = applier;
        this.appliedLog = appliedLog;
        this.intake = intake;
        this.master = builder.baseUrl(masterUrl).build();
        this.service = service;
    }

    /** Прикладное чтение: выдан ли сотруднику доступ в этом сервисе. */
    @GetMapping("/access/{employeeId}")
    ResponseEntity<ProjectionRepository.Access> access(@PathVariable String employeeId) {
        return repository.access(employeeId).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Приём изменения синхронным вызовом от сервиса сотрудников (базовый вариант «точечная интеграция»). */
    @PostMapping("/internal/employee-events")
    Map<String, String> push(@RequestBody String json) {
        ProjectionRepository.ApplyResult result = applier.apply(EventJson.fromJson(json), ConsumerMode.PUSH);
        return Map.of("result", result.name());
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "UP", "service", service);
    }

    @GetMapping("/admin/state")
    Map<String, Object> state() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("service", service);
        result.put("mode", intake.mode().name());
        result.put("pollIntervalMs", intake.pollIntervalMs());
        result.put("lastSeq", repository.lastSeq());
        result.put("delayMs", applier.delayMs());
        result.put("appliedInLog", appliedLog.size());
        return result;
    }

    @PostMapping("/admin/mode")
    Map<String, Object> mode(@RequestBody ModeRequest request) throws Exception {
        long interval = request.pollIntervalMs() == null ? intake.pollIntervalMs() : request.pollIntervalMs();
        intake.switchTo(request.mode(), interval, request.afterSeq());
        return state();
    }

    /** Внесение неисправности: искусственная задержка обработки каждого события. */
    @PostMapping("/admin/fault")
    Map<String, Object> fault(@RequestBody FaultRequest request) {
        applier.setDelayMs(request.delayMs());
        return state();
    }

    /** Выгружает и очищает журнал применённых событий. */
    @GetMapping("/admin/applied")
    List<AppliedLog.Entry> applied() {
        return appliedLog.drain();
    }

    @GetMapping("/admin/versions")
    Map<String, String> versions() {
        return repository.versions();
    }

    /** Принудительная сверка: проекция заменяется снимком реестра (после серий с потерей изменений). */
    @PostMapping("/admin/resync")
    Map<String, Object> resync() {
        String json = master.get().uri("/admin/snapshot").retrieve().body(String.class);
        repository.replaceAll(EventJson.recordsFromJson(json));
        return state();
    }
}
