package org.ccg.mpp.simplejs.builtins.intl;

import java.util.Set;

public final class LithuanianCasing {
    private static final int DOT_ABOVE = 0x0307;
    private static final Set<Integer> SOFT_DOTTED = Set.of(0x0069, 0x006A, 0x012F, 0x0249, 0x0268, 0x029D, 0x02B2,
            0x03F3, 0x0456, 0x0458, 0x1D62, 0x1D96, 0x1DA4, 0x1DA8, 0x1E2D, 0x1ECB, 0x2071, 0x2148, 0x2149, 0x2C7C,
            0x1D422, 0x1D423, 0x1D456, 0x1D457, 0x1D48A, 0x1D48B, 0x1D4BE, 0x1D4BF, 0x1D4F2, 0x1D4F3, 0x1D526, 0x1D527,
            0x1D55A, 0x1D55B, 0x1D58E, 0x1D58F, 0x1D5C2, 0x1D5C3, 0x1D5F6, 0x1D5F7, 0x1D62A, 0x1D62B, 0x1D65E, 0x1D65F,
            0x1D692, 0x1D693, 0x1DF1A, 0x1E04C, 0x1E04D, 0x1E068);

    private LithuanianCasing() {
    }

    public static String withoutDotsAfterSoftDotted(String text) {
        if (text.indexOf(DOT_ABOVE) < 0) {
            return text;
        }
        final var kept = new StringBuilder(text.length());
        var afterSoftDotted = false;
        for (var index = 0; index < text.length();) {
            final var codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            if (codePoint == DOT_ABOVE && afterSoftDotted) {
                continue;
            }
            if (SOFT_DOTTED.contains(codePoint)) {
                afterSoftDotted = true;
            } else if (!isBelowOrOverlayMark(codePoint)) {
                afterSoftDotted = false;
            }
            kept.appendCodePoint(codePoint);
        }
        return kept.toString();
    }

    private static boolean isBelowOrOverlayMark(int codePoint) {
        final var type = Character.getType(codePoint);
        final var mark = type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
        return mark && !isAboveMark(codePoint);
    }

    private static boolean isAboveMark(int codePoint) {
        return codePoint >= 0x0300 && codePoint <= 0x0314 || codePoint >= 0x033D && codePoint <= 0x0344
                || codePoint == 0x0346 || codePoint >= 0x034A && codePoint <= 0x034C
                || codePoint >= 0x0350 && codePoint <= 0x0352 || codePoint == 0x0357 || codePoint == 0x035B
                || codePoint >= 0x0363 && codePoint <= 0x036F;
    }
}
