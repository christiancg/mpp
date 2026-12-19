package org.ccg.mpp.ops.index;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ex.IndexLockBusyException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.utils.TextIndexName;

public final class FieldMaintenance {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ResourceLocking rl = IocContainer.get(ResourceLocking.class);
    private static final Configuration configuration = Configuration.getInstance();

    private FieldMaintenance() {
    }

    public static List<DeferredFold> maintain(String projectName, String collName, String fieldName,
            Collection<String> ids, Map<String, DbEntry> byId, Map<String, List<IndexedValue>> priors,
            CanonicalIds canonicalIds) throws IOException, InterruptedException {
        return maintain(projectName, collName, fieldName, ids, byId, priors, null, canonicalIds);
    }

    static List<DeferredFold> maintain(String projectName, String collName, String fieldName, Collection<String> ids,
            Map<String, DbEntry> byId, Map<String, List<IndexedValue>> priors, HeldTypeLists held,
            CanonicalIds canonicalIds) throws IOException, InterruptedException {
        if (TextIndexName.isText(fieldName)) {
            return TextMaintenance.maintain(projectName, collName, fieldName, ids, byId, priors, held, canonicalIds);
        }
        final var budget = configuration.getTransactionLockTimeoutMs();
        if (!rl.tryLockIndex(projectName, collName, fieldName, budget)) {
            throw new IndexLockBusyException(Cache.getCollectionIdentifier(projectName, collName)
                    + Globals.COLL_IDENTIFIER_SEPARATOR + fieldName, budget);
        }
        var flushed = false;
        try {
            final var batch = FieldIndexBatch.open(projectName, collName, fieldName, ids, priors, held, canonicalIds);
            final var keyReader = IndexedValue.keyReader(fieldName);
            for (var id : ids) {
                final var doc = byId.get(id);
                batch.apply(id, doc == null ? null : keyReader.apply(doc.getData()));
            }
            final var folds = batch.flushLeavingFolds();
            if (held != null) {
                held.chunkFlushed();
            }
            flushed = true;
            return folds;
        } finally {
            if (!flushed) {
                cache.evictFieldIndexAllTypes(projectName, collName, fieldName);
                if (held != null) {
                    held.clear();
                }
            }
            rl.releaseIndex(projectName, collName, fieldName);
        }
    }
}
