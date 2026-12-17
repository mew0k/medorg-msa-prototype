package ru.nir.medorg.employee;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import ru.nir.medorg.common.EmployeeEvent;
import ru.nir.medorg.common.EventJson;

/**
 * Базовый вариант «точечная интеграция»: сервис сотрудников сам вызывает каждого потребителя по REST
 * и ждёт ответа. Повторной доставки нет: если потребитель недоступен, изменение для него теряется.
 */
@Component
public class SyncFanout {

    private static final Logger log = LoggerFactory.getLogger(SyncFanout.class);

    private final RestClient client;

    public SyncFanout(RestClient.Builder builder) {
        this.client = builder.build();
    }

    /** @return число потребителей, до которых изменение не дошло */
    public int deliver(EmployeeEvent event, List<String> targets) {
        String json = EventJson.toJson(event);
        int failed = 0;
        for (String target : targets) {
            try {
                client.post()
                        .uri(target + "/internal/employee-events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Trace-Id", event.traceId())
                        .body(json)
                        .retrieve()
                        .toBodilessEntity();
            } catch (Exception e) {
                failed++;
                log.debug("Потребитель {} не принял событие {}: {}", target, event.seq(), e.getMessage());
            }
        }
        return failed;
    }
}
