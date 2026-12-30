package org.ccg.mpp.client;

import java.util.Base64;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public final class FileRequests {
    public static final String PATH = "path";
    public static final String ENTRIES = "entries";
    public static final String NEXT = "next";
    public static final String KIND = "kind";
    public static final String VERSION = "version";
    public static final String SIZE = "size";
    public static final String CONTENT = "content";
    public static final String EOF = "eof";
    public static final String DELETED_COUNT = "deletedCount";
    public static final String DIRECTORY = "DIRECTORY";
    public static final String NO_SUCH_FILE = "404-14";
    public static final int LIST_LIMIT = 10_000;
    private static final String RECURSIVE = "recursive";
    private static final String MODE = "mode";
    private static final String ENCODING = "encoding";
    private static final String BASE64 = "base64";

    private FileRequests() {
    }

    public static JsonObject listFiles(String project, String path, String after) {
        final var request = Requests.onProject("LIST_FILES", project);
        request.add(PATH, new JsonString(path));
        request.add(RECURSIVE, JsonBoolean.TRUE);
        request.add("limit", new JsonNumber(LIST_LIMIT));
        if (after != null) {
            request.add("after", new JsonString(after));
        }
        return request;
    }

    public static JsonObject readFile(String project, String path, long offset, int length) {
        final var request = Requests.onProject("READ_FILE", project);
        request.add(PATH, new JsonString(path));
        request.add("offset", new JsonNumber(offset));
        request.add("length", new JsonNumber(length));
        request.add(ENCODING, new JsonString(BASE64));
        return request;
    }

    public static JsonObject writeFile(String project, String path, byte[] content, String mode) {
        final var request = Requests.onProject("WRITE_FILE", project);
        request.add(PATH, new JsonString(path));
        request.add(CONTENT, new JsonString(Base64.getEncoder().encodeToString(content)));
        request.add(ENCODING, new JsonString(BASE64));
        request.add(MODE, new JsonString(mode));
        return request;
    }

    public static JsonObject moveFile(String project, String from, String to) {
        final var request = Requests.onProject("MOVE_FILE", project);
        request.add("from", new JsonString(from));
        request.add("to", new JsonString(to));
        request.add("overwrite", JsonBoolean.TRUE);
        return request;
    }

    public static JsonObject makeDirectory(String project, String path) {
        final var request = Requests.onProject("MAKE_DIRECTORY", project);
        request.add(PATH, new JsonString(path));
        request.add("createParents", JsonBoolean.TRUE);
        return request;
    }

    public static JsonObject deleteFile(String project, String path) {
        final var request = Requests.onProject("DELETE_FILE", project);
        request.add(PATH, new JsonString(path));
        request.add(RECURSIVE, JsonBoolean.TRUE);
        return request;
    }
}
