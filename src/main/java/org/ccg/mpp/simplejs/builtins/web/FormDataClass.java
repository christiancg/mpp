package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;
import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.isCallable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.JsIterators;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class FormDataClass {
    private FormDataClass() {
    }

    static NativeClass<FormDataState> create(WebApis web) {
        return new NativeClass<>("FormData", 0, FormDataState.class, web.getIntrinsics().proto(Proto.OBJECT),
                web.getOps(), args -> {
                    if (!(arg(args, 0) instanceof JsUndefined)) {
                        throw new TypeErrorException("FormData: there is no HTML form to read here");
                    }
                    return new FormDataState();
                }).method("append", 2, (form, _, args) -> {
                    form.append(entry(web, args));
                    return JsUndefined.getInstance();
                }).method("set", 2, (form, _, args) -> {
                    form.set(entry(web, args));
                    return JsUndefined.getInstance();
                }).method("delete", 1, (form, _, args) -> {
                    form.delete(name(web, args));
                    return JsUndefined.getInstance();
                }).method("get", 1, (form, _, args) -> form.first(name(web, args)).map(entry -> value(web, entry))
                        .orElse(JsNull.getInstance()))
                .method("getAll", 1, (form, _, args) -> {
                    final var values = new ArrayList<JsValue>();
                    form.all(name(web, args)).forEach(entry -> values.add(value(web, entry)));
                    return new JsArray(values);
                }).method("has", 1, (form, _, args) -> JsBoolean.of(form.has(name(web, args))))
                .method("forEach", 1, (form, self, args) -> {
                    if (!isCallable(arg(args, 0))) {
                        throw new TypeErrorException("FormData.forEach expects a function");
                    }
                    var index = 0;
                    while (index < form.size()) {
                        final var entry = form.entryAt(index++);
                        web.getInvoker().call(arg(args, 0), arg(args, 1),
                                List.of(value(web, entry), new JsString(entry.name()), self));
                    }
                    return JsUndefined.getInstance();
                }).method("keys", 0, (form, _, _) -> iterator(web, form, entry -> new JsString(entry.name())))
                .method("values", 0, (form, _, _) -> iterator(web, form, entry -> value(web, entry)))
                .method("entries", 0, (form, _, _) -> iterator(web, form,
                        entry -> new JsArray(new ArrayList<>(List.of(new JsString(entry.name()), value(web, entry))))))
                .entriesAreTheIterator();
    }

    private static String name(WebApis web, List<JsValue> args) {
        return JsCoercion.toStr(arg(args, 0), web.getOps());
    }

    private static FormDataState.Entry entry(WebApis web, List<JsValue> args) {
        if (args.size() < 2) {
            throw new TypeErrorException("FormData expects a name and a value");
        }
        final var name = name(web, args);
        final var blob = NativeClass.stateOf(arg(args, 1), BlobState.class);
        if (blob == null) {
            return new FormDataState.Entry(name, JsCoercion.toStr(arg(args, 1), web.getOps()), null);
        }
        final var filename = arg(args, 2) instanceof JsUndefined
                ? blob.name() == null ? "blob" : blob.name()
                : JsCoercion.toStr(arg(args, 2), web.getOps());
        final var file = blob.name() != null && arg(args, 2) instanceof JsUndefined
                ? blob
                : blob.named(filename, System.currentTimeMillis());
        return new FormDataState.Entry(name, null, file);
    }

    private static JsValue value(WebApis web, FormDataState.Entry entry) {
        return entry.file() == null ? new JsString(entry.text()) : web.file().instance(entry.file());
    }

    private static JsValue iterator(WebApis web, FormDataState form, Function<FormDataState.Entry, JsValue> map) {
        final JsObject iterator = JsIterators
                .lazy(index -> index < form.size() ? map.apply(form.entryAt(index)) : null);
        return JsIterators.linkPrototype(iterator, web.formDataIterator());
    }
}
