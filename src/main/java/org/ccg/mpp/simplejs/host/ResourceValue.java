package org.ccg.mpp.simplejs.host;

import org.ccg.mpp.ejson.elements.JsonBaseElement;

public sealed interface ResourceValue {
    record Config(JsonBaseElement value) implements ResourceValue {
    }

    record Secret(JsonBaseElement value) implements ResourceValue {
    }

    record Service(ServiceEndpoint endpoint) implements ResourceValue {
    }
}
