package org.ccg.mpp.simplejs.builtins.web;

import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.Invoker;
import org.ccg.mpp.simplejs.builtins.IterableToList;
import org.ccg.mpp.simplejs.builtins.JsIterators;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsValue;

public final class WebApis {
    public static final List<String> GLOBALS = List.of("TextEncoder", "TextDecoder", "atob", "btoa", "URL",
            "URLSearchParams", "Blob", "File", "FormData");

    final InterpreterOps ops;
    final Intrinsics intrinsics;
    final Invoker invoker;
    final IterableToList iterables;
    final EventLoop eventLoop;
    private NativeClass<TextCodecs.Encoder> textEncoder;
    private NativeClass<TextCodecs.Decoder> textDecoder;
    private NativeClass<SearchParams> searchParams;
    private NativeClass<UrlState> url;
    private NativeClass<BlobState> blob;
    private NativeClass<BlobState> file;
    private NativeClass<FormDataState> formData;
    private JsObject searchParamsIterator;
    private JsObject formDataIterator;

    public WebApis(InterpreterOps ops, Intrinsics intrinsics, Invoker invoker, IterableToList iterables,
            EventLoop eventLoop) {
        this.ops = ops;
        this.intrinsics = intrinsics;
        this.invoker = invoker;
        this.iterables = iterables;
        this.eventLoop = eventLoop;
    }

    public JsObject newBlob(byte[] bytes, String type) {
        ops.charge(bytes.length);
        return blob().instance(new BlobState(bytes, BlobClass.normalizedType(type == null ? "" : type), null, 0));
    }

    public JsValue global(String name) {
        return switch (name) {
            case "TextEncoder" -> textEncoder().constructor();
            case "TextDecoder" -> textDecoder().constructor();
            case "atob" -> Base64Functions.atob(this);
            case "btoa" -> Base64Functions.btoa(this);
            case "URL" -> url().constructor();
            case "URLSearchParams" -> searchParams().constructor();
            case "Blob" -> blob().constructor();
            case "File" -> file().constructor();
            case "FormData" -> formData().constructor();
            default -> throw new IllegalArgumentException(name);
        };
    }

    NativeClass<TextCodecs.Encoder> textEncoder() {
        if (textEncoder == null) {
            textEncoder = TextCodecs.encoderClass(this);
        }
        return textEncoder;
    }

    NativeClass<TextCodecs.Decoder> textDecoder() {
        if (textDecoder == null) {
            textDecoder = TextCodecs.decoderClass(this);
        }
        return textDecoder;
    }

    NativeClass<SearchParams> searchParams() {
        if (searchParams == null) {
            searchParams = SearchParamsClass.create(this);
        }
        return searchParams;
    }

    NativeClass<UrlState> url() {
        if (url == null) {
            url = UrlClass.create(this);
        }
        return url;
    }

    NativeClass<BlobState> blob() {
        if (blob == null) {
            blob = BlobClass.blob(this);
        }
        return blob;
    }

    NativeClass<BlobState> file() {
        if (file == null) {
            file = BlobClass.file(this, blob().prototype());
        }
        return file;
    }

    NativeClass<FormDataState> formData() {
        if (formData == null) {
            formData = FormDataClass.create(this);
        }
        return formData;
    }

    JsObject searchParamsIterator() {
        if (searchParamsIterator == null) {
            searchParamsIterator = iteratorPrototype("URLSearchParams Iterator");
        }
        return searchParamsIterator;
    }

    JsObject formDataIterator() {
        if (formDataIterator == null) {
            formDataIterator = iteratorPrototype("FormData Iterator");
        }
        return formDataIterator;
    }

    private JsObject iteratorPrototype(String tag) {
        final var proto = JsIterators.prototype(tag, intrinsics.objectProto);
        proto.setProto(intrinsics.arrayIteratorProto.getProto());
        return proto;
    }

    JsTypedArray uint8(byte[] bytes) {
        ops.charge(bytes.length);
        final var view = new JsTypedArray(JsTypedArray.Kind.UINT8, new JsArrayBuffer(bytes), 0, bytes.length)
                .withOps(ops);
        view.setProto(intrinsics.typedArrayProto(JsTypedArray.Kind.UINT8));
        return view;
    }

    JsArrayBuffer arrayBuffer(byte[] bytes) {
        ops.charge(bytes.length);
        return new JsArrayBuffer(bytes.clone());
    }

    static byte[] bufferSource(JsValue value) {
        return switch (value) {
            case JsTypedArray typed -> copy(typed.getBuffer(), typed.byteOffset(), typed.byteLength());
            case JsDataView view -> copy(view.getBuffer(), view.byteOffset(), view.byteLength());
            case JsArrayBuffer buffer -> copy(buffer, 0, buffer.byteLength());
            default -> null;
        };
    }

    private static byte[] copy(JsArrayBuffer buffer, int offset, int length) {
        return buffer.isDetached() ? new byte[0] : Arrays.copyOfRange(buffer.getBytes(), offset, offset + length);
    }

    static JsNativeFunction unaryFunction(String name, BiFunction<JsValue, List<JsValue>, JsValue> body) {
        final var function = new JsNativeFunction(name, body);
        function.setLength(1);
        return function;
    }
}
