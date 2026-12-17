package ru.nir.medorg.employee;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.stereotype.Component;
import ru.nir.medorg.common.EmployeeEvent;
import ru.nir.medorg.common.EventJson;

/**
 * Публикация событий из журнала изменений в брокер (паттерн Transactional Outbox).
 *
 * <p>Запрос на запись не ждёт брокера: он фиксирует локальную транзакцию и кладёт событие в очередь
 * публикации. Отдельный поток отправляет события строго по порядку и снимает с них отметку
 * «ожидает публикации» только после подтверждения брокера. Если брокер недоступен, поток повторяет
 * попытку, а запись в реестр продолжает работать; после перезапуска сервиса неотправленные события
 * дочитываются из журнала.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final EmployeeRepository repository;
    private final JmsTemplate jms;
    private final String topic;
    private final BlockingQueue<EmployeeEvent> queue = new LinkedBlockingQueue<>();
    private volatile boolean running = true;
    private Thread worker;

    public OutboxRelay(EmployeeRepository repository, JmsTemplate jms, @Value("${employee.topic}") String topic) {
        this.repository = repository;
        this.jms = jms;
        this.topic = topic;
    }

    @PostConstruct
    void start() {
        queue.addAll(repository.pendingRelay());
        worker = new Thread(this::run, "outbox-relay");
        worker.setDaemon(true);
        worker.start();
    }

    @PreDestroy
    void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
    }

    /** Вызывается после фиксации транзакции записи. */
    public void enqueue(EmployeeEvent event) {
        queue.add(event);
    }

    public int backlog() {
        return queue.size();
    }

    private void run() {
        while (running) {
            EmployeeEvent event;
            try {
                event = queue.take();
            } catch (InterruptedException e) {
                return;
            }
            publishWithRetry(event);
        }
    }

    private void publishWithRetry(EmployeeEvent event) {
        while (running) {
            try {
                jms.convertAndSend(topic, EventJson.toJson(event));
                repository.markRelayed(event.seq());
                return;
            } catch (Exception e) {
                log.warn("Брокер недоступен, событие {} будет отправлено повторно: {}", event.seq(), e.getMessage());
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
    }
}
