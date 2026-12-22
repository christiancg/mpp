package org.ccg.mpp.ops.resource;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.simplejs.host.ServiceLimits;
import org.ccg.mpp.simplejs.host.TurnGate;

final class ProjectTurnGate implements TurnGate {
    private static final long PARK_STEP_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    private static final ProjectServiceCpu serviceCpu = IocContainer.get(ProjectServiceCpu.class);
    private static final ProjectQuotas projectQuotas = IocContainer.get(ProjectQuotas.class);

    private final String projectName;
    private final ProjectServiceCpu.Window window;
    private final ProjectQuotas quotas;
    private final BooleanSupplier released;

    ProjectTurnGate(String projectName, ProjectServiceCpu.Window window, ProjectQuotas quotas,
            BooleanSupplier released) {
        this.projectName = projectName;
        this.window = window;
        this.quotas = quotas;
        this.released = released;
    }

    static ServiceLimits gating(String projectName, ServiceLimits limits, BooleanSupplier released) {
        return limits
                .withGate(new ProjectTurnGate(projectName, serviceCpu.windowOf(projectName), projectQuotas, released));
    }

    @Override
    public void beforeTurn() {
        var pause = pauseNanos();
        if (pause == 0L) {
            return;
        }
        window.throttled();
        while (pause > 0L && !released.getAsBoolean() && !Thread.currentThread().isInterrupted()) {
            LockSupport.parkNanos(Math.min(pause, PARK_STEP_NANOS));
            pause = pauseNanos();
        }
    }

    @Override
    public void afterTurn(long instructions) {
        window.turnEnded(instructions);
    }

    private long pauseNanos() {
        if (released.getAsBoolean()) {
            return 0L;
        }
        return window.pauseNanos(quotas.limitOf(projectName, ProjectQuota.SERVICE_INSTRUCTIONS_PER_SECOND));
    }
}
