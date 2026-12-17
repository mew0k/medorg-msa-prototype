package ru.nir.medorg.employee;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Текущий способ распространения изменений. Переключается на лету, чтобы серии шли на прогретых JVM. */
@Component
public class PropagationSettings {

    private volatile PropagationMode mode;
    private volatile List<String> syncTargets = List.of();

    public PropagationSettings(@Value("${employee.mode}") PropagationMode mode) {
        this.mode = mode;
    }

    public PropagationMode mode() {
        return mode;
    }

    public List<String> syncTargets() {
        return syncTargets;
    }

    public void set(PropagationMode newMode, List<String> targets) {
        this.syncTargets = targets == null ? List.of() : List.copyOf(targets);
        this.mode = newMode;
    }
}
