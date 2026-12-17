package ru.nir.medorg.consumer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Сервис-потребитель кадровых событий. Один код запускается пятью экземплярами с разными именами:
 * portal (корпоративный портал), acs (СКУД), directory (телефонный справочник), helpdesk и accounting (учёт).
 * У каждого экземпляра своё хранилище и своя политика доступа.
 */
@SpringBootApplication
public class ConsumerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ConsumerApplication.class, args);
    }
}
