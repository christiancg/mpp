export default () => {
    const errorMonitor = Symbol("events.errorMonitor");
    const captureRejectionSymbol = Symbol.for("nodejs.rejection");
    let defaultMaxListeners = 10;

    function invalidArgument(name, expected, value) {
        const received = value === null ? "null" : typeof value === "function" ? `function ${value.name}`
            : typeof value === "object" ? `an instance of ${value.constructor?.name ?? "Object"}`
                : `type ${typeof value} (${String(value)})`;
        const error = new TypeError(`The "${name}" argument must be ${expected}. Received ${received}`);
        error.code = "ERR_INVALID_ARG_TYPE";
        return error;
    }

    function checkListener(listener) {
        if (typeof listener !== "function") {
            throw invalidArgument("listener", "of type function", listener);
        }
    }

    function checkMax(n) {
        if (typeof n !== "number") {
            const error = new TypeError(`The "n" argument must be of type number. Received type ${typeof n}`);
            error.code = "ERR_INVALID_ARG_TYPE";
            throw error;
        }
        if (n < 0 || Number.isNaN(n)) {
            const error = new RangeError(`The value of "n" is out of range. It must be a non-negative number. Received ${String(n)}`);
            error.code = "ERR_OUT_OF_RANGE";
            throw error;
        }
    }

    function addListener(target, type, listener, prepend) {
        checkListener(listener);
        let events = target._events;
        if (events === undefined) {
            events = target._events = Object.create(null);
            target._eventsCount = 0;
        } else if (events.newListener !== undefined) {
            target.emit("newListener", type, listener.listener ?? listener);
            events = target._events;
        }
        let existing = events[type];
        if (existing === undefined) {
            events[type] = listener;
            target._eventsCount += 1;
            return target;
        }
        if (typeof existing === "function") {
            existing = events[type] = prepend ? [listener, existing] : [existing, listener];
        } else if (prepend) {
            existing.unshift(listener);
        } else {
            existing.push(listener);
        }
        const max = target.getMaxListeners();
        if (max > 0 && existing.length > max && !existing.warned) {
            existing.warned = true;
            console.warn(`MaxListenersExceededWarning: Possible EventEmitter memory leak detected. ${existing.length} `
                + `${String(type)} listeners added to ${target.constructor?.name ?? "EventEmitter"}. MaxListeners is `
                + `${max}. Use emitter.setMaxListeners() to increase limit`);
        }
        return target;
    }

    function onceWrapper(target, type, listener) {
        const state = { fired: false, target, type, listener };
        const wrapped = function (...args) {
            if (!state.fired) {
                state.target.removeListener(state.type, wrapped);
                state.fired = true;
                return Reflect.apply(state.listener, state.target, args);
            }
            return undefined;
        };
        wrapped.listener = listener;
        return wrapped;
    }

    function listenersOf(target, type, unwrap) {
        const events = target._events;
        const list = events === undefined ? undefined : events[type];
        if (list === undefined) {
            return [];
        }
        if (typeof list === "function") {
            return unwrap ? [list.listener ?? list] : [list];
        }
        return unwrap ? list.map((listener) => listener.listener ?? listener) : list.slice();
    }

    class EventEmitter {
        constructor(options) {
            EventEmitter.init.call(this, options);
        }

        setMaxListeners(n) {
            checkMax(n);
            this._maxListeners = n;
            return this;
        }

        getMaxListeners() {
            return this._maxListeners === undefined ? defaultMaxListeners : this._maxListeners;
        }

        emit(type, ...args) {
            const events = this._events;
            if (type === "error" && events !== undefined && events[errorMonitor] !== undefined) {
                this.emit(errorMonitor, ...args);
            }
            const handler = events === undefined ? undefined : events[type];
            if (handler === undefined) {
                if (type === "error") {
                    const reason = args[0];
                    if (reason instanceof Error) {
                        throw reason;
                    }
                    const error = new Error(`Unhandled error.${reason === undefined ? "" : ` (${String(reason)})`}`);
                    error.code = "ERR_UNHANDLED_ERROR";
                    error.context = reason;
                    throw error;
                }
                return false;
            }
            if (typeof handler === "function") {
                Reflect.apply(handler, this, args);
            } else {
                for (const listener of handler.slice()) {
                    Reflect.apply(listener, this, args);
                }
            }
            return true;
        }

        addListener(type, listener) {
            return addListener(this, type, listener, false);
        }

        prependListener(type, listener) {
            return addListener(this, type, listener, true);
        }

        once(type, listener) {
            checkListener(listener);
            return this.on(type, onceWrapper(this, type, listener));
        }

        prependOnceListener(type, listener) {
            checkListener(listener);
            return this.prependListener(type, onceWrapper(this, type, listener));
        }

        removeListener(type, listener) {
            checkListener(listener);
            const events = this._events;
            if (events === undefined) {
                return this;
            }
            const list = events[type];
            if (list === undefined) {
                return this;
            }
            if (list === listener || list.listener === listener) {
                this._eventsCount -= 1;
                if (this._eventsCount === 0) {
                    this._events = Object.create(null);
                } else {
                    delete events[type];
                    if (events.removeListener !== undefined) {
                        this.emit("removeListener", type, list.listener ?? listener);
                    }
                }
                return this;
            }
            if (typeof list === "function") {
                return this;
            }
            let position = -1;
            for (let index = list.length - 1; index >= 0; index -= 1) {
                if (list[index] === listener || list[index].listener === listener) {
                    position = index;
                    break;
                }
            }
            if (position < 0) {
                return this;
            }
            list.splice(position, 1);
            if (list.length === 1) {
                events[type] = list[0];
            }
            if (events.removeListener !== undefined) {
                this.emit("removeListener", type, listener);
            }
            return this;
        }

        removeAllListeners(type) {
            const events = this._events;
            if (events === undefined) {
                return this;
            }
            if (events.removeListener === undefined) {
                if (arguments.length === 0) {
                    this._events = Object.create(null);
                    this._eventsCount = 0;
                } else if (events[type] !== undefined) {
                    this._eventsCount -= 1;
                    if (this._eventsCount === 0) {
                        this._events = Object.create(null);
                    } else {
                        delete events[type];
                    }
                }
                return this;
            }
            if (arguments.length === 0) {
                for (const key of Reflect.ownKeys(events)) {
                    if (key !== "removeListener") {
                        this.removeAllListeners(key);
                    }
                }
                this.removeAllListeners("removeListener");
                this._events = Object.create(null);
                this._eventsCount = 0;
                return this;
            }
            const listeners = events[type];
            if (typeof listeners === "function") {
                this.removeListener(type, listeners);
            } else if (listeners !== undefined) {
                for (let index = listeners.length - 1; index >= 0; index -= 1) {
                    this.removeListener(type, listeners[index]);
                }
            }
            return this;
        }

        listeners(type) {
            return listenersOf(this, type, true);
        }

        rawListeners(type) {
            return listenersOf(this, type, false);
        }

        listenerCount(type, listener) {
            const all = listenersOf(this, type, false);
            return listener === undefined ? all.length
                : all.filter((entry) => entry === listener || entry.listener === listener).length;
        }

        eventNames() {
            return this._eventsCount > 0 ? Reflect.ownKeys(this._events) : [];
        }
    }

    EventEmitter.prototype.on = EventEmitter.prototype.addListener;
    EventEmitter.prototype.off = EventEmitter.prototype.removeListener;
    EventEmitter.prototype._events = undefined;
    EventEmitter.prototype._eventsCount = 0;
    EventEmitter.prototype._maxListeners = undefined;

    EventEmitter.init = function (options) {
        if (this._events === undefined || this._events === Object.getPrototypeOf(this)._events) {
            this._events = Object.create(null);
            this._eventsCount = 0;
        }
        this._maxListeners = this._maxListeners || undefined;
        if (options?.captureRejections !== undefined && typeof options.captureRejections !== "boolean") {
            throw invalidArgument("options.captureRejections", "of type boolean", options.captureRejections);
        }
    };

    function abortError(signal) {
        const error = new Error("The operation was aborted", { cause: signal?.reason });
        error.name = "AbortError";
        error.code = "ABORT_ERR";
        return error;
    }

    function subscribe(emitter, name, listener, flags) {
        if (typeof emitter.on === "function") {
            if (flags.once) {
                emitter.once(name, listener);
            } else {
                emitter.on(name, listener);
            }
            return () => emitter.removeListener(name, listener);
        }
        if (typeof emitter.addEventListener === "function") {
            const adapter = (event) => listener(event);
            emitter.addEventListener(name, adapter, { once: flags.once });
            return () => emitter.removeEventListener(name, adapter);
        }
        throw invalidArgument("emitter", "an instance of EventEmitter or EventTarget", emitter);
    }

    function once(emitter, name, options = {}) {
        const signal = options.signal;
        if (signal?.aborted) {
            return Promise.reject(abortError(signal));
        }
        return new Promise((resolve, reject) => {
            const cleanups = [];
            const finish = () => cleanups.forEach((cleanup) => cleanup());
            cleanups.push(subscribe(emitter, name, (...args) => {
                finish();
                resolve(args);
            }, { once: true }));
            if (name !== "error" && typeof emitter.on === "function") {
                cleanups.push(subscribe(emitter, "error", (error) => {
                    finish();
                    reject(error);
                }, { once: true }));
            }
            if (signal !== undefined) {
                const onAbort = () => {
                    finish();
                    reject(abortError(signal));
                };
                signal.addEventListener("abort", onAbort, { once: true });
                cleanups.push(() => signal.removeEventListener("abort", onAbort));
            }
        });
    }

    function on(emitter, name, options = {}) {
        const queued = [];
        const waiting = [];
        let failure = null;
        let done = false;
        const removeValue = subscribe(emitter, name, (...args) => {
            if (waiting.length > 0) {
                waiting.shift().resolve({ value: args, done: false });
            } else {
                queued.push(args);
            }
        }, { once: false });
        const removeError = name === "error" ? () => undefined : subscribe(emitter, "error", (error) => {
            failure = error;
            while (waiting.length > 0) {
                waiting.shift().reject(error);
            }
        }, { once: false });
        const close = () => {
            done = true;
            removeValue();
            removeError();
            while (waiting.length > 0) {
                waiting.shift().resolve({ value: undefined, done: true });
            }
        };
        options.signal?.addEventListener("abort", () => {
            failure = abortError(options.signal);
            close();
        }, { once: true });
        return {
            next() {
                if (queued.length > 0) {
                    return Promise.resolve({ value: queued.shift(), done: false });
                }
                if (failure !== null) {
                    const error = failure;
                    failure = null;
                    close();
                    return Promise.reject(error);
                }
                if (done) {
                    return Promise.resolve({ value: undefined, done: true });
                }
                return new Promise((resolve, reject) => waiting.push({ resolve, reject }));
            },
            return() {
                close();
                return Promise.resolve({ value: undefined, done: true });
            },
            throw(error) {
                close();
                return Promise.reject(error);
            },
            [Symbol.asyncIterator]() {
                return this;
            },
        };
    }

    Object.assign(EventEmitter, {
        once,
        on,
        listenerCount: (emitter, type) => emitter.listenerCount(type),
        getEventListeners: (emitter, type) => {
            if (emitter === null || typeof emitter !== "object" || typeof emitter.listeners !== "function") {
                const error = new TypeError('The "emitter" argument must be an instance of EventEmitter or EventTarget.');
                error.code = "ERR_INVALID_ARG_TYPE";
                throw error;
            }
            return emitter.listeners(type);
        },
        setMaxListeners: (n = defaultMaxListeners, ...targets) => {
            checkMax(n);
            if (targets.length === 0) {
                defaultMaxListeners = n;
            }
            for (const target of targets) {
                if (typeof target.setMaxListeners === "function") {
                    target.setMaxListeners(n);
                }
            }
        },
    });
    Object.defineProperty(EventEmitter, "defaultMaxListeners", {
        enumerable: true,
        get: () => defaultMaxListeners,
        set: (n) => {
            checkMax(n);
            defaultMaxListeners = n;
        },
    });
    EventEmitter.errorMonitor = errorMonitor;
    EventEmitter.captureRejectionSymbol = captureRejectionSymbol;
    EventEmitter.captureRejections = false;
    EventEmitter.usingDomains = false;
    EventEmitter.EventEmitter = EventEmitter;
    return EventEmitter;
};
