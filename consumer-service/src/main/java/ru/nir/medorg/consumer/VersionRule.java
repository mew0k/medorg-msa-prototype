package ru.nir.medorg.consumer;

/** Правило идемпотентности потребителя: событие применяется, только если его версия строго новее. */
public final class VersionRule {

    private VersionRule() {
    }

    public static boolean isNewer(long storedVersion, long eventVersion) {
        return eventVersion > storedVersion;
    }
}
