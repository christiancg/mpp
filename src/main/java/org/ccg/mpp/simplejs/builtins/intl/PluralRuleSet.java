package org.ccg.mpp.simplejs.builtins.intl;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PluralRuleSet {
    static final List<String> ORDER = List.of("zero", "one", "two", "few", "many", "other");
    static final PluralRuleSet OTHER_ONLY = new PluralRuleSet(Map.of());

    private final Map<String, List<List<Relation>>> rules;

    private PluralRuleSet(Map<String, List<List<Relation>>> rules) {
        this.rules = rules;
    }

    record Operands(BigDecimal n, BigDecimal i, int v, int w, BigDecimal f, BigDecimal t, int e) {
        static Operands of(String digits, int exponent) {
            final var unsigned = digits.startsWith("-") ? digits.substring(1) : digits;
            final var full = new BigDecimal(unsigned).movePointRight(exponent);
            final var plain = full.toPlainString();
            final var dot = plain.indexOf('.');
            final var integer = dot < 0 ? plain : plain.substring(0, dot);
            final var fraction = dot < 0 ? "" : plain.substring(dot + 1);
            final var trimmed = fraction.replaceFirst("0+$", "");
            return new Operands(full, new BigDecimal(integer.isEmpty() ? "0" : integer), fraction.length(),
                    trimmed.length(), fraction.isEmpty() ? BigDecimal.ZERO : new BigDecimal(fraction),
                    trimmed.isEmpty() ? BigDecimal.ZERO : new BigDecimal(trimmed), exponent);
        }

        private BigDecimal value(char operand) {
            return switch (operand) {
                case 'n' -> n;
                case 'i' -> i;
                case 'v' -> BigDecimal.valueOf(v);
                case 'w' -> BigDecimal.valueOf(w);
                case 'f' -> f;
                case 't' -> t;
                case 'c', 'e' -> BigDecimal.valueOf(e);
                default -> throw new IllegalStateException("unknown plural operand " + operand);
            };
        }
    }

    private record Range(BigDecimal low, BigDecimal high) {
        boolean contains(BigDecimal value) {
            if (value.stripTrailingZeros().scale() > 0) {
                return false;
            }
            return value.compareTo(low) >= 0 && value.compareTo(high) <= 0;
        }
    }

    private record Relation(char operand, BigDecimal modulus, boolean negated, List<Range> ranges) {
        boolean test(Operands operands) {
            var value = operands.value(operand);
            if (modulus() != null) {
                value = value.remainder(modulus);
            }
            var matched = false;
            for (final var range : ranges) {
                if (range.contains(value)) {
                    matched = true;
                    break;
                }
            }
            return matched != negated;
        }
    }

    static PluralRuleSet parse(Map<String, String> categories) {
        final var parsed = new LinkedHashMap<String, List<List<Relation>>>();
        for (final var category : ORDER) {
            final var text = categories.get(category);
            if (text != null) {
                parsed.put(category, condition(text));
            }
        }
        return new PluralRuleSet(Map.copyOf(parsed));
    }

    private static List<List<Relation>> condition(String text) {
        final var alternatives = new ArrayList<List<Relation>>();
        for (final var andPart : text.split(" or ")) {
            final var relations = new ArrayList<Relation>();
            for (final var relation : andPart.split(" and ")) {
                relations.add(relation(relation.strip()));
            }
            alternatives.add(List.copyOf(relations));
        }
        return List.copyOf(alternatives);
    }

    private static Relation relation(String text) {
        final var negated = text.contains("!=");
        final var parts = text.split(negated ? "!=" : "=", 2);
        final var expression = parts[0].strip();
        final var percent = expression.indexOf('%');
        final var operand = expression.charAt(0);
        final var modulus = percent < 0 ? null : new BigDecimal(expression.substring(percent + 1).strip());
        final var ranges = new ArrayList<Range>();
        for (final var item : parts[1].strip().split(",")) {
            final var dots = item.indexOf("..");
            ranges.add(dots < 0
                    ? new Range(new BigDecimal(item.strip()), new BigDecimal(item.strip()))
                    : new Range(new BigDecimal(item.substring(0, dots).strip()),
                            new BigDecimal(item.substring(dots + 2).strip())));
        }
        return new Relation(operand, modulus, negated, List.copyOf(ranges));
    }

    String select(Operands operands) {
        for (final var category : ORDER) {
            final var alternatives = rules.get(category);
            if (alternatives != null && matches(alternatives, operands)) {
                return category;
            }
        }
        return "other";
    }

    private static boolean matches(List<List<Relation>> alternatives, Operands operands) {
        for (final var relations : alternatives) {
            var all = true;
            for (final var relation : relations) {
                if (!relation.test(operands)) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return true;
            }
        }
        return false;
    }

    List<String> categories() {
        final var present = new ArrayList<String>();
        for (final var category : ORDER) {
            if (rules.containsKey(category)) {
                present.add(category);
            }
        }
        present.add("other");
        return present;
    }
}
