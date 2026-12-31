import cluster from "node:cluster";
import { randomUUID } from "node:crypto";
import express from "express";

const PORT = 8990;
const POOL_SIZE = 8;
const COLUMNS = "id, name, category, price, qty, active, created, payload";

const toDocument = (row) => ({
    _id: row.id,
    name: row.name,
    category: row.category,
    price: row.price,
    qty: row.qty,
    active: Boolean(row.active),
    created: row.created,
    payload: row.payload,
});

const toRow = (id, body) => [
    id,
    body.name,
    body.category,
    body.price,
    body.qty,
    body.active,
    body.created,
    body.payload,
];

const firstDocument = (rows) => (rows.length > 0 ? toDocument(rows[0]) : null);

async function mysqlStore() {
    const { createPool } = await import("mysql2/promise");
    const pool = createPool({ uri: "mysql://root:bench@mysql/bench", connectionLimit: POOL_SIZE });
    return {
        async get(id) {
            const [rows] = await pool.execute(`SELECT ${COLUMNS} FROM docs WHERE id = ?`, [id]);
            return firstDocument(rows);
        },
        async list(category, limit) {
            const [rows] = await pool.execute(`SELECT ${COLUMNS} FROM docs WHERE category = ? LIMIT ?`, [
                category,
                String(limit),
            ]);
            return rows.map(toDocument);
        },
        async insert(id, body) {
            await pool.execute(`INSERT INTO docs (${COLUMNS}) VALUES (?, ?, ?, ?, ?, ?, ?, ?)`, toRow(id, body));
        },
    };
}

async function postgresStore() {
    const { default: pg } = await import("pg");
    const pool = new pg.Pool({ connectionString: "postgres://postgres:bench@postgres/bench", max: POOL_SIZE });
    return {
        async get(id) {
            const { rows } = await pool.query({
                name: "get",
                text: `SELECT ${COLUMNS} FROM docs WHERE id = $1`,
                values: [id],
            });
            return firstDocument(rows);
        },
        async list(category, limit) {
            const { rows } = await pool.query({
                name: "list",
                text: `SELECT ${COLUMNS} FROM docs WHERE category = $1 LIMIT $2`,
                values: [category, limit],
            });
            return rows.map(toDocument);
        },
        async insert(id, body) {
            await pool.query({
                name: "insert",
                text: `INSERT INTO docs (${COLUMNS}) VALUES ($1, $2, $3, $4, $5, $6, $7, $8)`,
                values: toRow(id, body),
            });
        },
    };
}

async function mongoStore() {
    const { MongoClient } = await import("mongodb");
    const client = await new MongoClient("mongodb://mongo:27017", { maxPoolSize: POOL_SIZE }).connect();
    const docs = client.db("bench").collection("docs", { writeConcern: { w: 1, j: true } });
    return {
        get: (id) => docs.findOne({ _id: id }),
        list: (category, limit) => docs.find({ category }).limit(limit).toArray(),
        insert: (id, body) => docs.insertOne({ ...body, _id: id }),
    };
}

const STORES = { mysql: mysqlStore, postgres: postgresStore, mongo: mongoStore };

async function serve() {
    const store = await STORES[process.env.ENGINE]();
    const app = express();
    app.disable("x-powered-by");
    app.disable("etag");
    app.use(express.json());
    app.get("/bench/docs/:id", async (req, res) => {
        const doc = await store.get(req.params.id);
        if (doc === null) {
            res.status(404).json({ message: "not found" });
            return;
        }
        res.json(doc);
    });
    app.get("/bench/docs", async (req, res) => {
        res.json(await store.list(req.query.category, Number(req.query.limit)));
    });
    app.post("/bench/docs", async (req, res) => {
        const id = randomUUID();
        await store.insert(id, req.body);
        res.status(201).json({ _id: id });
    });
    app.listen(PORT);
}

if (cluster.isPrimary) {
    for (let i = 0; i < Number(process.env.WORKERS); i++) {
        cluster.fork();
    }
    cluster.on("exit", (worker, code) => {
        console.error(`worker ${worker.process.pid} exited with code ${code}`);
        process.exit(1);
    });
} else {
    await serve();
}
