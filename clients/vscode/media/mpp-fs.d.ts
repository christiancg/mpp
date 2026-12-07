/// <reference lib="esnext" />

declare namespace mppFs {
    type PathLike = string;
    type Data = string | ArrayBufferView | DataView;
    type Callback<T> = (error: FsError | null, value: T) => void;
    type VoidCallback = (error: FsError | null) => void;
    interface FsError extends Error {
        code: string;
        errno: number;
        syscall: string;
        path?: string;
        dest?: string;
    }
    interface Stats {
        isFile(): boolean;
        isDirectory(): boolean;
        isSymbolicLink(): boolean;
        isBlockDevice(): boolean;
        isCharacterDevice(): boolean;
        isFIFO(): boolean;
        isSocket(): boolean;
        size: number;
        mode: number;
        dev: number;
        ino: number;
        nlink: number;
        uid: number;
        gid: number;
        rdev: number;
        blksize: number;
        blocks: number;
        atimeMs: number;
        mtimeMs: number;
        ctimeMs: number;
        birthtimeMs: number;
        atime: Date;
        mtime: Date;
        ctime: Date;
        birthtime: Date;
    }
    interface Dirent {
        name: string;
        parentPath: string;
        path: string;
        isFile(): boolean;
        isDirectory(): boolean;
        isSymbolicLink(): boolean;
        isBlockDevice(): boolean;
        isCharacterDevice(): boolean;
        isFIFO(): boolean;
        isSocket(): boolean;
    }
    type ReadFlag = "r";
    type WriteFlag = "w" | "wx" | "xw" | "a" | "ax" | "xa";
    interface ReadOptions {
        encoding?: BufferEncoding | null;
        flag?: ReadFlag;
    }
    interface WriteOptions {
        encoding?: BufferEncoding | null;
        flag?: WriteFlag;
    }
    interface StatOptions {
        throwIfNoEntry?: boolean;
    }
    interface ReaddirOptions {
        encoding?: BufferEncoding | null;
        recursive?: boolean;
        withFileTypes?: boolean;
    }
    interface MkdirOptions {
        recursive?: boolean;
    }
    interface RmOptions {
        recursive?: boolean;
        force?: boolean;
    }
    const constants: {
        readonly F_OK: number;
        readonly R_OK: number;
        readonly W_OK: number;
        readonly X_OK: number;
        readonly COPYFILE_EXCL: number;
        readonly COPYFILE_FICLONE: number;
        readonly COPYFILE_FICLONE_FORCE: number;
    };

    interface ReadStreamOptions {
        encoding?: BufferEncoding;
        start?: number;
        end?: number;
        highWaterMark?: number;
        autoClose?: boolean;
        emitClose?: boolean;
        signal?: AbortSignal;
    }
    interface WriteStreamOptions {
        flags?: "w" | "wx" | "a" | "ax";
        encoding?: BufferEncoding;
        highWaterMark?: number;
        autoClose?: boolean;
        emitClose?: boolean;
        signal?: AbortSignal;
    }
    interface ReadStream extends mppStream.Readable {
        readonly path: string;
        readonly bytesRead: number;
        readonly pending: boolean;
    }
    interface WriteStream extends mppStream.Writable {
        readonly path: string;
        readonly bytesWritten: number;
        readonly pending: boolean;
    }
    function createReadStream(path: PathLike, options?: BufferEncoding | ReadStreamOptions): ReadStream;
    function createWriteStream(path: PathLike, options?: BufferEncoding | WriteStreamOptions): WriteStream;

    function existsSync(path: PathLike): boolean;
    function readFileSync(path: PathLike, options?: { encoding?: null; flag?: ReadFlag } | null): Buffer;
    function readFileSync(
        path: PathLike,
        options: BufferEncoding | { encoding: BufferEncoding; flag?: ReadFlag },
    ): string;
    function writeFileSync(path: PathLike, data: Data, options?: WriteOptions | BufferEncoding): void;
    function appendFileSync(path: PathLike, data: Data, options?: WriteOptions | BufferEncoding): void;
    function statSync(path: PathLike, options: StatOptions & { throwIfNoEntry: false }): Stats | undefined;
    function statSync(path: PathLike, options?: StatOptions): Stats;
    function lstatSync(path: PathLike, options: StatOptions & { throwIfNoEntry: false }): Stats | undefined;
    function lstatSync(path: PathLike, options?: StatOptions): Stats;
    function readdirSync(path: PathLike, options: ReaddirOptions & { withFileTypes: true }): Dirent[];
    function readdirSync(path: PathLike, options?: ReaddirOptions | BufferEncoding): string[];
    function mkdirSync(path: PathLike, options?: MkdirOptions): string | undefined;
    function rmSync(path: PathLike, options?: RmOptions): void;
    function rmdirSync(path: PathLike, options?: { recursive?: boolean }): void;
    function unlinkSync(path: PathLike): void;
    function renameSync(oldPath: PathLike, newPath: PathLike): void;
    function copyFileSync(src: PathLike, dest: PathLike, mode?: number): void;
    function accessSync(path: PathLike, mode?: number): void;

    function readFile(path: PathLike, callback: Callback<Buffer>): void;
    function readFile(
        path: PathLike,
        options: { encoding?: null; flag?: ReadFlag } | null | undefined,
        callback: Callback<Buffer>,
    ): void;
    function readFile(
        path: PathLike,
        options: BufferEncoding | { encoding: BufferEncoding; flag?: ReadFlag },
        callback: Callback<string>,
    ): void;
    function writeFile(path: PathLike, data: Data, callback: VoidCallback): void;
    function writeFile(
        path: PathLike,
        data: Data,
        options: WriteOptions | BufferEncoding,
        callback: VoidCallback,
    ): void;
    function appendFile(path: PathLike, data: Data, callback: VoidCallback): void;
    function appendFile(
        path: PathLike,
        data: Data,
        options: WriteOptions | BufferEncoding,
        callback: VoidCallback,
    ): void;
    function stat(path: PathLike, callback: Callback<Stats>): void;
    function stat(path: PathLike, options: StatOptions, callback: Callback<Stats | undefined>): void;
    function lstat(path: PathLike, callback: Callback<Stats>): void;
    function lstat(path: PathLike, options: StatOptions, callback: Callback<Stats | undefined>): void;
    function readdir(path: PathLike, callback: Callback<string[]>): void;
    function readdir(
        path: PathLike,
        options: ReaddirOptions & { withFileTypes: true },
        callback: Callback<Dirent[]>,
    ): void;
    function readdir(path: PathLike, options: ReaddirOptions | BufferEncoding, callback: Callback<string[]>): void;
    function mkdir(path: PathLike, callback: Callback<string | undefined>): void;
    function mkdir(path: PathLike, options: MkdirOptions, callback: Callback<string | undefined>): void;
    function rm(path: PathLike, callback: VoidCallback): void;
    function rm(path: PathLike, options: RmOptions, callback: VoidCallback): void;
    function rmdir(path: PathLike, callback: VoidCallback): void;
    function rmdir(path: PathLike, options: { recursive?: boolean }, callback: VoidCallback): void;
    function unlink(path: PathLike, callback: VoidCallback): void;
    function rename(oldPath: PathLike, newPath: PathLike, callback: VoidCallback): void;
    function copyFile(src: PathLike, dest: PathLike, callback: VoidCallback): void;
    function copyFile(src: PathLike, dest: PathLike, mode: number, callback: VoidCallback): void;
    function access(path: PathLike, callback: VoidCallback): void;
    function access(path: PathLike, mode: number, callback: VoidCallback): void;

    namespace promises {
        const constants: typeof mppFs.constants;
        function readFile(path: PathLike, options?: { encoding?: null; flag?: ReadFlag } | null): Promise<Buffer>;
        function readFile(
            path: PathLike,
            options: BufferEncoding | { encoding: BufferEncoding; flag?: ReadFlag },
        ): Promise<string>;
        function writeFile(path: PathLike, data: Data, options?: WriteOptions | BufferEncoding): Promise<void>;
        function appendFile(path: PathLike, data: Data, options?: WriteOptions | BufferEncoding): Promise<void>;
        function stat(path: PathLike, options: StatOptions & { throwIfNoEntry: false }): Promise<Stats | undefined>;
        function stat(path: PathLike, options?: StatOptions): Promise<Stats>;
        function lstat(path: PathLike, options: StatOptions & { throwIfNoEntry: false }): Promise<Stats | undefined>;
        function lstat(path: PathLike, options?: StatOptions): Promise<Stats>;
        function readdir(path: PathLike, options: ReaddirOptions & { withFileTypes: true }): Promise<Dirent[]>;
        function readdir(path: PathLike, options?: ReaddirOptions | BufferEncoding): Promise<string[]>;
        function mkdir(path: PathLike, options?: MkdirOptions): Promise<string | undefined>;
        function rm(path: PathLike, options?: RmOptions): Promise<void>;
        function rmdir(path: PathLike, options?: { recursive?: boolean }): Promise<void>;
        function unlink(path: PathLike): Promise<void>;
        function rename(oldPath: PathLike, newPath: PathLike): Promise<void>;
        function copyFile(src: PathLike, dest: PathLike, mode?: number): Promise<void>;
        function access(path: PathLike, mode?: number): Promise<void>;
    }
}

declare module "fs" {
    export = mppFs;
}

declare module "node:fs" {
    export = mppFs;
}

declare module "fs/promises" {
    export = mppFs.promises;
}

declare module "node:fs/promises" {
    export = mppFs.promises;
}
