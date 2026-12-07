package org.ccg.mpp.simplejs.host;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

final class Pem {
    private static final String BEGIN = "-----BEGIN ";
    private static final String DASHES = "-----";

    record Block(String label, String body) {
        byte[] decode() throws GeneralSecurityException {
            if (body.contains("ENCRYPTED")) {
                throw new GeneralSecurityException("an encrypted private key is not supported");
            }
            try {
                return Base64.getMimeDecoder().decode(body.trim());
            } catch (IllegalArgumentException invalid) {
                throw new GeneralSecurityException("the " + label + " block is not valid base64", invalid);
            }
        }
    }

    private Pem() {
    }

    static List<Block> blocks(String text) {
        final var blocks = new ArrayList<Block>();
        var from = text.indexOf(BEGIN);
        while (from >= 0) {
            final var labelEnd = text.indexOf(DASHES, from + BEGIN.length());
            if (labelEnd < 0) {
                break;
            }
            final var label = text.substring(from + BEGIN.length(), labelEnd);
            final var footer = "-----END " + label + DASHES;
            final var end = text.indexOf(footer, labelEnd);
            if (end < 0) {
                break;
            }
            blocks.add(new Block(label, text.substring(labelEnd + DASHES.length(), end)));
            from = text.indexOf(BEGIN, end + footer.length());
        }
        return blocks;
    }
}
