package org.ccg.mpp.ops.index;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.IdSet;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fault.FaultInjector;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.fs.FieldIndexLoader;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;

final class TextFieldBuilder {
    static final long BYTES_PER_WORD = 96L;
    static final long BYTES_PER_POSTING = 24L;
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ResourceLocking rl = IocContainer.get(ResourceLocking.class);
    private static final FaultInjector faultInjector = IocContainer.get(FaultInjector.class);
    private static final FileSystem fs = IocContainer.get(FileSystem.class);

    private final String projectName;
    private final String collName;
    private final String indexName;
    private final long budgetBytes;
    private final Function<JsonObject, JsonBaseElement> valueReader;
    private final Map<String, IdSet> postings = new HashMap<>();
    private long heldBytes;
    private int runs;

    static void build(String projectName, String collName, String indexName, long budgetBytes,
            IndexBuild.DocumentSource documents) throws IOException, InterruptedException {
        new TextFieldBuilder(projectName, collName, indexName, budgetBytes).buildFrom(documents);
    }

    private TextFieldBuilder(String projectName, String collName, String indexName, long budgetBytes) {
        this.projectName = projectName;
        this.collName = collName;
        this.indexName = indexName;
        this.budgetBytes = budgetBytes;
        this.valueReader = IndexedValue.keyReader(indexName);
    }

    private void buildFrom(IndexBuild.DocumentSource documents) throws IOException, InterruptedException {
        dropPrevious();
        try {
            documents.forEachDocument(this::addUnchecked);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        write();
    }

    private void dropPrevious() throws InterruptedException {
        rl.lockIndex(projectName, collName, indexName);
        try {
            fs.dropIndex(projectName, collName, indexName);
            cache.evictFieldIndexAllTypes(projectName, collName, indexName);
        } finally {
            rl.releaseIndex(projectName, collName, indexName);
        }
    }

    private void addUnchecked(DbEntry document) {
        try {
            add(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void add(DbEntry document) throws IOException {
        for (final var word : IndexedValue.wordsOf(valueReader.apply(document.getData()))) {
            var ids = postings.get(word);
            if (ids == null) {
                ids = new IdSet();
                postings.put(word, ids);
                heldBytes += BYTES_PER_WORD + 2L * word.length();
            }
            ids.add(document.get_id());
            heldBytes += BYTES_PER_POSTING;
        }
        if (heldBytes > budgetBytes) {
            spill();
        }
    }

    private void spill() throws IOException {
        fs.indexFiles().writeRun(projectName, collName, indexName, runs++, sortedPostings());
        postings.clear();
        heldBytes = 0;
        faultInjector.at(FaultPoint.TEXT_INDEX_RUN_WRITTEN, Cache.getCollectionIdentifier(projectName, collName));
    }

    private List<FieldIndexEntry<String>> sortedPostings() {
        final var entries = new ArrayList<FieldIndexEntry<String>>(postings.size());
        for (final var posting : postings.entrySet()) {
            entries.add(new FieldIndexEntry<>(projectName, collName, posting.getKey(), posting.getValue()));
        }
        entries.sort(FieldIndexLoader.orderFor(String.class));
        return entries;
    }

    private void write() throws IOException, InterruptedException {
        if (runs > 0 && !postings.isEmpty()) {
            spill();
        }
        rl.lockIndex(projectName, collName, indexName);
        try {
            if (runs > 0) {
                fs.indexFiles().mergeRuns(projectName, collName, indexName, runs);
            } else if (!postings.isEmpty()) {
                fs.writeIndexFile(projectName, collName, indexName,
                        Map.of(String.class, new ArrayList<>(sortedPostings())));
            }
            cache.evictFieldIndexAllTypes(projectName, collName, indexName);
        } finally {
            rl.releaseIndex(projectName, collName, indexName);
        }
        postings.clear();
    }
}
