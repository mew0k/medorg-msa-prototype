package ru.nir.medorg.consumer;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Управляет способом получения изменений: подписка на события, приём синхронных вызовов или опрос. */
@Component
public class IntakeManager {

    private static final Logger log = LoggerFactory.getLogger(IntakeManager.class);

    private final EventSubscriber subscriber;
    private final ChangePoller poller;
    private final ProjectionRepository repository;
    private final String service;
    private volatile ConsumerMode mode;
    private volatile long pollIntervalMs;

    public IntakeManager(EventSubscriber subscriber, ChangePoller poller, ProjectionRepository repository,
                         @Value("${consumer.name}") String service,
                         @Value("${consumer.mode}") ConsumerMode mode,
                         @Value("${consumer.poll-interval-ms}") long pollIntervalMs) {
        this.subscriber = subscriber;
        this.poller = poller;
        this.repository = repository;
        this.service = service;
        this.mode = mode;
        this.pollIntervalMs = pollIntervalMs;
    }

    /** После старта сервис продолжает работу в заданном режиме; накопленные события брокер отдаёт сам. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() throws Exception {
        activate(mode, pollIntervalMs);
        log.info("[{}] готов, режим {}", service, mode);
    }

    public synchronized void switchTo(ConsumerMode newMode, long newIntervalMs, Long afterSeq) throws Exception {
        // выход из режима EVENTS снимает подписку: брокер не копит события для выведенного сервиса
        subscriber.stop(true);
        poller.stop();
        if (afterSeq != null) {
            repository.saveLastSeq(afterSeq);
        }
        activate(newMode, newIntervalMs);
        this.mode = newMode;
        this.pollIntervalMs = newIntervalMs;
    }

    private void activate(ConsumerMode target, long intervalMs) throws Exception {
        switch (target) {
            case EVENTS -> subscriber.start();
            case POLL -> poller.start(intervalMs);
            case PUSH, OFF -> { }
        }
    }

    @PreDestroy
    void shutdown() {
        subscriber.stop(false);
        poller.stop();
    }

    public ConsumerMode mode() {
        return mode;
    }

    public long pollIntervalMs() {
        return pollIntervalMs;
    }
}
