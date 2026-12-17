package ru.nir.medorg.common;

import java.time.Instant;

/** Время в микросекундах от начала эпохи. Все сервисы стенда работают на одном узле и делят одни часы. */
public final class Micros {

    private Micros() {
    }

    public static long now() {
        Instant t = Instant.now();
        return t.getEpochSecond() * 1_000_000L + t.getNano() / 1_000L;
    }
}
