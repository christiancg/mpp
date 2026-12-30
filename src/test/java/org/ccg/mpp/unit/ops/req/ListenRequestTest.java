package org.ccg.mpp.unit.ops.req;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.ListenRequest;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.junit.jupiter.api.Test;

public class ListenRequestTest {

    @Test
    public void constructor_setsTypeAndCoordinates() {
        final var req = new ListenRequest("myProject", "myColl");

        assertEquals(OperationType.LISTEN, req.getType());
        assertEquals("myProject", req.getProjectName());
        assertEquals("myColl", req.getCollectionName());
    }

    @Test
    public void pipeline_getterSetterRoundTrip() {
        final var req = new ListenRequest("project", "coll");
        final List<BaseAggregationStep> steps = List.of(new FilterAggregationStep(null));

        req.setPipeline(steps);

        assertEquals(steps, req.getPipeline());
    }

    @Test
    public void pipeline_defaultIsNull() {
        final var req = new ListenRequest("project", "coll");

        assertNull(req.getPipeline());
    }
}
