package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.log.Logger;

public final class DeadLetteredRunCap {
    private static final Logger logger = Logger.logFor(DeadLetteredRunCap.class);
    private static final Configuration configuration = Configuration.getInstance();
    private static final ReentrantLock ENFORCING = new ReentrantLock();
    private static final Set<String> overCap = ConcurrentHashMap.newKeySet();
    private static final Comparator<DeadLetteredRun> OLDEST_FIRST = Comparator.comparingLong(DeadLetteredRun::diedAt)
            .thenComparing(DeadLetteredRun::runId);

    private DeadLetteredRunCap() {
    }

    private static final class DeadLetteredRun {
        private final String runId;
        private final List<String> recordIds = new ArrayList<>(1);
        private long diedAt;

        private DeadLetteredRun(String runId) {
            this.runId = runId;
        }

        private String runId() {
            return runId;
        }

        private long diedAt() {
            return diedAt;
        }
    }

    public static void afterDeadLettering(String projectName) {
        final var cap = cap();
        if (cap <= 0 || projectName == null) {
            return;
        }
        if (TriggerRunIndex.knownDeadIn(projectName) <= cap) {
            overCap.remove(projectName);
            return;
        }
        try {
            enforce(projectName);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warning("Interrupted while capping the dead-lettered trigger runs of " + projectName);
        } catch (IOException | RuntimeException e) {
            logger.warning("Failed to cap the dead-lettered trigger runs of " + projectName + ": " + e.getMessage());
        }
    }

    public static void forgetProject(String projectName) {
        overCap.remove(projectName);
    }

    public static int enforce(String projectName) throws IOException, InterruptedException {
        final var cap = cap();
        if (cap <= 0) {
            overCap.clear();
            return 0;
        }
        ENFORCING.lock();
        try {
            final var doomed = new ArrayList<String>();
            var dropped = 0;
            for (final var project : deadLetteredRunsByProject(projectName).entrySet()) {
                final var runs = project.getValue();
                if (runs.size() <= cap) {
                    overCap.remove(project.getKey());
                    continue;
                }
                final var oldest = new ArrayList<>(runs.values());
                oldest.sort(OLDEST_FIRST);
                final var excess = (int) (runs.size() - cap);
                for (final var run : oldest.subList(0, excess)) {
                    doomed.addAll(run.recordIds);
                }
                dropped += excess;
                if (overCap.add(project.getKey())) {
                    logger.warning("Project '" + project.getKey() + "' holds " + runs.size()
                            + " dead-lettered trigger runs, more than maxDeadLetteredRunsPerProject=" + cap
                            + "; deleting the oldest ones beyond the cap. Further deletions are not logged until it"
                            + " drops back under the cap.");
                }
            }
            if (!doomed.isEmpty()) {
                AdminOperationHelper.deleteTriggerRuns(doomed);
            }
            return dropped;
        } finally {
            ENFORCING.unlock();
        }
    }

    private static Map<String, Map<String, DeadLetteredRun>> deadLetteredRunsByProject(String projectName)
            throws IOException, InterruptedException {
        final var byProject = new HashMap<String, Map<String, DeadLetteredRun>>();
        for (final var summary : TriggerRunIndex.current()) {
            final var project = summary.projectName();
            if (!summary.isDead() || project == null || projectName != null && !projectName.equals(project)) {
                continue;
            }
            final var run = byProject.computeIfAbsent(project, _ -> new HashMap<>()).computeIfAbsent(summary.runId(),
                    DeadLetteredRun::new);
            run.recordIds.add(summary.recordId());
            run.diedAt = Math.max(run.diedAt, summary.diedAt());
        }
        return byProject;
    }

    private static long cap() {
        return configuration.longValue(ConfigKey.MAX_DEAD_LETTERED_RUNS_PER_PROJECT);
    }
}
