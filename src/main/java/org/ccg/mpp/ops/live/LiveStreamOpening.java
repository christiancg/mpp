package org.ccg.mpp.ops.live;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.EntrypointDefinition;
import org.ccg.mpp.data.ProcedureDefinition;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ex.InvalidCommandException;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.listen.ResultHasher;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.admin.ListenOperationHelper;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.entrypoint.InvalidEnvelopeException;
import org.ccg.mpp.ops.entrypoint.ReplyEnvelope;
import org.ccg.mpp.ops.req.ListenRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.ops.resp.ListenResponse;
import org.ccg.mpp.simplejs.host.LiveDecision;

public final class LiveStreamOpening {
    private static final String EVENT_STREAM = "text/event-stream; charset=utf-8";
    private final LiveStreams streams = IocContainer.get(LiveStreams.class);
    private final ListenManager listenManager = IocContainer.get(ListenManager.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final EJson eJson = IocContainer.get(EJson.class);
    private final Logger logger = Logger.logFor(LiveStreamOpening.class);
    private final EntrypointDefinition entrypoint;
    private final ProcedureDefinition procedure;
    private final String projectName;
    private final Map<String, String> lastHashes;
    private final LiveDecision decision;
    private LiveStream opened;
    private String failureReason;

    private static final class OpeningFailed extends Exception {
        @Serial
        private static final long serialVersionUID = 1L;

        OpeningFailed(String reason) {
            super(reason, null, false, false);
        }
    }

    private record Registered(UUID listenId, ListenResponse response, boolean ordered) {
    }

    public LiveStreamOpening(EntrypointDefinition entrypoint, ProcedureDefinition procedure, String projectName,
            String lastEventId, int maxQueries) {
        this.entrypoint = entrypoint;
        this.procedure = procedure;
        this.projectName = projectName;
        this.lastHashes = lastHashesOf(lastEventId);
        this.decision = new LiveDecision(maxQueries);
    }

    public LiveDecision decision() {
        return decision;
    }

    public LiveStream opened() {
        return opened;
    }

    public String failureReason() {
        return failureReason;
    }

    public ReplyEnvelope open(LiveDecision.Stream decided, String runId) {
        final var stream = streams.newStream(new LiveStream.Origin(projectName, entrypoint.getName(),
                entrypoint.getVersion(), procedure.getName(), procedure.getVersion(), entrypoint.getDefiner()));
        stream.attach(listenManager.openOutlet(stream));
        try {
            final var headers = headersOf(decided.headers());
            final var listenIds = new ArrayList<UUID>();
            final var guardEnded = decided.whileQuery() != null && guardEnded(stream, decided.whileQuery(), listenIds);
            for (final var query : decided.queries().entrySet()) {
                if (guardEnded) {
                    stream.nameEvent(query.getKey());
                    continue;
                }
                final var registered = register(stream, query.getKey(), query.getValue());
                listenIds.add(registered.listenId());
                stream.addEvent(query.getKey(), registered.listenId());
                queueFirst(stream, query.getKey(), registered);
            }
            if (guardEnded) {
                stream.endAll(LiveStream.WHILE_ENDED);
            }
            listenIds.forEach(listenManager::markDelivered);
            streams.opened(stream);
            opened = stream;
            return ReplyEnvelope.served(HttpResponse.streamedUntilClosed(200, headers, stream));
        } catch (OpeningFailed e) {
            failureReason = e.getMessage();
            stream.abandon();
            logger.warning("Live entrypoint '" + entrypoint.getName() + "' in project '" + projectName
                    + "' could not open its stream (run " + runId + "): " + e.getMessage());
            return ReplyEnvelope.failure(runId);
        }
    }

    private boolean guardEnded(LiveStream stream, LiveDecision.LiveQuery whileQuery, List<UUID> listenIds)
            throws OpeningFailed {
        final var guard = register(stream, "while", whileQuery);
        listenIds.add(guard.listenId());
        stream.guardWith(guard.listenId(), ResultHasher.hash(List.of(), guard.ordered()));
        return guard.response().getResults().isEmpty();
    }

    private Registered register(LiveStream stream, String name, LiveDecision.LiveQuery query) throws OpeningFailed {
        if (query.projectName() != null && !projectName.equals(query.projectName())) {
            throw new OpeningFailed("the '" + name + "' query may only read project '" + projectName + "'");
        }
        final ListenRequest request;
        try {
            request = (ListenRequest) RequestParser.parseRequest(listenMessage(query));
        } catch (InvalidCommandException | ClassCastException e) {
            throw new OpeningFailed("the '" + name + "' query is invalid: " + e.getMessage());
        }
        final var validation = RequestValidator.validate(request);
        if (!validation.isValid()) {
            throw new OpeningFailed("the '" + name + "' query is invalid: " + validation.getErrorMessage());
        }
        final var definer = cache.getAdminUserEntry(entrypoint.getDefiner());
        if (definer == null || !AuthorizationChecker.check(request, definer).isAllowed()) {
            throw new OpeningFailed(
                    "the definer '" + entrypoint.getDefiner() + "' cannot read the '" + name + "' query's collections");
        }
        final var response = ListenOperationHelper.openForOutlet(request, stream.outletId(), entrypoint.getDefiner());
        if (!(response instanceof ListenResponse listening)) {
            throw new OpeningFailed("the '" + name + "' query was refused: " + response.getMessage());
        }
        return new Registered(UUID.fromString(listening.getListenId()), listening,
                ResultHasher.ordersResults(request.getAggregationSteps()));
    }

    private void queueFirst(LiveStream stream, String name, Registered registered) throws OpeningFailed {
        if (registered.response().getResultHash().equals(lastHashes.get(name))) {
            return;
        }
        try (var encoded = ResultHasher.encode(registered.response().getResults(), registered.ordered())) {
            final var body = encoded.body();
            if (body.length() > streams.maxEventBytes()) {
                throw new OpeningFailed(
                        "the '" + name + "' result is " + body.length() + " bytes, over liveMaxEventBytes");
            }
            stream.queue(name, encoded.hash(), Arrays.copyOf(body.bytes(), body.length()));
        }
    }

    private String listenMessage(LiveDecision.LiveQuery query) {
        final var message = new JsonObject();
        message.add("type", new JsonString("LISTEN"));
        message.add("projectName", new JsonString(projectName));
        message.add("collectionName", new JsonString(query.collectionName()));
        message.add("aggregationSteps", query.steps());
        return eJson.toJson(message);
    }

    private static Map<String, List<String>> headersOf(JsonObject declared) throws OpeningFailed {
        final Map<String, List<String>> headers;
        try {
            headers = new LinkedHashMap<>(ReplyEnvelope.of(200, declared, null).headers());
        } catch (InvalidEnvelopeException e) {
            throw new OpeningFailed("stream() headers cannot be sent: " + e.getMessage());
        }
        headers.put(HttpResponse.CONTENT_TYPE, List.of(EVENT_STREAM));
        headers.put("Cache-Control", List.of("no-cache"));
        headers.put("X-Accel-Buffering", List.of("no"));
        return headers;
    }

    private static Map<String, String> lastHashesOf(String lastEventId) {
        final var hashes = new HashMap<String, String>();
        if (lastEventId == null) {
            return hashes;
        }
        final var separator = lastEventId.lastIndexOf(LiveEventFormat.ID_SEPARATOR);
        if (separator > 0) {
            hashes.put(lastEventId.substring(0, separator), lastEventId.substring(separator + 1));
        }
        return hashes;
    }
}
