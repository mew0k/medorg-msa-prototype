package ru.nir.medorg.consumer;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Журнал применённых событий для обработки результатов эксперимента. */
@Component
public class AppliedLog {

    /**
     * @param eventId       идентификатор события
     * @param seq           порядковый номер события в журнале сервиса сотрудников
     * @param appliedMicros момент фиксации локальной транзакции потребителя
     * @param source        каким способом событие получено
     * @param applied       false, если событие пропущено как устаревшее или повторное
     */
    public record Entry(String eventId, long seq, long appliedMicros, String source, boolean applied) {
    }

    private final List<Entry> entries = new ArrayList<>(1 << 16);

    public synchronized void add(Entry entry) {
        entries.add(entry);
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized List<Entry> drain() {
        List<Entry> copy = new ArrayList<>(entries);
        entries.clear();
        return copy;
    }
}
