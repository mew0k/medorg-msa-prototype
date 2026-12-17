package ru.nir.medorg.consumer;

import org.springframework.stereotype.Component;
import ru.nir.medorg.common.EmployeeEvent;
import ru.nir.medorg.common.Micros;

/** Единая точка применения события: ею пользуются все три способа получения изменений. */
@Component
public class EventApplier {

    private final ProjectionRepository repository;
    private final AppliedLog appliedLog;
    /** Искусственная задержка обработки для моделирования деградации сервиса, мс. */
    private volatile long delayMs;

    public EventApplier(ProjectionRepository repository, AppliedLog appliedLog) {
        this.repository = repository;
        this.appliedLog = appliedLog;
    }

    public void setDelayMs(long delayMs) {
        this.delayMs = Math.max(0, delayMs);
    }

    public long delayMs() {
        return delayMs;
    }

    public ProjectionRepository.ApplyResult apply(EmployeeEvent event, ConsumerMode source) {
        long delay = delayMs;
        if (delay > 0) {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        ProjectionRepository.ApplyResult result = repository.apply(event);
        appliedLog.add(new AppliedLog.Entry(event.eventId(), event.seq(), Micros.now(), source.name(),
                result == ProjectionRepository.ApplyResult.APPLIED));
        return result;
    }
}
