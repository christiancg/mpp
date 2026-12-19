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

final class TextMaintenance {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ResourceLocking rl = IocContainer.get(ResourceLocking.class);
    private static final Configuration configuration = Configuration.getInstance();

    private TextMaintenance() {
    }

    static List<DeferredFold> maintain(String projectName, String collName, String indexName, Collection<String> ids,
            Map<String, DbEntry> byId, Map<String, List<IndexedValue>> priors, HeldTypeLists held,
            CanonicalIds canonicalIds) throws IOException, InterruptedException {
        final var budget = configuration.getTransactionLockTimeoutMs();
        if (!rl.tryLockIndex(projectName, collName, indexName, budget)) {
            throw new IndexLockBusyException(Cache.getCollectionIdentifier(projectName, collName)
                    + Globals.COLL_IDENTIFIER_SEPARATOR + indexName, budget);
        }
        var flushed = false;
        try {
            final var batch = TextIndexBatch.open(projectName, collName, indexName, ids, priors, held, canonicalIds);
            final var valueReader = IndexedValue.keyReader(indexName);
            for (final var id : ids) {
                final var doc = byId.get(id);
                batch.apply(id, doc == null ? null : valueReader.apply(doc.getData()));
            }
            final var folds = batch.flushLeavingFolds();
            if (held != null) {
                held.chunkFlushed();
            }
            flushed = true;
            return folds;
        } finally {
            if (!flushed) {
                cache.evictFieldIndexAllTypes(projectName, collName, indexName);
                if (held != null) {
                    held.clear();
                }
            }
            rl.releaseIndex(projectName, collName, indexName);
        }
    }
}
