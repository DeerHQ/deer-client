package deer.client.db.jobs;

import java.util.List;

/** La definizione di un job: ciò che il modulo legge e salva. */
public record JobSpec(String name, String owner, String category, String description, boolean enabled, int startStep,
        List<JobStep> steps, List<JobSchedule> schedules) {

    /** Copia le liste. */
    public JobSpec {
        name = name == null ? "" : name;
        owner = owner == null ? "" : owner;
        category = category == null ? "" : category;
        description = description == null ? "" : description;
        startStep = Math.max(1, startStep);
        steps = steps == null ? List.of() : List.copyOf(steps);
        schedules = schedules == null ? List.of() : List.copyOf(schedules);
    }
}
