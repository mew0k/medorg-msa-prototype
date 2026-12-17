package ru.nir.medorg.broker;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.artemis.autoconfigure.ArtemisConfigurationCustomizer;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Брокер сообщений контура. Отдельный процесс: отказ любого прикладного сервиса его не затрагивает.
 * Встроенный Artemis по умолчанию доступен только внутри JVM, поэтому добавляется сетевой вход.
 */
@SpringBootApplication
@RestController
public class BrokerApplication {

    public static void main(String[] args) {
        SpringApplication.run(BrokerApplication.class, args);
    }

    @Bean
    ArtemisConfigurationCustomizer networkAcceptor(@Value("${broker.port:61616}") int port) {
        return configuration -> {
            try {
                configuration.addAcceptorConfiguration("netty", "tcp://0.0.0.0:" + port);
            } catch (Exception e) {
                throw new IllegalStateException("Не удалось открыть сетевой вход брокера", e);
            }
        };
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "UP", "service", "broker");
    }
}
