package org.ccg.mpp.simplejs.builtins.web;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.Invoker;
import org.ccg.mpp.simplejs.builtins.IterableToList;
import org.ccg.mpp.simplejs.builtins.JsIterators;
import org.ccg.mpp.simplejs.builtins.JsonBuiltins;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.host.FetchStream;
import org.ccg.mpp.simplejs.host.RunResources;
import org.ccg.mpp.simplejs.internal.DeferredGlobals;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.LazyBuiltin;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class WebApis {
    public static final List<String> GLOBALS = List.of("TextEncoder", "TextDecoder", "atob", "btoa", "URL",
            "URLSearchParams", "Blob", "File", "FormData", "Headers", "Request", "Response", "EventTarget", "Event",
            "CustomEvent", "AbortController", "AbortSignal", "DOMException");
    public static final List<String> STREAM_GLOBALS = List.of("ReadableStream", "ReadableStreamDefaultReader",
            "ReadableStreamBYOBReader", "ReadableStreamDefaultController", "ReadableByteStreamController",
            "ReadableStreamBYOBRequest", "WritableStream", "WritableStreamDefaultWriter",
            "WritableStreamDefaultController", "TransformStream", "TransformStreamDefaultController",
            "ByteLengthQueuingStrategy", "CountQueuingStrategy", "TextEncoderStream", "TextDecoderStream",
            "CompressionStream", "DecompressionStream");
    public static final DeferredGlobals.Names DEFERRED_GLOBALS = DeferredGlobals.Names
            .of(java.util.stream.Stream.concat(GLOBALS.stream(), STREAM_GLOBALS.stream()).toList());

    private final InterpreterOps ops;
    private final Intrinsics intrinsics;
    private final Invoker invoker;
    private final IterableToList iterables;
    private final EventLoop eventLoop;
    private final LazyBuiltin streams;
    private final RunResources runResources;
    private NativeClass<TextCodecs.Encoder> textEncoder;
    private NativeClass<TextCodecs.Decoder> textDecoder;
    private NativeClass<SearchParams> searchParams;
    private NativeClass<UrlState> url;
    private NativeClass<BlobState> blob;
    private NativeClass<BlobState> file;
    private NativeClass<FormDataState> formData;
    private NativeClass<HeadersState> headers;
    private NativeClass<RequestState> request;
    private NativeClass<ResponseState> response;
    private NativeClass<EventTargetState> eventTarget;
    private NativeClass<EventState> event;
    private NativeClass<EventState> customEvent;
    private NativeClass<AbortSignalState> abortSignal;
    private NativeClass<AbortClasses.ControllerState> abortController;
    private NativeClass<DomExceptionClass.State> domException;
    private JsValue jsonParse;
    private JsObject headersIterator;
    private JsObject searchParamsIterator;
    private JsObject formDataIterator;

    public WebApis(InterpreterOps ops, Intrinsics intrinsics, Invoker invoker, IterableToList iterables,
            EventLoop eventLoop, LazyBuiltin streams, RunResources runResources) {
        this.ops = ops;
        this.intrinsics = intrinsics;
        this.invoker = invoker;
        this.iterables = iterables;
        this.eventLoop = eventLoop;
        this.streams = streams;
        this.runResources = runResources;
    }

    public JsValue deferredGlobal(String name) {
        return GLOBALS.contains(name) ? global(name) : ((JsObject) streams.get()).get(name);
    }

    record StreamStatus(boolean locked, boolean disturbed) {
        boolean unusable() {
            return locked || disturbed;
        }
    }

    private JsValue streamInternal(String name, JsValue... args) {
        final var internals = (JsObject) ((JsObject) streams.get()).get("internals");
        return ops.call(internals.get(name), JsUndefined.getInstance(), List.of(args));
    }

    JsObject byteStream(byte[] bytes, boolean charge) {
        return (JsObject) streamInternal("byteStreamOfBytes", charge ? uint8(bytes) : uncharged(bytes));
    }

    RunResources getRunResources() {
        return runResources;
    }

    JsObject pulledByteStream(NetworkBody body) {
        return (JsObject) streamInternal("byteStreamOfPulls", body.pullFunction(), body.cancelFunction());
    }

    public JsObject streamedResponse(int status, String statusText, Map<String, String> headerMap, FetchStream source,
            String url, long deadlineNanos, long fullReadCap, AbortSignalState signal) {
        final var body = new NetworkBody(this, source, deadlineNanos, fullReadCap, signal);
        return FetchClasses.streamed(this, status, statusText, headerMap, source.charset(), url, body);
    }

    JsObject consumedByteStream() {
        return (JsObject) streamInternal("consumedByteStream");
    }

    StreamStatus streamStatus(JsValue value) {
        if (!(value instanceof JsObject) || !streams.isResolved()) {
            return null;
        }
        final var status = streamInternal("streamState", value);
        if (!(status instanceof JsObject object)) {
            return null;
        }
        return new StreamStatus(object.get("locked") == JsBoolean.TRUE, object.get("disturbed") == JsBoolean.TRUE);
    }

    public boolean isReadableStream(JsValue value) {
        return streamStatus(value) != null;
    }

    public JsObject streamOf(RequestState request) {
        return request.getStream();
    }

    public java.io.InputStream uploadOf(JsValue stream) {
        final var status = streamStatus(stream);
        if (status == null || status.unusable()) {
            throw new TypeErrorException("fetch: the ReadableStream body is locked or has been read from");
        }
        final var queue = new QueueInputStream();
        streamInternal("pumpStream", stream, new JsNativeFunction("onChunk", (_, args) -> {
            final var bytes = bufferSource(args.isEmpty() ? JsUndefined.getInstance() : args.getFirst());
            return JsBoolean.of(bytes != null && queue.offer(bytes));
        }), new JsNativeFunction("onEnd", (_, _) -> {
            queue.finish();
            return JsUndefined.getInstance();
        }), new JsNativeFunction("onError", (_, _) -> {
            queue.fail();
            return JsUndefined.getInstance();
        }));
        return queue;
    }

    JsPromise readAllBytes(JsObject stream) {
        return (JsPromise) streamInternal("readAllBytes", stream);
    }

    List<JsValue> teeStream(JsObject stream) {
        return ((JsArray) streamInternal("teeStream", stream)).getElements();
    }

    InterpreterOps getOps() {
        return ops;
    }

    Intrinsics getIntrinsics() {
        return intrinsics;
    }

    Invoker getInvoker() {
        return invoker;
    }

    IterableToList getIterables() {
        return iterables;
    }

    EventLoop getEventLoop() {
        return eventLoop;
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
            case "Headers" -> headers().constructor();
            case "Request" -> request().constructor();
            case "Response" -> response().constructor();
            case "EventTarget" -> eventTarget().constructor();
            case "Event" -> event().constructor();
            case "CustomEvent" -> customEvent().constructor();
            case "AbortController" -> abortController().constructor();
            case "AbortSignal" -> abortSignal().constructor();
            case "DOMException" -> domExceptionClass().constructor();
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

    NativeClass<HeadersState> headers() {
        if (headers == null) {
            headers = HeadersClass.create(this);
        }
        return headers;
    }

    NativeClass<RequestState> request() {
        if (request == null) {
            request = FetchClasses.request(this);
        }
        return request;
    }

    NativeClass<ResponseState> response() {
        if (response == null) {
            response = FetchClasses.response(this);
        }
        return response;
    }

    NativeClass<EventTargetState> eventTarget() {
        if (eventTarget == null) {
            eventTarget = EventClasses.eventTarget(this);
        }
        return eventTarget;
    }

    NativeClass<EventState> event() {
        if (event == null) {
            event = EventClasses.event(this);
        }
        return event;
    }

    NativeClass<EventState> customEvent() {
        if (customEvent == null) {
            customEvent = EventClasses.customEvent(this, event().prototype());
        }
        return customEvent;
    }

    NativeClass<AbortSignalState> abortSignal() {
        if (abortSignal == null) {
            abortSignal = AbortClasses.signal(this, eventTarget().prototype());
        }
        return abortSignal;
    }

    NativeClass<AbortClasses.ControllerState> abortController() {
        if (abortController == null) {
            abortController = AbortClasses.controller(this);
        }
        return abortController;
    }

    NativeClass<DomExceptionClass.State> domExceptionClass() {
        if (domException == null) {
            domException = DomExceptionClass.create(this);
        }
        return domException;
    }

    public JsObject domException(String message, String name) {
        return domExceptionClass().instance(new DomExceptionClass.State(message, name));
    }

    JsObject newSignal() {
        return abortSignal().instance(new AbortSignalState());
    }

    JsObject newAbortEvent() {
        return event().instance(
                new EventState("abort", false, false, false, JsNull.getInstance(), System.currentTimeMillis()));
    }

    public JsValue jsonParse(String text) {
        if (jsonParse == null) {
            jsonParse = JsonBuiltins.create(ops, invoker, intrinsics.proto(Proto.OBJECT)).get("parse");
        }
        return invoker.call(jsonParse, JsUndefined.getInstance(), List.of(new JsString(text)));
    }

    public RequestState requestState(JsValue value) {
        return NativeClass.stateOf(value, RequestState.class);
    }

    public AbortSignalState signalState(JsValue value) {
        return NativeClass.stateOf(value, AbortSignalState.class);
    }

    public Map<String, String> headerMap(JsValue init) {
        return HeadersClass.from(this, init).toMap();
    }

    public static String normalizeMethod(String raw) {
        return FetchClasses.method(raw);
    }

    JsObject headersIterator() {
        if (headersIterator == null) {
            headersIterator = iteratorPrototype("Headers Iterator");
        }
        return headersIterator;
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
        final var proto = JsIterators.prototype(tag, intrinsics.proto(Proto.OBJECT));
        proto.setProto(intrinsics.proto(Proto.ARRAY_ITERATOR).getProto());
        return proto;
    }

    public JsTypedArray uint8(byte[] bytes) {
        ops.charge(bytes.length);
        return uncharged(bytes);
    }

    private JsTypedArray uncharged(byte[] bytes) {
        final var view = new JsTypedArray(JsTypedArray.Kind.UINT8, new JsArrayBuffer(bytes), 0, bytes.length)
                .withOps(ops);
        view.setProto(intrinsics.typedArrayProto(JsTypedArray.Kind.UINT8));
        return view;
    }

    public JsArrayBuffer arrayBuffer(byte[] bytes) {
        ops.charge(bytes.length);
        return new JsArrayBuffer(bytes.clone());
    }

    public static byte[] bufferSource(JsValue value) {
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
        final var function = new JsNativeFunction(name, (thisArg, args) -> {
            if (args.isEmpty()) {
                throw new TypeErrorException(
                        "Failed to execute '" + name + "': 1 argument required, but only 0 present.");
            }
            return body.apply(thisArg, args);
        });
        function.setLength(1);
        return function;
    }
}
