import assert from "node:assert/strict";
import test from "node:test";
import worker from "./worker.mjs";

const url = "https://feedback.example/v1/batches";
const sample = {
    schema: 2, policy: 1, version: "1.3.1",
    records: [{ reading: "こうえん", text: "講演", original: "公園" }],
};

function setup(limit = true) {
    const records = new Map();
    return {
        records,
        async post(body, headers = {}) {
            const request = new Request(url, {
                method: "POST",
                headers: { "Content-Type": "application/json", ...headers },
                body: typeof body === "string" ? body : JSON.stringify(body),
            });
            return worker.fetch(request, {
                INGEST_LIMIT: { limit: async () => ({ success: limit }) },
                REPORTS: {
                    put: async (key, value, options) => {
                        assert.equal(options.onlyIf.etagDoesNotMatch, "*");
                        assert.match(key, /^v2\/[0-9a-f]{64}\.json$/);
                        if (!records.has(key)) records.set(key, JSON.parse(value));
                    },
                },
            });
        },
    };
}

test("stores only the conversion fields and deduplicates a batch", async () => {
    const { records, post } = setup();
    assert.equal((await post({ ...sample, app: "private", installationId: "id" })).status, 204);
    assert.equal((await post(sample)).status, 204);
    assert.equal(records.size, 1);
    assert.equal((await post({ ...sample, version: "1.4.0-beta.1" })).status, 204);
    const rc = { ...sample, version: "1.4.0-rc.1" };
    assert.equal((await post(rc)).status, 204);
    assert.equal(records.size, 3);
    assert.deepEqual([...records.values()][0], sample);
    assert.deepEqual([...records.values()][2], rc);
});

test("needs no credentials but rejects rate-limited requests", async () => {
    assert.equal((await setup().post(sample, { Authorization: "Bearer old-invite" })).status, 204);
    assert.equal((await setup(false).post(sample)).status, 429);
});

test("rejects old schemas, unknown policies, disallowed content and oversized bodies", async () => {
    const { records, post } = setup();
    assert.equal((await post({ ...sample, schema: 1, version: "1.0.0-alpha.5" })).status, 400);
    assert.equal((await post({ ...sample, policy: 2 })).status, 400);
    const { policy, ...withoutPolicy } = sample;
    assert.equal((await post(withoutPolicy)).status, 400);
    assert.equal((await post({ ...sample, version: "1.0.0-rc.dev" })).status, 400);
    assert.equal((await post({ ...sample, records: [{ reading: "ぱすわーど", text: "秘密123" }] })).status, 400);
    assert.equal((await post("x".repeat(48 * 1024 + 1))).status, 400);
    assert.equal(records.size, 0);
});
