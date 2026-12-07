let zlibNatives;

function fsStreamSettings(path, options) {
    if (typeof path !== "string") {
        throw invalidArgType("path", "of type string", path);
    }
    if (options !== undefined && options !== null && typeof options !== "string" && typeof options !== "object"
        && typeof options !== "function") {
        throw invalidArgType("options", "one of type string or an instance of Object", options);
    }
    return typeof options === "string" ? { encoding: options } : typeof options === "function" ? {} : { ...options };
}

function fsReadStream(fs, path, options) {
    const settings = fsStreamSettings(path, options);
    const highWaterMark = settings.highWaterMark ?? 65536;
    const start = settings.start ?? 0;
    const end = settings.end ?? Infinity;
    let data = null;
    let offset = start;
    const stream = new Readable({
        highWaterMark, encoding: settings.encoding, emitClose: settings.emitClose,
        autoDestroy: settings.autoClose !== false && settings.autoDestroy !== false, signal: settings.signal,
        read(size) {
            const deliver = () => {
                const limit = Math.min(data.length, end === Infinity ? data.length : end + 1);
                if (offset >= limit) {
                    this.push(null);
                    return;
                }
                const next = Math.min(limit, offset + (size || highWaterMark));
                const chunk = Buffer.from(data.subarray(offset, next));
                offset = next;
                stream.bytesRead += chunk.length;
                this.push(chunk);
            };
            if (data !== null) {
                deliver();
                return;
            }
            fs.promises.readFile(path).then((contents) => {
                data = contents;
                stream.pending = false;
                stream.emit("open", null);
                stream.emit("ready");
                deliver();
            }, (error) => this.destroy(error));
        },
    });
    stream.path = path;
    stream.bytesRead = 0;
    stream.pending = true;
    return stream;
}

function fsWriteStream(fs, path, options) {
    const settings = fsStreamSettings(path, options);
    const flag = settings.flags ?? "w";
    const chunks = [];
    const stream = new Writable({
        highWaterMark: settings.highWaterMark, defaultEncoding: settings.encoding, emitClose: settings.emitClose,
        autoDestroy: settings.autoClose !== false && settings.autoDestroy !== false, signal: settings.signal,
        write(chunk, encoding, callback) {
            const bytes = typeof chunk === "string" ? Buffer.from(chunk, encoding) : chunk;
            chunks.push(bytes);
            stream.bytesWritten += bytes.length;
            callback();
        },
        final(callback) {
            fs.promises.writeFile(path, Buffer.concat(chunks), { flag }).then(() => callback(), callback);
        },
    });
    stream.path = path;
    stream.bytesWritten = 0;
    stream.pending = false;
    nextTick(() => {
        stream.emit("open", null);
        stream.emit("ready");
    });
    return stream;
}

function zlibError(error) {
    const message = String(error?.message ?? error).replace(/^DecompressionStream: /, "");
    const wrapped = new Error(message);
    wrapped.code = "Z_DATA_ERROR";
    wrapped.errno = -3;
    return wrapped;
}

const ZLIB_FORMATS = {
    Gzip: ["gzip", true], Gunzip: ["gzip", false], Deflate: ["deflate", true], Inflate: ["deflate", false],
    DeflateRaw: ["deflate-raw", true], InflateRaw: ["deflate-raw", false], Unzip: [null, false],
};

function zlibStream(kind, options) {
    const [fixedFormat, compressing] = ZLIB_FORMATS[kind];
    let handle = null;
    const open = (format) => {
        handle = compressing ? zlibNatives.compressStart(format, options ?? undefined)
            : zlibNatives.decompressStart(format);
    };
    if (fixedFormat !== null) {
        open(fixedFormat);
    }
    const push = (chunk) => (compressing ? zlibNatives.compressPush(handle, chunk)
        : zlibNatives.decompressPush(handle, chunk));
    const transform = new Transform({
        ...options,
        transform(chunk, encoding, callback) {
            try {
                if (handle === null) {
                    open(chunk[0] === 0x1f && chunk[1] === 0x8b ? "gzip" : "deflate");
                }
                transform.bytesWritten += chunk.length;
                const out = push(chunk);
                if (!compressing) {
                    zlibNatives.decompressCheck(handle);
                }
                callback(null, out.length > 0 ? out : undefined);
            } catch (error) {
                callback(zlibError(error));
            }
        },
        flush(callback) {
            try {
                if (handle === null) {
                    callback();
                    return;
                }
                const out = compressing ? zlibNatives.compressFinish(handle) : zlibNatives.decompressFinish(handle);
                callback(null, out.length > 0 ? out : undefined);
            } catch (error) {
                callback(zlibError(error));
            }
        },
        destroy(error, callback) {
            if (handle !== null) {
                zlibNatives.codecEnd(handle);
            }
            callback(error);
        },
    });
    transform.bytesWritten = 0;
    return transform;
}

function zlibClasses() {
    const classes = {};
    for (const kind of Object.keys(ZLIB_FORMATS)) {
        classes[kind] = {
            [kind]: function (options) {
                return zlibStream(kind, options);
            },
        }[kind];
        const factory = `create${kind}`;
        classes[factory] = { [factory]: (options) => zlibStream(kind, options) }[factory];
    }
    return classes;
}

function zlibCallback(syncFunction) {
    return function zlibAsync(buffer, options, callback) {
        if (typeof options === "function") {
            callback = options;
            options = undefined;
        }
        if (typeof callback !== "function") {
            throw invalidArgType("callback", "of type function", callback);
        }
        let result;
        let error = null;
        try {
            result = syncFunction(buffer, options);
        } catch (thrown) {
            error = thrown;
        }
        nextTick(callback, error, result);
    };
}
