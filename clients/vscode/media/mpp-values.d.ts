/// <reference lib="esnext" />

interface Geo {
    readonly lat: number;
    readonly lng: number;
    readonly geoHash: string;
    toString(): string;
    toJSON(): string;
}

interface GeoConstructor {
    new (lat: number, lng: number): Geo;
    readonly prototype: Geo;
    from(value: Geo | string | { lat: number; lng: number }): Geo;
}

declare const Geo: GeoConstructor;

interface Vector {
    readonly length: number;
    readonly simHash: string;
    at(index: number): number | undefined;
    toArray(): number[];
    toString(): string;
    toJSON(): string;
}

interface VectorConstructor {
    new (components: ArrayLike<number>): Vector;
    new (...components: number[]): Vector;
    readonly prototype: Vector;
    from(value: Vector | string | ArrayLike<number>): Vector;
}

declare const Vector: VectorConstructor;

interface DbDateTime {
    readonly year: number;
    readonly month: number;
    readonly day: number;
    readonly hour: number;
    readonly minute: number;
    readonly second: number;
    toString(): string;
    toJSON(): string;
    toTemporal(): Temporal.PlainDateTime;
}

interface DbDateTimeConstructor {
    new (year?: number, month?: number, day?: number, hour?: number, minute?: number, second?: number): DbDateTime;
    readonly prototype: DbDateTime;
    from(
        value:
            | DbDateTime
            | string
            | Temporal.PlainDateTime
            | Temporal.PlainDate
            | { year: number; month: number; day: number; hour?: number; minute?: number; second?: number },
    ): DbDateTime;
}

declare const DbDateTime: DbDateTimeConstructor;

interface DbTime {
    readonly hour: number;
    readonly minute: number;
    readonly second: number;
    toString(): string;
    toJSON(): string;
    toTemporal(): Temporal.PlainTime;
}

interface DbTimeConstructor {
    new (hour?: number, minute?: number, second?: number): DbTime;
    readonly prototype: DbTime;
    from(value: DbTime | string | Temporal.PlainTime | { hour: number; minute?: number; second?: number }): DbTime;
}

declare const DbTime: DbTimeConstructor;
