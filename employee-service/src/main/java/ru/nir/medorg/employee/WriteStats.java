package ru.nir.medorg.employee;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Журнал операций записи для обработки результатов эксперимента. */
@Component
public class WriteStats {

    /**
     * @param eventId         идентификатор события
     * @param seq             порядковый номер в журнале изменений
     * @param committedMicros момент фиксации локальной транзакции
     * @param handlerMicros   полная длительность обработки запроса на сервере
     * @param failedTargets   число потребителей, не принявших изменение (только режим SYNC)
     */
    public record Entry(String eventId, long seq, long committedMicros, long handlerMicros, int failedTargets) {
    }

    private final List<Entry> entries = new ArrayList<>(1 << 16);

    public synchronized void add(Entry entry) {
        entries.add(entry);
    }

    public synchronized List<Entry> drain() {
        List<Entry> copy = new ArrayList<>(entries);
        entries.clear();
        return copy;
    }
}
