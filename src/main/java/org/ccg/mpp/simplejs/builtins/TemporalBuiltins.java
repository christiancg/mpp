package org.ccg.mpp.simplejs.builtins;

import java.util.List;
import org.ccg.mpp.simplejs.internal.GlobalSink;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;

public final class TemporalBuiltins {
    private TemporalBuiltins() {
    }

    public static final List<String> NAMES = List.of("Temporal");

    public static JsObject install(GlobalSink global, Intrinsics intrinsics, InterpreterOps ops) {
        final var temporal = new JsObject();
        temporal.setProto(intrinsics.proto(Proto.OBJECT));
        installCtor(temporal, "Duration", TemporalDurationBuiltins.create(ops),
                intrinsics.proto(Proto.TEMPORAL_DURATION));
        installCtor(temporal, "PlainTime", TemporalPlainTimeBuiltins.create(ops),
                intrinsics.proto(Proto.TEMPORAL_PLAIN_TIME));
        installCtor(temporal, "PlainDate", TemporalPlainDateBuiltins.create(ops),
                intrinsics.proto(Proto.TEMPORAL_PLAIN_DATE));
        installCtor(temporal, "Instant", TemporalInstantBuiltins.create(ops), intrinsics.proto(Proto.TEMPORAL_INSTANT));
        installCtor(temporal, "PlainYearMonth", TemporalPlainYearMonthBuiltins.create(ops),
                intrinsics.proto(Proto.TEMPORAL_PLAIN_YEAR_MONTH));
        installCtor(temporal, "PlainMonthDay", TemporalPlainMonthDayBuiltins.create(ops),
                intrinsics.proto(Proto.TEMPORAL_PLAIN_MONTH_DAY));
        installCtor(temporal, "PlainDateTime", TemporalPlainDateTimeBuiltins.create(ops),
                intrinsics.proto(Proto.TEMPORAL_PLAIN_DATE_TIME));
        installCtor(temporal, "ZonedDateTime", TemporalZonedDateTimeBuiltins.create(ops),
                intrinsics.proto(Proto.TEMPORAL_ZONED_DATE_TIME));
        final var now = new JsObject();
        now.setProto(intrinsics.proto(Proto.OBJECT));
        TemporalNowBuiltins.install(now, ops);
        Intrinsics.defineNamespaceTag(now, "Temporal.Now");
        temporal.defineValue("Now", now);
        temporal.setFlags("Now", JsObject.PropertyFlags.HIDDEN);
        Intrinsics.defineNamespaceTag(temporal, "Temporal");
        global.declareBuiltin("Temporal", temporal);
        return temporal;
    }

    private static void installCtor(JsObject temporal, String name, JsNativeFunction ctor, JsObject proto) {
        ctor.setPrototype(proto);
        ctor.markConstructor();
        proto.deferSetup(target -> {
            target.defineValue("constructor", ctor);
            target.setFlags("constructor", JsObject.PropertyFlags.HIDDEN);
        });
        temporal.defineValue(name, ctor);
        temporal.setFlags(name, JsObject.PropertyFlags.HIDDEN);
    }
}
