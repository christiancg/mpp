package org.ccg.mpp.unit.ops.resp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.ccg.mpp.analyze.AnalyzeResult;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.OutboundQueue;
import org.ccg.mpp.data.FileEncoding;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.PkIndexRebuildPlan;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.resp.AggregateAnalyzeResponse;
import org.ccg.mpp.ops.resp.AggregateResponse;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.ccg.mpp.ops.resp.CallProcedureResponse;
import org.ccg.mpp.ops.resp.CancelScriptRunResponse;
import org.ccg.mpp.ops.resp.CloseConnectionResponse;
import org.ccg.mpp.ops.resp.CloseLiveStreamsResponse;
import org.ccg.mpp.ops.resp.ConditionalDeleteResponse;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.DeleteFileResponse;
import org.ccg.mpp.ops.resp.DeleteResponse;
import org.ccg.mpp.ops.resp.FileInfo;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.GetProjectStatsResponse;
import org.ccg.mpp.ops.resp.GetSchemaResponse;
import org.ccg.mpp.ops.resp.ListCollectionsResponse;
import org.ccg.mpp.ops.resp.ListEntrypointsResponse;
import org.ccg.mpp.ops.resp.ListFilesResponse;
import org.ccg.mpp.ops.resp.ListMiddlewaresResponse;
import org.ccg.mpp.ops.resp.ListProceduresResponse;
import org.ccg.mpp.ops.resp.ListProjectsResponse;
import org.ccg.mpp.ops.resp.ListResourcesResponse;
import org.ccg.mpp.ops.resp.ListSchedulesResponse;
import org.ccg.mpp.ops.resp.ListScriptRunsResponse;
import org.ccg.mpp.ops.resp.ListSharedModulesResponse;
import org.ccg.mpp.ops.resp.ListStaticMountsResponse;
import org.ccg.mpp.ops.resp.ListTransactionsResponse;
import org.ccg.mpp.ops.resp.ListTriggerRunsResponse;
import org.ccg.mpp.ops.resp.ListTriggersResponse;
import org.ccg.mpp.ops.resp.ListUsersResponse;
import org.ccg.mpp.ops.resp.ListenEndedResponse;
import org.ccg.mpp.ops.resp.ListenResponse;
import org.ccg.mpp.ops.resp.MakeDirectoryResponse;
import org.ccg.mpp.ops.resp.MoveFileResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.PkReindexResponse;
import org.ccg.mpp.ops.resp.ReadFileResponse;
import org.ccg.mpp.ops.resp.ReadSnapshotResponse;
import org.ccg.mpp.ops.resp.ReindexResponse;
import org.ccg.mpp.ops.resp.ResolveTriggerRunResponse;
import org.ccg.mpp.ops.resp.RunScriptResponse;
import org.ccg.mpp.ops.resp.SaveEntrypointResponse;
import org.ccg.mpp.ops.resp.SaveMiddlewareResponse;
import org.ccg.mpp.ops.resp.SaveProcedureResponse;
import org.ccg.mpp.ops.resp.SaveResourceResponse;
import org.ccg.mpp.ops.resp.SaveResponse;
import org.ccg.mpp.ops.resp.SaveScheduleResponse;
import org.ccg.mpp.ops.resp.SaveSchemaResponse;
import org.ccg.mpp.ops.resp.SaveSharedModuleResponse;
import org.ccg.mpp.ops.resp.SaveStaticMountResponse;
import org.ccg.mpp.ops.resp.SaveTriggerResponse;
import org.ccg.mpp.ops.resp.ServerInfoResponse;
import org.ccg.mpp.ops.resp.SetProjectQuotasResponse;
import org.ccg.mpp.ops.resp.StartSnapshotResponse;
import org.ccg.mpp.ops.resp.StartTransactionResponse;
import org.ccg.mpp.ops.resp.StatFileResponse;
import org.ccg.mpp.ops.resp.StopListenResponse;
import org.ccg.mpp.ops.resp.TestTriggerResponse;
import org.ccg.mpp.ops.resp.WriteFileResponse;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.Test;

public class ResponseBytesTest {
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final Path RESPONSE_SOURCES = Path.of("src/main/java/org/ccg/mpp/ops/resp");
    private static final Pattern SUBCLASS = Pattern.compile("public class (\\w+) extends (\\w+Response)\\b");
    private static final String DOCUMENT = """
            {"_id":"doc-1","name":"界面 ünïcødé","emoji":"😀 ok","quote":"say \\"hi\\"\\n\\ttab \\u0001",
            "n":42,"neg":-7,"pi":3.141592653589793,"big":12345678901234567890,"tiny":1e-7,"flag":true,
            "off":false,"nothing":null,"nested":{"arr":[1,"two",{"three":3.5}],"empty":[],"none":{}},
            "where":"#geo(10.5,20.25)","vec":"#vector(0.5,1,-2)"}""";

    private static JsonObject document(String id) {
        final var document = eJson.fromJson(DOCUMENT, JsonObject.class);
        document.addProperty("_id", id);
        document.addProperty("lone", "a\uD800b\uDC00c\uDBFF");
        return document;
    }

    private static AnalyzeResult analyzeResult() {
        final var result = new AnalyzeResult();
        result.setStartedAt(1);
        result.setEndedAt(5);
        result.setDurationMs(4);
        result.setIndexesUsed(List.of("name"));
        result.setLocksAcquired(List.of("project|coll"));
        result.setSuggestions(List.of("index 界"));
        return result;
    }

    private static List<OperationResponse> fixture() {
        return Stream.concat(coreResponses().stream(), DebugResponseSamples.all().stream()).toList();
    }

    private static List<OperationResponse> coreResponses() {
        final var doc = document("doc-1");
        final var rows = List.of(doc, document("doc-2"), new JsonObject());
        final var logs = List.of("log 界", "😀");
        return List.of(new OperationResponse(OperationType.LIST_PROJECTS, ErrorCode.ERROR_FINDING_DOCUMENT),
                OperationResponse.ok(OperationType.CREATE_PROJECT, "créé 界"),
                new OperationResponse(OperationType.SAVE, ErrorCode.ERROR_FINDING_DOCUMENT, "détail \uD800"),
                new AggregateResponse("ok", rows), new AggregateResponse("ok", List.of()),
                new AggregateAnalyzeResponse("ok", rows, analyzeResult()),
                new BulkSaveResponse("ok", List.of("a", "界"), List.of("c")),
                new CallProcedureResponse("ok", doc, logs, false, "run-1"),
                new CallProcedureResponse("failed", ErrorCode.ERROR_FINDING_DOCUMENT, logs, true, "run-2",
                        List.of("at x")),
                new CancelScriptRunResponse("ok", true), new CloseLiveStreamsResponse("ok", 3L),
                new CloseConnectionResponse(), new DeleteResponse("ok"), new ConditionalDeleteResponse(42L),
                new ConditionalSaveResponse(42L), new FindByIdResponse("ok", doc), new FindByIdResponse("ok", null),
                new GetProjectStatsResponse("ok", doc), new GetSchemaResponse("ok", doc),
                new SetProjectQuotasResponse("ok", "project1", doc),
                new ListCollectionsResponse("ok", List.of("c1", "c2")),
                new ListProjectsResponse("ok", List.of("project1")), new ListProceduresResponse("ok", rows),
                new ListSchedulesResponse("ok", rows), new ListEntrypointsResponse("ok", rows),
                new ListMiddlewaresResponse("ok", rows), new SaveMiddlewareResponse("ok", 3L, 4L),
                new ListStaticMountsResponse("ok", rows), new SaveStaticMountResponse("ok", 5L),
                new ListSharedModulesResponse("ok", rows), new SaveSharedModuleResponse("ok", 5L),
                new ListResourcesResponse("ok", rows), new SaveResourceResponse("ok", 6L),
                new ListScriptRunsResponse("ok", rows), new ListTransactionsResponse("ok", rows),
                new ListTriggerRunsResponse("ok", rows), new ListTriggersResponse("ok", rows),
                new ListUsersResponse("ok", rows), new ListenEndedResponse("listen-1", "collection dropped"),
                new ListenResponse("listen-1", rows, "hash", true), new ListenResponse("listen-2", rows, "h", false),
                new PkReindexResponse("ok", List.of("f"),
                        new PkIndexRebuildPlan(List.of(), 2, true, List.of(), List.of())),
                new ReindexResponse("ok", List.of("f", "g")), new ResolveTriggerRunResponse("ok", false),
                new ServerInfoResponse("ok", doc), new RunScriptResponse("ok", doc, logs, true, "run-3"),
                new RunScriptResponse("failed", ErrorCode.ERROR_FINDING_DOCUMENT, logs, false, "run-4"),
                new SaveProcedureResponse("ok", 3L), new SaveResponse("ok", "doc-1", true),
                new SaveScheduleResponse("ok", 5L), new SaveEntrypointResponse("ok", 2L, 7L),
                new SaveSchemaResponse("ok", List.of("warning 界")), new SaveTriggerResponse("ok", 4L, "alice"),
                new StartTransactionResponse("ok", "tx-1"),
                new StartSnapshotResponse("ok", "snap-1", List.of("c1", "界")),
                new ReadSnapshotResponse("ok", rows, "doc-2", false),
                new ReadSnapshotResponse("ok", List.of(), null, true), new StopListenResponse(),
                new TestTriggerResponse("ok", "ALLOW", doc, "because", logs, false, List.of("at y")),
                new WriteFileResponse("/a/界.txt", "12", 3L),
                new ReadFileResponse("/a/b", "12", 9L, 2L, "Y29udGVudA==", FileEncoding.BASE64, false),
                new StatFileResponse(new FileInfo("/a", "DIRECTORY", 0L, "11", 5L)),
                new ListFilesResponse(List.of(new FileInfo("/a/b", "FILE", 9L, "12", 6L)), "/a/b"),
                new ListFilesResponse(List.of(), null), new DeleteFileResponse(2), new MoveFileResponse("/c", "13", 2),
                new MakeDirectoryResponse("/d/e", "14", 2));
    }

    @Test
    public void responsesAreByteIdenticalToTheStringPath() {
        for (final var response : fixture()) {
            final var legacy = eJson.toJson(response).getBytes(StandardCharsets.UTF_8);
            assertArrayEquals(legacy, eJson.toJsonBytes(response, response.estimatedJsonChars()),
                    response.getClass().getSimpleName());
            final var frame = OutboundQueue.frameOf(response);
            assertArrayEquals(legacy, Arrays.copyOf(frame.bytes(), frame.length()),
                    response.getClass().getSimpleName());
            assertArrayEquals(legacy, eJson.toJsonBytes(response, 0), response.getClass().getSimpleName());
        }
    }

    @Test
    public void test_the_queued_wire_bytes_equal_what_the_buffered_writer_wrote() throws IOException {
        final var legacy = new ByteArrayOutputStream();
        final var writer = new BufferedWriter(new OutputStreamWriter(legacy, StandardCharsets.UTF_8));
        final var queued = new ByteArrayOutputStream();
        final var queue = TestUtils.inlineOutbound(queued);
        for (final var response : fixture()) {
            writer.write(eJson.toJson(response));
            writer.write(Globals.NEWLINE);
            queue.offer(OutboundQueue.frameOf(response));
        }
        writer.flush();
        assertArrayEquals(legacy.toByteArray(), queued.toByteArray());
    }

    @Test
    public void test_the_fixture_covers_every_response_subclass() throws IOException {
        final var declared = new TreeSet<String>();
        try (var sources = Files.list(RESPONSE_SOURCES)) {
            for (final var source : sources.toList()) {
                final var matcher = SUBCLASS.matcher(Files.readString(source));
                if (matcher.find()) {
                    declared.add(matcher.group(1));
                }
            }
        }
        final var covered = new TreeSet<String>();
        fixture().forEach(response -> covered.add(response.getClass().getSimpleName()));
        covered.remove(OperationResponse.class.getSimpleName());
        assertEquals(declared, covered);
    }
}
