package org.ccg.mpp.ops.index;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.IdSet;
import org.ccg.mpp.data.IndexKind;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ex.DuplicateIndexKeyException;
import org.ccg.mpp.fault.FaultInjector;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.fs.FieldIndexLoader;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.utils.CaseFolding;
import org.ccg.mpp.utils.TextIndexName;

public final class IndexBuild {
    public static final long BUILDER_BYTES_PER_DOCUMENT_PER_FIELD = 170L;
    public static final long MIN_PASS_BUDGET_BYTES = 64L * 1024 * 1024;
    public static final long UNBOUNDED_PASS_BUDGET_BYTES = 256L * 1024 * 1024;
    private static final Logger logger = Logger.logFor(IndexBuild.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ResourceLocking rl = IocContainer.get(ResourceLocking.class);
    private static final FaultInjector faultInjector = IocContainer.get(FaultInjector.class);
    private static final Configuration configuration = Configuration.getInstance();
    @SuppressWarnings("FieldMayBeFinal")
    private static FileSystem fs = IocContainer.get(FileSystem.class);
    @SuppressWarnings({"FieldMayBeFinal", "FieldCanBeLocal"})
    private static long bytesPerDocumentPerField = BUILDER_BYTES_PER_DOCUMENT_PER_FIELD;

    private IndexBuild() {
    }

    public static void buildAll(String projectName, String collName, List<String> fields)
            throws IOException, InterruptedException {
        buildAll(projectName, collName, fields, false);
    }

    public static void buildUnique(String projectName, String collName, String indexName)
            throws IOException, InterruptedException {
        buildAll(projectName, collName, List.of(indexName), true);
    }

    private static void buildAll(String projectName, String collName, List<String> fields, boolean refusesDuplicates)
            throws IOException, InterruptedException {
        if (fields.isEmpty()) {
            return;
        }
        var finished = false;
        try {
            final var scalarFields = new ArrayList<String>(fields.size());
            for (final var field : fields) {
                if (TextIndexName.isText(field)) {
                    TextFieldBuilder.build(projectName, collName, field, passBudgetBytes(),
                            sink -> forEachDocument(projectName, collName, sink));
                } else {
                    scalarFields.add(field);
                }
            }
            if (!scalarFields.isEmpty()) {
                for (final var pass : passesOf(scalarFields, documentCount(projectName, collName))) {
                    buildPass(projectName, collName, pass, refusesDuplicates);
                }
            }
            finished = true;
        } catch (DuplicateIndexKeyException nothingWritten) {
            finished = true;
            throw nothingWritten;
        } finally {
            if (!finished) {
                dropEvery(projectName, collName, fields);
            }
        }
    }

    public static List<List<String>> passesOf(List<String> fields, long documents) {
        final var perField = Math.max(1L, documents) * bytesPerDocumentPerField;
        final var perPass = (int) Math.clamp(passBudgetBytes() / perField, 1L, fields.size());
        final var passes = new ArrayList<List<String>>();
        for (var from = 0; from < fields.size(); from += perPass) {
            passes.add(List.copyOf(fields.subList(from, Math.min(fields.size(), from + perPass))));
        }
        return passes;
    }

    public static long passBudgetBytes() {
        if (configuration.isCachingDisabled() || configuration.isCacheUnlimited()) {
            return UNBOUNDED_PASS_BUDGET_BYTES;
        }
        return Math.max(configuration.getMaxMemoryBytes() / 2, MIN_PASS_BUDGET_BYTES);
    }

    private static long documentCount(String projectName, String collName) {
        final var pages = cache.getAdminPageEntries(projectName, collName);
        var documents = 0L;
        if (pages != null) {
            for (final var page : pages) {
                documents += page.getDocumentCount();
            }
        }
        return documents;
    }

    private static void buildPass(String projectName, String collName, List<String> fields, boolean refusesDuplicates)
            throws IOException, InterruptedException {
        final var builders = new ArrayList<FieldBuilder>(fields.size());
        for (final var field : fields) {
            builders.add(new FieldBuilder(projectName, collName, field));
        }
        forEachDocument(projectName, collName, document -> {
            for (final var builder : builders) {
                builder.add(document);
            }
        });
        final var unique = cache.getUniqueIndexes(projectName, collName);
        for (final var builder : builders) {
            if (refusesDuplicates || unique.contains(builder.field)) {
                reportDuplicates(builder, refusesDuplicates);
            }
            builder.write();
            faultInjector.at(FaultPoint.INDEX_BUILD_FIELD_WRITTEN,
                    Cache.getCollectionIdentifier(projectName, collName));
        }
    }

    private static void reportDuplicates(FieldBuilder builder, boolean refusesDuplicates) throws IOException {
        final var duplicates = builder.firstDuplicates();
        if (duplicates == null) {
            return;
        }
        if (refusesDuplicates) {
            throw new DuplicateIndexKeyException(builder.field + " (" + duplicates + ")");
        }
        logger.warning("The unique index " + builder.field + " on "
                + Cache.getCollectionIdentifier(builder.projectName, builder.collName) + " holds duplicates: "
                + duplicates + " have the same value. New duplicates are refused; change or delete one of these.");
    }

    interface DocumentSink {
        void accept(DbEntry document);
    }

    interface DocumentSource {
        void forEachDocument(DocumentSink sink) throws IOException;
    }

    private static void forEachDocument(String projectName, String collName, DocumentSink sink) throws IOException {
        final var cached = cache.userCache().getCachedCollection(projectName, collName);
        if (cached != null && !cached.isEmpty() && cached.size() == cache.pkIndexSize(projectName, collName)) {
            for (final var document : cached.values()) {
                sink.accept(document);
            }
            return;
        }
        try (var pages = fs.streamPages(projectName, collName)) {
            pages.forEach(page -> {
                for (final var document : page.values()) {
                    sink.accept(document);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static void dropEvery(String projectName, String collName, List<String> fields) {
        for (final var field : fields) {
            var locked = false;
            try {
                rl.lockIndex(projectName, collName, field);
                locked = true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try {
                fs.dropIndex(projectName, collName, field);
                cache.evictFieldIndexAllTypes(projectName, collName, field);
            } finally {
                if (locked) {
                    rl.releaseIndex(projectName, collName, field);
                }
            }
        }
    }

    private static final class FieldBuilder {
        private final String projectName;
        private final String collName;
        private final String field;
        private final Function<JsonObject, JsonBaseElement> keyReader;
        private final Map<Class<?>, Map<String, FieldIndexEntry<Object>>> scalars = new LinkedHashMap<>();
        private final Map<IndexKind, Map<String, FieldIndexEntry<Object>>> hashes = new EnumMap<>(IndexKind.class);

        private FieldBuilder(String projectName, String collName, String field) {
            this.projectName = projectName;
            this.collName = collName;
            this.field = field;
            this.keyReader = IndexedValue.keyReader(field);
        }

        private void add(DbEntry document) {
            final var indexed = IndexedValue.of(keyReader.apply(document.getData()));
            if (indexed == null) {
                return;
            }
            final var byKey = indexed.isHashed()
                    ? hashes.computeIfAbsent(indexed.kind(), _ -> new LinkedHashMap<>())
                    : scalars.computeIfAbsent(indexed.type(), _ -> new LinkedHashMap<>());
            var entry = byKey.get(indexed.key());
            if (entry == null) {
                entry = new FieldIndexEntry<>(projectName, collName, indexed.value(), new IdSet());
                byKey.put(indexed.key(), entry);
            }
            entry.getIds().add(document.get_id());
        }

        private String firstDuplicates() throws IOException {
            for (final var type : scalars.entrySet()) {
                final var entries = new ArrayList<>(type.getValue().values());
                entries.sort(cast(FieldIndexLoader.orderFor(type.getKey())));
                final var duplicates = firstDuplicatesIn(entries);
                if (duplicates != null) {
                    return duplicates;
                }
            }
            for (final var byHash : hashes.values()) {
                final var duplicates = firstDuplicatesIn(new ArrayList<>(byHash.values()));
                if (duplicates != null) {
                    return duplicates;
                }
            }
            return null;
        }

        private String firstDuplicatesIn(List<FieldIndexEntry<Object>> sorted) throws IOException {
            final var sameKey = new ArrayList<String>();
            Object previous = null;
            for (final var entry : sorted) {
                if (!differOnlyByCase(previous, entry.getValue())) {
                    sameKey.clear();
                }
                sameKey.addAll(entry.getIds());
                final var duplicates = sameKey.size() < 2 ? null : confirmedDuplicates(sameKey);
                if (duplicates != null) {
                    return duplicates;
                }
                previous = entry.getValue();
            }
            return null;
        }

        private static boolean differOnlyByCase(Object previous, Object current) {
            return previous instanceof String left && current instanceof String right && CaseFolding.equal(left, right);
        }

        private String confirmedDuplicates(List<String> ids) throws IOException {
            final var uniqueKeyReader = IndexedValue.uniqueKeyReader(field);
            final var idByKey = new HashMap<String, String>();
            for (final var id : ids) {
                for (final var document : cache.getEntriesByIds(projectName, collName, Set.of(id))) {
                    final var other = idByKey.putIfAbsent(uniqueKeyReader.apply(document.getData()), id);
                    if (other != null) {
                        return "documents " + other + " and " + id;
                    }
                }
            }
            return null;
        }

        private void write() throws InterruptedException {
            final var scalarEntries = new LinkedHashMap<Class<?>, List<FieldIndexEntry<?>>>();
            for (final var type : scalars.entrySet()) {
                final var entries = new ArrayList<>(type.getValue().values());
                entries.sort(cast(FieldIndexLoader.orderFor(type.getKey())));
                scalarEntries.put(type.getKey(), cast(entries));
            }
            rl.lockIndex(projectName, collName, field);
            try {
                fs.dropIndex(projectName, collName, field);
                fs.writeIndexFile(projectName, collName, field, scalarEntries);
                for (final var kind : hashes.entrySet()) {
                    final List<FieldIndexEntry<String>> entries = cast(new ArrayList<>(kind.getValue().values()));
                    entries.sort(FieldIndexLoader.hashOrder());
                    fs.writeHashIndexFile(projectName, collName, field, kind.getKey(), entries);
                }
                cache.evictFieldIndexAllTypes(projectName, collName, field);
            } finally {
                rl.releaseIndex(projectName, collName, field);
            }
            scalars.clear();
            hashes.clear();
        }

        @SuppressWarnings("unchecked")
        private static <T> T cast(Object value) {
            return (T) value;
        }
    }
}
