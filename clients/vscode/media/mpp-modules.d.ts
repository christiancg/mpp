/// <reference lib="dom" />

interface RequestInit {
    ca?: string;
    cert?: string;
    key?: string;
    duplex?: "half";
}

interface Request {
    readonly duplex: "half";
}

interface Crypto {
    hash(algorithm: string, data: string | Uint8Array, encoding?: mpp.TextEncoding): string;
    hash(algorithm: string, data: string | Uint8Array, encoding: "buffer"): Uint8Array<ArrayBuffer>;
    hmac(algorithm: string, key: string | Uint8Array, data: string | Uint8Array, encoding?: mpp.TextEncoding): string;
    hmac(
        algorithm: string,
        key: string | Uint8Array,
        data: string | Uint8Array,
        encoding: "buffer",
    ): Uint8Array<ArrayBuffer>;
    pbkdf2(
        algorithm: string,
        password: string | Uint8Array,
        salt: string | Uint8Array,
        iterations: number,
        keyLength: number,
        encoding?: mpp.TextEncoding,
    ): string;
    pbkdf2(
        algorithm: string,
        password: string | Uint8Array,
        salt: string | Uint8Array,
        iterations: number,
        keyLength: number,
        encoding: "buffer",
    ): Uint8Array<ArrayBuffer>;
    sign(
        algorithm: mpp.SignatureAlgorithm,
        privateKey: string | JsonWebKey | CryptoKey,
        data: string | Uint8Array,
        encoding?: mpp.TextEncoding,
    ): string;
    sign(
        algorithm: mpp.SignatureAlgorithm,
        privateKey: string | JsonWebKey | CryptoKey,
        data: string | Uint8Array,
        encoding: "buffer",
    ): Uint8Array<ArrayBuffer>;
    verify(
        algorithm: mpp.SignatureAlgorithm,
        publicKey: string | JsonWebKey | CryptoKey,
        data: string | Uint8Array,
        signature: string | Uint8Array,
        encoding?: mpp.TextEncoding,
    ): boolean;
    encrypt(
        algorithm: mpp.CipherAlgorithm,
        key: string | Uint8Array,
        data: string | Uint8Array,
        options: mpp.CipherOptions & { encoding?: "buffer" },
    ): Uint8Array<ArrayBuffer>;
    encrypt(
        algorithm: mpp.CipherAlgorithm,
        key: string | Uint8Array,
        data: string | Uint8Array,
        options: mpp.CipherOptions & { encoding: mpp.TextEncoding },
    ): string;
    decrypt(
        algorithm: mpp.CipherAlgorithm,
        key: string | Uint8Array,
        data: string | Uint8Array,
        options: mpp.CipherOptions & { encoding?: mpp.TextEncoding },
    ): Uint8Array<ArrayBuffer>;
    timingSafeEqual(a: ArrayBuffer | ArrayBufferView, b: ArrayBuffer | ArrayBufferView): boolean;
}

declare namespace mpp {
    type TextEncoding = "hex" | "base64" | "base64url";
    type SignatureAlgorithm =
        "RS256" | "RS384" | "RS512" | "PS256" | "PS384" | "PS512" | "ES256" | "ES384" | "ES512" | "EdDSA" | "Ed25519";
    type CipherAlgorithm = "aes-128-gcm" | "aes-192-gcm" | "aes-256-gcm";
    interface CipherOptions {
        iv: ArrayBuffer | ArrayBufferView;
        additionalData?: string | Uint8Array;
        tagLength?: 96 | 104 | 112 | 120 | 128;
    }
    interface Document {
        _id: string;
        [field: string]: any;
    }
    interface NewDocument {
        _id?: string;
        [field: string]: unknown;
    }
    type FieldOperatorType =
        | "EQUALS"
        | "NOT_EQUALS"
        | "GREATER_THAN"
        | "GREATER_THAN_EQUALS"
        | "SMALLER_THAN"
        | "SMALLER_THAN_EQUALS"
        | "IN"
        | "NOT_IN"
        | "CONTAINS"
        | "REGEX"
        | "TEXT";
    type ConjunctionType = "AND" | "OR" | "NOR" | "XOR" | "NAND";
    interface FieldCondition {
        fieldOperatorType: FieldOperatorType;
        field: string;
        value: unknown;
        flags?: string;
        match?: "ALL" | "ANY" | "PHRASE";
        prefix?: boolean;
    }
    interface ConjunctionCondition {
        conjunctionType: ConjunctionType;
        operators: Condition[];
    }
    interface ScriptCondition {
        script: string;
    }
    type Condition = FieldCondition | ConjunctionCondition | ScriptCondition | Record<string, unknown>;
    type MidOperatorType =
        | "SUM"
        | "SUBTRACT"
        | "MULTIPLY"
        | "DIVIDE"
        | "POW"
        | "ROOT"
        | "AVG"
        | "MAX"
        | "MIN"
        | "ABS"
        | "SIZE"
        | "CONCAT"
        | "CAST"
        | "SCRIPT";
    interface MidOperator {
        type: MidOperatorType;
        operands?: unknown[];
        operand?: unknown;
        field?: string;
        toType?: "NUMBER" | "STRING" | "BOOLEAN" | "JSON_CUSTOM";
        customTypeName?: string;
        script?: string;
    }
    interface MapOperator {
        field: string;
        operator?: MidOperator;
        condition?: Condition;
    }
    type FieldAssignment =
        | { field: string; value: unknown; fromField?: never; operator?: never }
        | { field: string; fromField: string; value?: never; operator?: never }
        | { field: string; operator: MidOperator; value?: never; fromField?: never };
    interface Changes {
        set?: FieldAssignment[];
        unset?: string[];
    }
    type PipelineStep =
        | { type: "FILTER"; operator: Condition }
        | { type: "MAP"; operators: MapOperator[] }
        | { type: "GROUP_BY"; field: string }
        | { type: "JOIN"; joinCollection: string; localField: string; remoteField: string; asField: string }
        | { type: "COUNT" }
        | { type: "DISTINCT"; field?: string }
        | { type: "LIMIT"; limit: number }
        | { type: "SKIP"; skip: number }
        | { type: "SORT"; field: string; ascending: boolean }
        | { type: "REDUCE"; script: string; initialValue?: unknown; resultField?: string };
    type Headers = Record<string, string>;
    type ResponseHeaders = Record<string, string | string[]>;
    type Query = Record<string, string | string[]>;
    type MiddlewareTargetKind = "ENTRYPOINT" | "FILE" | "UNROUTED";
    interface EntrypointArgs {
        entrypointName: string;
        method: string;
        path: string;
        pathParams: Record<string, string>;
        query: Query;
        headers: Headers;
        body: any;
        remoteAddress: string;
        locals?: Record<string, any>;
    }
    interface MiddlewareArgs extends Omit<EntrypointArgs, "entrypointName"> {
        entrypointName: string | null;
        target: { kind: MiddlewareTargetKind; name: string | null };
        locals: Record<string, any>;
        middleware: { name: string; phase: "INGRESS" | "EGRESS"; order: number };
        response?: { status: number; headers: ResponseHeaders; body: any };
    }
    interface TriggerArgs {
        event: "CREATED" | "UPDATED" | "DELETED";
        project: string;
        collection: string;
        id?: string;
        document?: Document | null;
        documents?: Document[];
        triggerName: string;
        actingUser: string;
        definer: string;
        firedAt: number;
        depth: number;
    }
    type AnyArgs = EntrypointArgs & MiddlewareArgs & TriggerArgs & Record<string, any>;
    type Frozen<T> = T extends (...args: any[]) => unknown
        ? T
        : T extends object
          ? { readonly [K in keyof T]: Frozen<T[K]> }
          : T;
    type ServiceStub<M> = {
        readonly [
            K in keyof M as K extends "start" | "stop" ? never : M[K] extends (...args: any[]) => unknown ? K : never
        ]: M[K] extends (...args: infer A) => infer R ? (...args: A) => Promise<Awaited<R>> : never;
    };
    interface IngressChanges {
        headers?: Record<string, string | null>;
        query?: Record<string, string | string[] | null>;
        pathParams?: Record<string, string>;
        body?: unknown;
        locals?: Record<string, unknown>;
    }
    interface EgressChanges {
        status?: number;
        headers?: Record<string, string | string[] | null>;
        body?: unknown;
        locals?: Record<string, unknown>;
    }
}

declare module "db" {
    namespace db {
        type Document = mpp.Document;
        type Condition = mpp.Condition;
        type Changes = mpp.Changes;
        type PipelineStep = mpp.PipelineStep;
    }
    interface Db {
        readonly name: string;
        findById(project: string, collection: string, id: string): mpp.Document | null;
        aggregate(project: string, collection: string, pipeline: mpp.PipelineStep[]): any[];
        cursor(
            project: string,
            collection: string,
            pipeline: mpp.PipelineStep[],
            options?: { batchSize?: number },
        ): IterableIterator<any>;
        save(project: string, collection: string, document: mpp.NewDocument): mpp.Document;
        insert(project: string, collection: string, document: mpp.NewDocument): mpp.Document;
        bulkSave(
            project: string,
            collection: string,
            documents: mpp.NewDocument[],
        ): { insertedIds: string[]; updatedIds: string[] };
        bulkInsert(
            project: string,
            collection: string,
            documents: mpp.NewDocument[],
        ): { insertedIds: string[]; updatedIds: string[] };
        delete(project: string, collection: string, id: string): void;
        updateWhere(
            project: string,
            collection: string,
            condition: mpp.Condition,
            fields: Record<string, unknown>,
        ): number;
        update(project: string, collection: string, condition: mpp.Condition, changes: mpp.Changes): number;
        updateById(project: string, collection: string, id: string, changes: mpp.Changes): boolean;
        deleteWhere(project: string, collection: string, condition: mpp.Condition): number;
        listCollections(project: string): string[];
        listProjects(): string[];
        transaction<T>(fn: () => T): T;
    }
    const db: Db;
    export = db;
}

declare module "script" {
    namespace script {
        function importText(source: string, moduleId?: string): Record<string, any>;
    }
    export = script;
}

declare module "middleware" {
    namespace middleware {
        function next(changes?: mpp.IngressChanges | mpp.EgressChanges): void;
        function reject(status: number, body?: unknown, headers?: mpp.ResponseHeaders): void;
    }
    export = middleware;
}

declare module "live" {
    namespace live {
        interface LiveQuery {
            collection: string;
            pipeline: mpp.PipelineStep[];
            project?: string;
        }
        interface StreamOptions {
            headers?: mpp.ResponseHeaders;
            while?: LiveQuery;
        }
        function stream(queries: LiveQuery | Record<string, LiveQuery>, options?: StreamOptions): void;
    }
    export = live;
}

declare module "net" {
    namespace net {
        interface TlsOptions {
            serverName?: string;
            ca?: string;
            cert?: string;
            key?: string;
            rejectUnauthorized?: boolean;
        }
        interface ConnectOptions extends TlsOptions {
            host: string;
            port: number;
            tls?: boolean;
        }
        interface Socket {
            readonly host: string;
            readonly port: number;
            readonly tls: boolean;
            read(buffer: Uint8Array): Promise<number | null>;
            write(data: Uint8Array | string): Promise<number>;
            startTls(options?: TlsOptions): Promise<void>;
            close(): void;
            [Symbol.dispose](): void;
        }
        function connect(options: ConnectOptions): Promise<Socket>;
    }
    export = net;
}

declare namespace mppZlib {
    type Data = string | ArrayBuffer | ArrayBufferView;
    interface CompressOptions {
        level?: number;
    }
    interface DecompressOptions {
        maxOutputLength?: number;
    }
    function gzipSync(data: Data, options?: CompressOptions): Uint8Array<ArrayBuffer>;
    function gunzipSync(data: Data, options?: DecompressOptions): Uint8Array<ArrayBuffer>;
    function deflateSync(data: Data, options?: CompressOptions): Uint8Array<ArrayBuffer>;
    function inflateSync(data: Data, options?: DecompressOptions): Uint8Array<ArrayBuffer>;
    function deflateRawSync(data: Data, options?: CompressOptions): Uint8Array<ArrayBuffer>;
    function inflateRawSync(data: Data, options?: DecompressOptions): Uint8Array<ArrayBuffer>;
    function unzipSync(data: Data, options?: DecompressOptions): Uint8Array<ArrayBuffer>;
    function crc32(data: Data, value?: number): number;
    type ZlibCallback = (error: Error | null, result: Uint8Array<ArrayBuffer>) => void;
    function gzip(data: Data, callback: ZlibCallback): void;
    function gzip(data: Data, options: CompressOptions, callback: ZlibCallback): void;
    function gunzip(data: Data, callback: ZlibCallback): void;
    function gunzip(data: Data, options: DecompressOptions, callback: ZlibCallback): void;
    function deflate(data: Data, callback: ZlibCallback): void;
    function deflate(data: Data, options: CompressOptions, callback: ZlibCallback): void;
    function inflate(data: Data, callback: ZlibCallback): void;
    function inflate(data: Data, options: DecompressOptions, callback: ZlibCallback): void;
    function deflateRaw(data: Data, callback: ZlibCallback): void;
    function deflateRaw(data: Data, options: CompressOptions, callback: ZlibCallback): void;
    function inflateRaw(data: Data, callback: ZlibCallback): void;
    function inflateRaw(data: Data, options: DecompressOptions, callback: ZlibCallback): void;
    function unzip(data: Data, callback: ZlibCallback): void;
    function unzip(data: Data, options: DecompressOptions, callback: ZlibCallback): void;
    interface ZlibStream extends mppStream.Transform {
        readonly bytesWritten: number;
    }
    interface CompressStreamOptions extends CompressOptions, mppStream.TransformOptions {}
    function createGzip(options?: CompressStreamOptions): ZlibStream;
    function createGunzip(options?: mppStream.TransformOptions): ZlibStream;
    function createDeflate(options?: CompressStreamOptions): ZlibStream;
    function createInflate(options?: mppStream.TransformOptions): ZlibStream;
    function createDeflateRaw(options?: CompressStreamOptions): ZlibStream;
    function createInflateRaw(options?: mppStream.TransformOptions): ZlibStream;
    function createUnzip(options?: mppStream.TransformOptions): ZlibStream;
    function Gzip(options?: CompressStreamOptions): ZlibStream;
    function Gunzip(options?: mppStream.TransformOptions): ZlibStream;
    function Deflate(options?: CompressStreamOptions): ZlibStream;
    function Inflate(options?: mppStream.TransformOptions): ZlibStream;
    function DeflateRaw(options?: CompressStreamOptions): ZlibStream;
    function InflateRaw(options?: mppStream.TransformOptions): ZlibStream;
    function Unzip(options?: mppStream.TransformOptions): ZlibStream;
    const constants: {
        readonly Z_NO_COMPRESSION: 0;
        readonly Z_BEST_SPEED: 1;
        readonly Z_BEST_COMPRESSION: 9;
        readonly Z_DEFAULT_COMPRESSION: -1;
    };
}

declare module "zlib" {
    export = mppZlib;
}

declare module "node:zlib" {
    export = mppZlib;
}
