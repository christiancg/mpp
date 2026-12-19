package org.ccg.mpp.ops.index;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.IndexKind;
import org.ccg.mpp.ejson.custom_types.CustomTypeFactory;
import org.ccg.mpp.ejson.custom_types.JsonVector;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.filter.StringMatcher;
import org.ccg.mpp.utils.CaseFolding;
import org.ccg.mpp.utils.FieldPath;
import org.ccg.mpp.utils.JsonUtils;
import org.ccg.mpp.utils.TextIndexName;
import org.ccg.mpp.utils.TextWords;

public record IndexedValue(Class<?> type, IndexKind kind, String key, Object value) {

    public static Function<JsonObject, JsonBaseElement> keyReader(String indexName) {
        if (TextIndexName.isText(indexName)) {
            return FieldPath.of(TextIndexName.fieldOf(indexName))::valueIn;
        }
        if (!FieldPath.isCompound(indexName)) {
            return FieldPath.of(indexName)::valueIn;
        }
        final var components = componentsReader(indexName);
        return document -> {
            final var values = components.apply(document);
            return values == null ? JsonNull.INSTANCE : compoundKey(values);
        };
    }

    public static Function<JsonObject, JsonArray> componentsReader(String indexName) {
        final var paths = FieldPath.fieldsOf(indexName).stream().map(FieldPath::of).toList();
        return document -> componentsIn(paths, document);
    }

    public static Function<JsonObject, String> uniqueKeyReader(String indexName) {
        final var components = componentsReader(indexName);
        return document -> {
            final var values = components.apply(document);
            return values == null ? null : JsonUtils.canonicalize(values);
        };
    }

    private static JsonArray componentsIn(List<FieldPath> paths, JsonObject document) {
        final var values = new JsonArray();
        for (final var path : paths) {
            final var value = path.valueIn(document);
            if (value.isJsonNull()) {
                return null;
            }
            values.add(caseFolded(value));
        }
        return values;
    }

    public static JsonString compoundKey(JsonArray components) {
        return new JsonString(JsonUtils.hashElement(components));
    }

    public static JsonBaseElement caseFolded(JsonBaseElement value) {
        return value instanceof JsonString text && !text.isJsonCustom()
                ? new JsonString(CaseFolding.foldKey(text.getValue()))
                : value;
    }

    public static IndexedValue ofWords(JsonBaseElement element) {
        final var words = wordsOf(element);
        return words.isEmpty() ? null : new IndexedValue(String.class, IndexKind.STRING, null, words);
    }

    public static Set<String> wordsOf(JsonBaseElement element) {
        final var texts = StringMatcher.plainStringsOf(element);
        if (texts.isEmpty()) {
            return Set.of();
        }
        final var words = new LinkedHashSet<String>();
        for (final var text : texts) {
            words.addAll(TextWords.words(text));
        }
        return Collections.unmodifiableSet(words);
    }

    @SuppressWarnings("unchecked")
    public Set<String> words() {
        return value instanceof Set<?> held ? (Set<String>) held : Set.of();
    }

    public static IndexedValue of(JsonBaseElement element) {
        if (element == null || element == JsonNull.INSTANCE) {
            return null;
        }
        if (element.isJsonPrimitive()) {
            final var primitive = element.asJsonPrimitive();
            return switch (primitive) {
                case JsonNumber number -> scalar(Number.class, number.doubleValue() + 0.0);
                case JsonString string when string.isJsonCustom() -> {
                    final var custom = CustomTypeFactory.getCustomTypeInstance(string);
                    yield scalar(custom.getClass(), custom instanceof JsonVector vector ? vector.asIndexKey() : custom);
                }
                case JsonString string -> scalar(String.class, string.getValue());
                case JsonBoolean bool -> scalar(Boolean.class, bool.getValue());
                default -> throw new IllegalStateException("Unexpected value: " + primitive);
            };
        }
        if (element.isJsonObject()) {
            return hashed(IndexKind.OBJECT, JsonUtils.hashElement(element));
        }
        if (element.isJsonArray()) {
            return hashed(IndexKind.ARRAY, JsonUtils.hashElement(element));
        }
        return null;
    }

    public static boolean holdsSameScalar(Object held, JsonBaseElement element) {
        return switch (element) {
            case JsonNumber number -> held instanceof Double value
                    && Double.doubleToLongBits(value) == Double.doubleToLongBits(number.doubleValue() + 0.0);
            case JsonString string when string.isJsonCustom() -> false;
            case JsonString string -> held instanceof String value && value.equals(string.getValue());
            case JsonBoolean bool -> held instanceof Boolean value && value.equals(bool.getValue());
            case null, default -> false;
        };
    }

    private static IndexedValue scalar(Class<?> type, Object value) {
        return new IndexedValue(type, null, FieldIndexEntry.fileKeyOf(value), value);
    }

    private static IndexedValue hashed(IndexKind kind, String hash) {
        return new IndexedValue(null, kind, FieldIndexEntry.fileKeyOf(hash), hash);
    }

    public boolean isHashed() {
        return kind != null;
    }
}
