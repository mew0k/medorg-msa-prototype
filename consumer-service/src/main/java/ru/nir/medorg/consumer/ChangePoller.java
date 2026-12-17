package ru.nir.medorg.consumer;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import ru.nir.medorg.common.EmployeeEvent;
import ru.nir.medorg.common.EventJson;

/**
 * Базовый вариант «периодический опрос»: потребитель раз в интервал забирает у сервиса сотрудников
 * изменения, появившиеся после последнего обработанного номера. Номер хранится в базе сервиса,
 * поэтому после простоя потребитель дочитывает пропущенное.
 */
@Component
public class ChangePoller {

    private static final Logger log = LoggerFactory.getLogger(ChangePoller.class);
    private static final int PAGE = 500;

    private final RestClient client;
    private final ProjectionRepository repository;
    private final EventApplier applier;
    private final String service;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "change-poller");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> task;

    public ChangePoller(RestClient.Builder builder, ProjectionRepository repository, EventApplier applier,
                        @Value("${consumer.master-url}") String masterUrl,
                        @Value("${consumer.name}") String service) {
        this.client = builder.baseUrl(masterUrl).build();
        this.repository = repository;
        this.applier = applier;
        this.service = service;
    }

    public synchronized void start(long intervalMs) {
        stop();
        // случайная начальная фаза: потребители не опрашивают сервис одновременно
        long phase = ThreadLocalRandom.current().nextLong(intervalMs);
        task = scheduler.scheduleWithFixedDelay(this::pollOnce, phase, intervalMs, TimeUnit.MILLISECONDS);
    }

    public synchronized void stop() {
        if (task != null) {
            task.cancel(false);
            task = null;
        }
    }

    void pollOnce() {
        try {
            long last = repository.lastSeq();
            while (true) {
                String json = client.get()
                        .uri("/employees/changes?afterSeq={seq}&limit={limit}", last, PAGE)
                        .retrieve()
                        .body(String.class);
                List<EmployeeEvent> events = EventJson.listFromJson(json);
                for (EmployeeEvent event : events) {
                    applier.apply(event, ConsumerMode.POLL);
                    last = event.seq();
                }
                if (!events.isEmpty()) {
                    repository.saveLastSeq(last);
                }
                if (events.size() < PAGE) {
                    return;
                }
            }
        } catch (Exception e) {
            log.debug("[{}] опрос не удался, повтор в следующем интервале: {}", service, e.getMessage());
        }
    }
}
