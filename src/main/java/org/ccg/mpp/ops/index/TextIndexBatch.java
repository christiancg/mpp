package org.ccg.mpp.ops.index;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.FieldIndexLookup;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.fault.FaultInjector;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.ioc.IocContainer;

final class TextIndexBatch {
    private static final FaultInjector faultInjector = IocContainer.get(FaultInjector.class);

    private final String projectName;
    private final String collName;
    private final Collection<String> batchIds;
    private final Map<String, List<IndexedValue>> priors;
    private final FieldIndexSlot slot;
    private FieldIndexLookup heldWords;
    private boolean attached;

    private TextIndexBatch(String projectName, String collName, String indexName, Collection<String> batchIds,
            Map<String, List<IndexedValue>> priors, HeldTypeLists held, CanonicalIds canonicalIds) {
        this.projectName = projectName;
        this.collName = collName;
        this.batchIds = batchIds;
        this.priors = priors;
        this.slot = FieldIndexSlot.scalar(projectName, collName, indexName, String.class, held, canonicalIds);
    }

    static TextIndexBatch open(String projectName, String collName, String indexName, Collection<String> batchIds,
            Map<String, List<IndexedValue>> priors, HeldTypeLists held, CanonicalIds canonicalIds) {
        return new TextIndexBatch(projectName, collName, indexName, batchIds, priors, held, canonicalIds);
    }

    void apply(String id, JsonBaseElement currentValue) throws IOException {
        attach();
        final var current = IndexedValue.wordsOf(currentValue);
        final var priorWords = priorsOf(id);
        final Set<String> added;
        final Set<String> removed;
        if (priorWords != null) {
            added = minus(current, priorWords.common());
            removed = minus(priorWords.any(), current);
        } else {
            final var held = heldWordsOf(id);
            added = minus(current, held);
            removed = minus(held, current);
        }
        for (final var word : removed) {
            remove(id, word);
        }
        for (final var word : added) {
            add(id, word);
        }
    }

    private record PriorWords(Set<String> any, Set<String> common) {
    }

    private PriorWords priorsOf(String id) {
        final var values = priors == null ? null : priors.get(id);
        if (values == null) {
            return null;
        }
        final var any = new HashSet<String>();
        Set<String> common = null;
        for (final var prior : values) {
            final var words = prior == null ? Set.<String>of() : prior.words();
            any.addAll(words);
            if (common == null) {
                common = new HashSet<>(words);
            } else {
                common.retainAll(words);
            }
        }
        return new PriorWords(any, common == null ? Set.of() : common);
    }

    private static Set<String> minus(Set<String> from, Set<String> taken) {
        if (taken.isEmpty()) {
            return from;
        }
        final var rest = new HashSet<>(from);
        rest.removeAll(taken);
        return rest;
    }

    private Set<String> heldWordsOf(String id) throws IOException {
        if (slot.isLogOnly()) {
            throw new IOException("A text index batch of " + Cache.getCollectionIdentifier(projectName, collName)
                    + " lost the prior words of " + id + " while its index is maintained by its log alone");
        }
        if (heldWords == null) {
            heldWords = new FieldIndexLookup(batchIds.size());
            slot.indexInto(heldWords, Set.copyOf(batchIds));
        }
        final var words = new HashSet<String>();
        for (var at = heldWords.locate(id); at != null; at = at.next()) {
            words.add((String) at.entry().getValue());
        }
        return words;
    }

    private void add(String id, String word) {
        final var key = FieldIndexEntry.fileKeyOf(word);
        if (slot.isLogOnly()) {
            slot.logChange(key, id, true);
            return;
        }
        final var found = slot.find(key, word);
        if (found == null || !found.getIds().contains(id)) {
            slot.addId(id, key, word, found);
        }
    }

    private void remove(String id, String word) {
        final var key = FieldIndexEntry.fileKeyOf(word);
        if (slot.isLogOnly()) {
            slot.logChange(key, id, false);
            return;
        }
        final var found = slot.find(key, word);
        if (found != null) {
            slot.removeId(id, found);
        }
    }

    private void attach() throws IOException {
        if (attached) {
            return;
        }
        attached = true;
        slot.attach(priors != null && priors.keySet().containsAll(batchIds));
    }

    List<DeferredFold> flushLeavingFolds() throws IOException {
        final var folds = new ArrayList<DeferredFold>(0);
        if (slot.write()) {
            faultInjector.at(FaultPoint.INDEX_BATCH_FLUSHED, Cache.getCollectionIdentifier(projectName, collName));
            if (slot.fold() != null) {
                folds.add(new DeferredFold(slot.identifier(), slot.fold()));
            }
        }
        slot.publish();
        return folds;
    }
}
