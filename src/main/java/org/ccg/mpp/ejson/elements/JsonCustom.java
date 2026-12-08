package org.ccg.mpp.ejson.elements;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.custom_types.CustomTypeFactory;
import org.ccg.mpp.ejson.exceptions.WrongFormatCustomTypeException;

public abstract class JsonCustom<T> extends JsonString {
    private static final Pattern CUSTOM_JSON = Pattern.compile(Globals.CUSTOM_JSON_REGEX);

    private T customValue;

    public JsonCustom(T customValue) {
        this.customValue = customValue;
        storeValue("#" + getCustomTypeName() + "(" + customValue + ")");
    }

    public JsonCustom(String strValue) {
        if (!matchesCustomFormat(strValue)) {
            throw new WrongFormatCustomTypeException(getClass().getName());
        }
        storeValue(strValue);
        this.customValue = parse();
    }

    public JsonCustom() {
    }

    @Override
    public JsonBaseElement deepCopy() {
        return CustomTypeFactory.getCustomTypeInstance(getValue());
    }

    public T getCustomValue() {
        return customValue;
    }

    public String stringDataValue() {
        final var value = get();
        return value.substring(value.indexOf('(') + 1, value.length() - 1);
    }

    public String canonicalSpelling() {
        return "#" + getCustomTypeName() + "(" + customValue + ")";
    }

    public abstract String getCustomTypeName();
    protected abstract T parse() throws WrongFormatCustomTypeException;
    public abstract Integer compare(T another);

    public Integer compareToCustom(JsonCustom<T> another) {
        return compare(another.getCustomValue());
    }

    public Set<String> customOperatorNames() {
        return Set.of();
    }

    public boolean applyCustomOperator(String operatorName, Map<String, JsonBaseElement> args) {
        throw new UnsupportedOperationException(getCustomTypeName() + " has no custom operators");
    }

    public Set<String> customRankingOperatorNames() {
        return Set.of();
    }

    public double applyCustomRankingOperator(String operatorName, Map<String, JsonBaseElement> args) {
        throw new UnsupportedOperationException(getCustomTypeName() + " has no ranking operators");
    }

    public static Boolean isJsonCustom(JsonString str) {
        return matchesCustomFormat(str.get());
    }

    public static String asPlainText(String value) {
        return matchesCustomFormat(value) ? "\\" + value : value;
    }

    private static boolean matchesCustomFormat(String value) {
        return value != null && !value.isEmpty() && value.charAt(0) == '#' && CUSTOM_JSON.matcher(value).matches();
    }
}
