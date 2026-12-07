package org.ccg.mpp.simplejs.builtins.subtle;

import java.security.Key;
import java.security.PublicKey;
import java.util.List;
import org.ccg.mpp.simplejs.values.JsValue;

public final class CryptoKeyState {
    private final String type;
    private final boolean extractable;
    private final KeyAlgorithm algorithm;
    private final List<String> usages;
    private final Key key;
    private final PublicKey pairedPublic;
    private JsValue algorithmObject;
    private JsValue usagesObject;

    CryptoKeyState(String type, boolean extractable, KeyAlgorithm algorithm, List<String> usages, Key key,
            PublicKey pairedPublic) {
        this.type = type;
        this.extractable = extractable;
        this.algorithm = algorithm;
        this.usages = List.copyOf(usages);
        this.key = key;
        this.pairedPublic = pairedPublic;
    }

    String getType() {
        return type;
    }

    boolean isExtractable() {
        return extractable;
    }

    KeyAlgorithm getAlgorithm() {
        return algorithm;
    }

    List<String> getUsages() {
        return usages;
    }

    public Key getKey() {
        return key;
    }

    PublicKey getPairedPublic() {
        return pairedPublic;
    }

    JsValue getAlgorithmObject() {
        return algorithmObject;
    }

    void setAlgorithmObject(JsValue algorithmObject) {
        this.algorithmObject = algorithmObject;
    }

    JsValue getUsagesObject() {
        return usagesObject;
    }

    void setUsagesObject(JsValue usagesObject) {
        this.usagesObject = usagesObject;
    }

    void requireUsage(String usage, String algorithmName) {
        if (!algorithm.name().equals(algorithmName)) {
            throw WebCryptoException.invalidAccess("The key is a " + algorithm.name() + " key, not " + algorithmName);
        }
        if (!usages.contains(usage)) {
            throw WebCryptoException.invalidAccess("The key does not allow '" + usage + "'");
        }
    }
}
