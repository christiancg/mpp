package org.ccg.mpp.ops.debug;

import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ScriptRun;
import org.ccg.mpp.ops.auth.AuthorizationChecker;

final class DebugAuthority {
    private static final Cache cache = IocContainer.get(Cache.class);

    private DebugAuthority() {
    }

    static boolean mayDebug(String debuggingUser, ScriptRun run) {
        if (debuggingUser == null) {
            return false;
        }
        if (debuggingUser.equals(run.username())) {
            return true;
        }
        return AuthorizationChecker.ownsOrAdministers(cache.getAdminUserEntry(debuggingUser), run.project());
    }

    static boolean lacksManage(String user, String project) {
        return !AuthorizationChecker.mayReadProcedureSource(cache.getAdminUserEntry(user), project);
    }
}
