package org.ccg.mpp.simplejs.builtins.intl;

import java.math.BigInteger;
import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

public final class CollatorState {
    private static final List<String> USAGES = List.of("sort", "search");
    private static final List<String> CASE_FIRST = List.of("upper", "lower", "false");
    private static final List<String> SENSITIVITIES = List.of("base", "accent", "case", "variant");
    private static final Pattern TYPE = Pattern.compile("[a-zA-Z0-9]{3,8}(-[a-zA-Z0-9]{3,8})*");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final int DECOMPOSED_GROWTH = 4;

    private final String locale;
    private final String usage;
    private final String sensitivity;
    private final boolean ignorePunctuation;
    private final boolean numeric;
    private final String caseFirst;
    private final Collator collator;
    private final InterpreterOps ops;
    private JsValue boundCompare;

    private CollatorState(LocaleMatcher.Resolved resolved, String usage, String sensitivity, boolean ignorePunctuation,
            InterpreterOps ops) {
        this.ops = ops;
        this.locale = resolved.locale();
        this.usage = usage;
        this.sensitivity = sensitivity;
        this.ignorePunctuation = ignorePunctuation;
        this.numeric = "true".equals(resolved.value("kn"));
        this.caseFirst = resolved.value("kf");
        this.collator = Collator.getInstance(resolved.javaLocale());
        collator.setDecomposition(Collator.CANONICAL_DECOMPOSITION);
        collator.setStrength(switch (sensitivity) {
            case "base" -> Collator.PRIMARY;
            case "accent" -> Collator.SECONDARY;
            default -> Collator.TERTIARY;
        });
    }

    static CollatorState create(JsValue locales, JsValue rawOptions, InterpreterOps ops) {
        final var requested = LocaleMatcher.canonicalizeList(locales, ops);
        final var options = IntlOptions.coerce(rawOptions, ops);
        final var usage = options.string("usage", USAGES, "sort");
        options.string("localeMatcher", LocaleMatcher.MATCHERS, "best fit");
        final var collation = options.string("collation", null, null);
        if (collation != null && !TYPE.matcher(collation).matches()) {
            throw new RangeErrorException("Invalid collation: " + collation);
        }
        final var numericOption = options.bool("numeric");
        final var caseFirstOption = options.string("caseFirst", CASE_FIRST, null);
        final var optionValues = new LinkedHashMap<String, String>();
        if (numericOption != null) {
            optionValues.put("kn", numericOption.toString());
        }
        if (caseFirstOption != null) {
            optionValues.put("kf", caseFirstOption);
        }
        final var resolved = LocaleMatcher.resolve(requested, ops, List.of("co", "kf", "kn"), optionValues,
                (key, _) -> switch (key) {
                    case "kn" -> List.of("false", "true");
                    case "kf" -> CASE_FIRST.reversed();
                    default -> List.of();
                });
        final var sensitivity = options.string("sensitivity", SENSITIVITIES, "variant");
        final var ignorePunctuation = options.bool("ignorePunctuation");
        return new CollatorState(resolved, usage, sensitivity,
                ignorePunctuation != null ? ignorePunctuation : "th".equals(resolved.javaLocale().getLanguage()), ops);
    }

    public static int localeCompare(String left, String right, JsValue locales, JsValue options, InterpreterOps ops) {
        return create(locales, options, ops).compare(left, right);
    }

    int compare(String left, String right) {
        final long length = (long) left.length() + right.length();
        InterpreterOps.paceWork(ops, length);
        final var transientChars = length * (ignorePunctuation ? 1 : 0)
                + length * ("case".equals(sensitivity) ? DECOMPOSED_GROWTH : 0);
        InterpreterOps.chargeChars(ops, transientChars);
        try {
            final var first = ignorePunctuation ? withoutPunctuation(left) : left;
            final var second = ignorePunctuation ? withoutPunctuation(right) : right;
            final var compared = numeric ? compareNumeric(first, second) : compareText(first, second);
            return Integer.signum(compared);
        } finally {
            InterpreterOps.release(ops, transientChars * InterpreterOps.STRING_BYTES_PER_CHAR);
        }
    }

    private int compareText(String left, String right) {
        if ("case".equals(sensitivity)) {
            return withCaseOrder(stripMarks(left), stripMarks(right));
        }
        return withCaseOrder(left, right);
    }

    private int withCaseOrder(String left, String right) {
        final var result = collator.compare(left, right);
        if (result == 0 || !"upper".equals(caseFirst) || collator.getStrength() < Collator.TERTIARY) {
            return result;
        }
        final var secondary = (Collator) collator.clone();
        secondary.setStrength(Collator.SECONDARY);
        return secondary.compare(left, right) == 0 ? collator.compare(right, left) : result;
    }

    private int compareNumeric(String left, String right) {
        final var leftChunks = chunks(left);
        final var rightChunks = chunks(right);
        final var primary = (Collator) collator.clone();
        primary.setStrength(Collator.PRIMARY);
        final var byBase = compareChunks(leftChunks, rightChunks, primary::compare);
        if (byBase != 0 || collator.getStrength() == Collator.PRIMARY) {
            return byBase;
        }
        return compareChunks(leftChunks, rightChunks, this::compareText);
    }

    private static int compareChunks(List<String> left, List<String> right, java.util.Comparator<String> textOrder) {
        final var shared = Math.min(left.size(), right.size());
        for (var index = 0; index < shared; index++) {
            final var a = left.get(index);
            final var b = right.get(index);
            final var result = isDigits(a) && isDigits(b)
                    ? new BigInteger(a).compareTo(new BigInteger(b))
                    : textOrder.compare(a, b);
            if (result != 0) {
                return result;
            }
        }
        return Integer.compare(left.size(), right.size());
    }

    private static List<String> chunks(String text) {
        final var chunks = new ArrayList<String>();
        var start = 0;
        for (var index = 1; index <= text.length(); index++) {
            if (index == text.length()
                    || Character.isDigit(text.charAt(index)) != Character.isDigit(text.charAt(index - 1))) {
                chunks.add(text.substring(start, index));
                start = index;
            }
        }
        return chunks;
    }

    private static boolean isDigits(String chunk) {
        return !chunk.isEmpty() && chunk.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    private static String stripMarks(String text) {
        return MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("");
    }

    private static String withoutPunctuation(String text) {
        final var kept = new StringBuilder(text.length());
        text.codePoints().filter(cp -> !isPunctuationOrSpace(cp)).forEach(kept::appendCodePoint);
        return kept.toString();
    }

    private static boolean isPunctuationOrSpace(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                    Character.OTHER_PUNCTUATION, Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR,
                    Character.PARAGRAPH_SEPARATOR ->
                true;
            default -> Character.isWhitespace(codePoint);
        };
    }

    JsValue getBoundCompare() {
        return boundCompare;
    }

    void setBoundCompare(JsValue boundCompare) {
        this.boundCompare = boundCompare;
    }

    Map<String, JsValue> resolvedOptions() {
        final var options = new LinkedHashMap<String, JsValue>();
        options.put("locale", new JsString(locale));
        options.put("usage", new JsString(usage));
        options.put("sensitivity", new JsString(sensitivity));
        options.put("ignorePunctuation", JsBoolean.of(ignorePunctuation));
        options.put("collation", new JsString("default"));
        options.put("numeric", JsBoolean.of(numeric));
        options.put("caseFirst", new JsString(caseFirst == null ? "false" : caseFirst));
        return options;
    }
}
