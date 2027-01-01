package deer.client.app;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.JobRun;
import deer.client.db.jobs.JobSchedule;
import deer.client.db.jobs.JobSpec;
import deer.client.db.jobs.JobText;
import deer.client.db.jobs.ServerJob;
import deer.client.db.jobs.ServerJobs;
import java.sql.Connection;
import java.time.ZonedDateTime;
import java.util.List;

/** Un motore con un solo job, per la prova della finestra. */
final class FakeJobs implements ServerJobs {
    @Override
    public List<Explanation> notices(Connection c) {
        return List.of(JobText.SERVICE_STOPPED.text());
    }

    @Override
    public List<ServerJob> list(Connection c) {
        return List.of(new ServerJob("notturno", "dbo", "Manutenzione", false, false, ServerJob.Outcome.FAILED,
                ZonedDateTime.now(), null, null, 2, List.of(JobText.DISABLED.text())));
    }

    @Override
    public List<JobRun> history(Connection c, ServerJob job) {
        return List.of();
    }

    @Override
    public Options options(Connection c) {
        return new Options(List.of("TSQL"), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(JobSchedule.Kind.DAILY), true, false);
    }

    @Override
    public JobSpec read(Connection c, ServerJob job) {
        return new JobSpec(job.name(), job.owner(), job.category(), "", job.enabled(), 1, List.of(), List.of());
    }

    @Override
    public String script(Connection c, ServerJob job) {
        return "";
    }

    @Override
    public List<ZonedDateTime> nextRuns(Connection c, JobSchedule schedule, int count) {
        return List.of();
    }

    @Override
    public List<AdminStatement> setEnabled(ServerJob job, boolean enabled) {
        return List.of();
    }

    @Override
    public List<AdminStatement> start(ServerJob job, String step) {
        return List.of();
    }

    @Override
    public List<AdminStatement> stop(ServerJob job, boolean force) {
        return List.of();
    }

    @Override
    public List<AdminStatement> delete(ServerJob job) {
        return List.of();
    }

    @Override
    public List<AdminStatement> save(JobSpec current, JobSpec wanted) {
        return List.of();
    }
}
