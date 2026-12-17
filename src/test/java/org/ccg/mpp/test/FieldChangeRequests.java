package org.ccg.mpp.test;

import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SaveRequest;

public final class FieldChangeRequests {
    private static final EJson eJson = IocContainer.get(EJson.class);

    private FieldChangeRequests() {
    }

    public static String json(String singleQuoted) {
        return singleQuoted.replace('\'', '"');
    }

    public static JsonObject document(String singleQuoted) {
        return eJson.fromJson(json(singleQuoted), JsonObject.class);
    }

    public static SaveRequest request(String members) {
        return (SaveRequest) RequestParser.parseRequest(saveMessage(members));
    }

    public static String saveMessage(String members) {
        return json("{'type':'SAVE','projectName':'" + TestGlobals.PROJECT + "','collectionName':'" + TestGlobals.COLL
                + "'," + members + "}");
    }

    public static String increment(String field, int by) {
        return "'set':[{'fieldName':'" + field + "','operator':{'type':'SUM','operands':['" + field + "'," + by
                + "]}}]";
    }

    public static String compare(String field, String type, String value) {
        return "{'fieldOperatorType':'" + type + "','field':'" + field + "','value':" + value + "}";
    }
}
