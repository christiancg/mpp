import { upload, type UploadSink } from "../internal/chunked-upload.js";
import type { ClientContext } from "../internal/client-context.js";
import { uploadDirectory, type DirectorySink } from "../internal/directory-upload.js";
import {
    deleteFile,
    fileContent,
    listFiles,
    makeDirectory,
    moveFile,
    readFile,
    statFile,
    writeFile,
    type FileEncoding,
} from "../internal/file-request-encoder.js";
import {
    bytesToText,
    decodeBase64,
    directoryCreated,
    entries,
    moved,
    range,
    stat,
    written,
} from "../internal/file-replies.js";
import { numberOf, textOf } from "../internal/response-decoder.js";
import { readWhole } from "../internal/windowed-read.js";
import type { JsonObject } from "../internal/values-codec.js";
import {
    FileWriteMode,
    type DirectoryCreated,
    type DirectoryUploadResult,
    type FileDeleteOptions,
    type FileListOptions,
    type FileMoved,
    type FileMoveOptions,
    type FileRange,
    type FileInfo,
    type FileWriteOptions,
    type FileWritten,
    type DirectoryUploadOptions,
} from "./types.js";

export class ProjectFiles {
    readonly #context: ClientContext;
    readonly #project: string;

    constructor(context: ClientContext, project: string) {
        this.#context = context;
        this.#project = project;
    }

    async write(path: string, content: Uint8Array | string, options: FileWriteOptions = {}): Promise<FileWritten> {
        const reply = await this.#context.channel.send(
            "WRITE_FILE",
            writeFile(this.#project, path, fileContent(content), options),
        );
        return written(reply);
    }

    append(path: string, content: Uint8Array | string): Promise<FileWritten> {
        return this.write(path, content, { mode: FileWriteMode.APPEND });
    }

    upload(path: string, source: AsyncIterable<Uint8Array> | ReadableStream<Uint8Array>): Promise<FileWritten> {
        const sink: UploadSink = {
            write: (target, chunk, mode) => this.write(target, chunk, { mode }),
            move: (from, to) => this.move(from, to, { overwrite: true }),
            discard: (target) => this.delete(target),
        };
        return upload(sink, path, source);
    }

    uploadDirectory(
        local: string,
        remote: string,
        options: DirectoryUploadOptions = {},
    ): Promise<DirectoryUploadResult> {
        const sink: DirectorySink = {
            makeDirectory: (path) => this.makeDirectory(path),
            upload: (path, source) => this.upload(path, source),
            list: (path) => this.list(path, { recursive: true }),
            delete: (path, recursive) => this.delete(path, { recursive }),
        };
        return uploadDirectory(sink, local, remote, options);
    }

    read(path: string): Promise<Uint8Array> {
        return readWhole(path, (offset, length) => this.readRange(path, offset, length));
    }

    async readText(path: string): Promise<string> {
        return bytesToText(await this.read(path));
    }

    async readRange(path: string, offset: number, length: number): Promise<FileRange<Uint8Array>> {
        const reply = await this.#read(path, offset, length, "base64");
        return range(reply, decodeBase64(textOf(reply.content) ?? ""));
    }

    async readTextRange(path: string, offset: number, length: number): Promise<FileRange<string>> {
        const reply = await this.#read(path, offset, length, "utf8");
        return range(reply, textOf(reply.content) ?? "");
    }

    async stat(path: string): Promise<FileInfo> {
        return stat(await this.#context.channel.send("STAT_FILE", statFile(this.#project, path)));
    }

    async *list(path = "/", options: FileListOptions = {}): AsyncGenerator<FileInfo, void, undefined> {
        let after = options.after;
        for (;;) {
            const reply = await this.#context.channel.send(
                "LIST_FILES",
                listFiles(this.#project, path, options, after),
            );
            yield* entries(reply);
            after = textOf(reply.next);
            if (after === undefined) {
                return;
            }
        }
    }

    async delete(path: string, options: FileDeleteOptions = {}): Promise<number> {
        const reply = await this.#context.channel.send("DELETE_FILE", deleteFile(this.#project, path, options));
        return numberOf(reply.deletedCount) ?? 0;
    }

    async move(from: string, to: string, options: FileMoveOptions = {}): Promise<FileMoved> {
        return moved(await this.#context.channel.send("MOVE_FILE", moveFile(this.#project, from, to, options)));
    }

    async makeDirectory(path: string): Promise<DirectoryCreated> {
        return directoryCreated(await this.#context.channel.send("MAKE_DIRECTORY", makeDirectory(this.#project, path)));
    }

    #read(path: string, offset: number, length: number, encoding: FileEncoding): Promise<JsonObject> {
        return this.#context.channel.send("READ_FILE", readFile(this.#project, path, offset, length, encoding));
    }
}
