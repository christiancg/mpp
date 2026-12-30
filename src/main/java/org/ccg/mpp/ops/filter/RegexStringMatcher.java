package org.ccg.mpp.ops.filter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ops.AggregateLimitException;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.internal.regex.RegexMatcher;
import org.ccg.mpp.simplejs.internal.regex.RegexParser;
import org.ccg.mpp.simplejs.internal.regex.RegexProgram;
import org.ccg.mpp.simplejs.internal.regex.RegexStepBudget;
import org.ccg.mpp.utils.CaseFolding;

public final class RegexStringMatcher implements StringMatcher {
    private static final Configuration configuration = Configuration.getInstance();
    private static final String ALLOWED_FLAGS = "ims";
    private static final String UNICODE_MODE = "u";
    private static final String SYNTAX_CHARACTERS = "^$\\.*+?()[]{}|/";
    private static final String OPTIONAL_QUANTIFIERS = "?*{";
    private static final int MAX_CACHED_PROGRAMS = 256;
    private static final ReentrantLock CACHE_LOCK = new ReentrantLock();
    private static final Map<String, RegexProgram> PROGRAMS = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, RegexProgram> eldest) {
            return size() > MAX_CACHED_PROGRAMS;
        }
    };

    private final RegexProgram program;
    private final String literalPrefix;
    private final int stepBudget;

    private RegexStringMatcher(RegexProgram program, String literalPrefix, int stepBudget) {
        this.program = program;
        this.literalPrefix = literalPrefix;
        this.stepBudget = stepBudget;
    }

    static RegexStringMatcher of(String pattern, String flags) {
        final var maxLength = configuration.intValue(ConfigKey.FILTER_MAX_PATTERN_LENGTH);
        if (pattern.length() > maxLength) {
            throw new IllegalArgumentException("The REGEX pattern is longer than " + maxLength + " characters");
        }
        final var checkedFlags = checkedFlags(flags);
        return new RegexStringMatcher(programOf(pattern, checkedFlags), literalPrefixOf(pattern, checkedFlags),
                configuration.intValue(ConfigKey.FILTER_REGEX_STEP_BUDGET));
    }

    private static String checkedFlags(String flags) {
        final var given = flags == null ? "" : flags;
        for (var i = 0; i < given.length(); i++) {
            final var flag = given.charAt(i);
            if (ALLOWED_FLAGS.indexOf(flag) < 0 || given.indexOf(flag, i + 1) >= 0) {
                throw new IllegalArgumentException("Invalid REGEX flags: " + given + " (allowed: i, m, s, once each)");
            }
        }
        return given;
    }

    private static RegexProgram programOf(String pattern, String flags) {
        final var key = flags + "/" + pattern;
        CACHE_LOCK.lock();
        try {
            final var cached = PROGRAMS.get(key);
            if (cached != null) {
                return cached;
            }
        } finally {
            CACHE_LOCK.unlock();
        }
        final RegexProgram program;
        try {
            program = RegexParser.compile(pattern, UNICODE_MODE + flags);
        } catch (SyntaxErrorException | IllegalStateException invalid) {
            throw new IllegalArgumentException(invalid.getMessage(), invalid);
        }
        CACHE_LOCK.lock();
        try {
            PROGRAMS.put(key, program);
        } finally {
            CACHE_LOCK.unlock();
        }
        return program;
    }

    static String literalPrefixOf(String pattern, String flags) {
        if (!pattern.startsWith("^") || flags.indexOf('m') >= 0 || pattern.indexOf('|') >= 0) {
            return "";
        }
        final var ignoreCase = flags.indexOf('i') >= 0;
        final var prefix = new StringBuilder();
        var lastStart = 0;
        var i = 1;
        while (i < pattern.length()) {
            final var codePoint = pattern.codePointAt(i);
            if (SYNTAX_CHARACTERS.indexOf(codePoint) >= 0) {
                if (OPTIONAL_QUANTIFIERS.indexOf(codePoint) >= 0) {
                    prefix.setLength(lastStart);
                }
                break;
            }
            if (ignoreCase && !foldsAsOneClass(codePoint)) {
                break;
            }
            lastStart = prefix.length();
            prefix.appendCodePoint(codePoint);
            i += Character.charCount(codePoint);
        }
        return prefix.toString();
    }

    static boolean foldsAsOneClass(int codePoint) {
        final var folded = CaseFolding.fold(codePoint);
        for (final var equivalent : RegexParser.caseEquivalents(codePoint)) {
            if (CaseFolding.fold(equivalent) != folded) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean test(String value) {
        try {
            return RegexMatcher.matches(program, value, new StepCountdown(stepBudget));
        } catch (StackOverflowError tooDeep) {
            throw new AggregateLimitException(ErrorCode.REGEX_STEP_BUDGET_EXCEEDED);
        }
    }

    @Override
    public String literalPrefix() {
        return literalPrefix;
    }

    private static final class StepCountdown implements RegexStepBudget {
        private int remaining;

        private StepCountdown(int remaining) {
            this.remaining = remaining;
        }

        @Override
        public void step() {
            remaining--;
            if (remaining < 0) {
                throw new AggregateLimitException(ErrorCode.REGEX_STEP_BUDGET_EXCEEDED);
            }
        }
    }
}
