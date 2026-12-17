package ru.nir.medorg.common;

import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/** Сериализация событий в JSON: одинаковая для брокера, REST и журнала изменений. */
public final class EventJson {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private EventJson() {
    }

    public static String toJson(EmployeeEvent event) {
        return MAPPER.writeValueAsString(event);
    }

    public static EmployeeEvent fromJson(String json) {
        return MAPPER.readValue(json, EmployeeEvent.class);
    }

    public static List<EmployeeEvent> listFromJson(String json) {
        return List.of(MAPPER.readValue(json, EmployeeEvent[].class));
    }

    public static List<EmployeeRecord> recordsFromJson(String json) {
        return List.of(MAPPER.readValue(json, EmployeeRecord[].class));
    }
}
