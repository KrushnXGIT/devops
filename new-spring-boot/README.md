# driftwatch

Reproducible, statistically honest safety checks for **model migrations**.

When a new frontier model ships (every few weeks), you want to know: *is it safe to move
my agent from the old model to the new one?* driftwatch answers that with evidence you can
defend, and refuses to answer when the evidence is not good enough.

## What it guarantees

1. **Deterministic calls** — temperature 0, fixed seed per run, and the provider's
   *returned* model snapshot is recorded, not assumed from the request.
2. **Repeated runs** — every case runs N times per model (default 3). If a model disagrees
   with itself at temperature 0, the case is marked **flaky** and excluded from the
   verdict instead of being reported as a regression.
3. **No false confidence** — the verdict compares clean paired cases with **McNemar's
   exact test** on discordant outcomes. A 1-case difference in 30 is not a regression.
4. **Evidence gate** — fewer than `--min-cases` (default 20) clean paired cases, more than
   20% flaky cases, or more than 5% errored cases produces `INCONCLUSIVE`, never `SAFE`.
5. **Bounded cost** — `--budget-usd` is a hard cap reserved *before* each call.
6. **Bounded latency** — retries only on 429/408/409/425/5xx, capped exponential backoff
   with jitter, and a per-provider circuit breaker.
7. **Idempotent** — completed outputs are cached by content hash, so reruns cost nothing
   and results remain reproducible after a provider deprecates a model.
8. **Auditable** — `--audit` writes a JSONL trail of every call, grade and verdict
   (snapshot, request id, tokens, latency, output hash, raw output).

## Verdicts

| Verdict | Meaning |
|---|---|
| `SAFE` | No statistically detectable regression. Safe to migrate. |
| `IMPROVED` | Candidate is significantly better. |
| `REGRESSED` | Candidate is significantly worse. Do not migrate. |
| `INCONCLUSIVE` | Not enough clean evidence. Do not act on this result. |

## Usage

```bash
export OPENAI_API_KEY=...
export ANTHROPIC_API_KEY=...

./mvnw -q package

java -jar target/driftwatch-0.1.0.jar \
  --cases examples/cases.json \
  --baseline anthropic:claude-opus-5-5 \
  --candidate anthropic:claude-opus-5-6 \
  --runs 3 \
  --budget-usd 5 \
  --cache .driftwatch/cache \
  --audit .driftwatch/audit.jsonl \
  --out report.md
```

Models are `provider:model[@snapshot]`. Providers: `openai`, `anthropic`
(openai-compatible endpoints via `OPENAI_BASE_URL`, Anthropic via `ANTHROPIC_BASE_URL`).

Run `java -jar target/driftwatch-0.1.0.jar --help` for all flags.

### Verify an install (no API keys, no network)

```bash
docker run --rm -v /opt/driftwatch:/work \
  ghcr.io/krushnxgit/driftwatch:latest \
  --self-test --out /work/report.md --audit /work/audit.jsonl --cache /work/cache
```

`--self-test` runs 20 cases × 3 runs × 2 models against a built-in deterministic mock
provider. It exercises the report, audit log, cache and file permissions, and fails if the
verdict is not `SAFE`. Use it to prove a deployment works before adding credentials.

## Docker

```bash
docker build -t driftwatch:local .
docker run --rm \
  -e OPENAI_API_KEY -e ANTHROPIC_API_KEY \
  -v "$PWD/examples:/cases:ro" \
  driftwatch:local \
  --cases /cases/cases.json \
  --baseline anthropic:claude-opus-5-5 \
  --candidate anthropic:claude-opus-5-6
```

The image is multi-stage, runs as UID `10001`, and has no build tooling in the runtime
layer. Container args are passed straight to the CLI.

## CI / GHCR

`.github/workflows/driftwatch-ghcr.yml`:

- **Pull requests**: runs the 46 tests, then builds the image (does not push).
- **Push to `main`**, tag **`driftwatch-v*`**, or manual dispatch: tests, builds and pushes
  to `ghcr.io/<owner>/driftwatch` with `latest` (default branch), branch, tag and `sha-*`
  tags.

Pull the published image:

```bash
docker pull ghcr.io/krushnxgit/driftwatch:latest
```


## Case format

`cases.json` is a JSON array:

```json
[
  {
    "id": "refund-json",
    "prompt": "Extract a refund as JSON with refund_id and amount.",
    "reference": "{\"refund_id\":\"r1\",\"amount\":10}",
    "grader": { "type": "json", "config": { "required": ["refund_id", "amount"] } }
  }
]
```

Grader types:

| Type | Config | Passes when |
|---|---|---|
| `exact` | `caseSensitive` (default false), whitespace-normalized | output equals `reference` |
| `contains` | `value` | output contains the value (case-insensitive) |
| `regex` | `pattern`, `flags` (`i`,`m`,`s`), `mustMatch` (default true) | pattern found / not found as required |
| `json` | `required` (dot paths, `items[0].sku`) | output is valid JSON with all required fields |
| `judge` | `rubric`, `threshold` (1–5, default 4) | judge model scores candidate vs `reference` |

`judge` graders require `--judge provider:model` and a `reference` on the case.
An unparseable judge reply is treated as **unusable** (case excluded), never as a failure.

## Library use

The engine is plain Java 21 with no framework: implement `Runner.ModelCaller` and
`Runner.GraderFactory` (or use `Main` as the reference wiring), then call `Runner.run`.
`Evaluator`, `Stats`, `Graders`, `Resilience`, `BudgetGuard` and `IdempotencyStore` are
usable independently.

## Build & test

```bash
./mvnw test        # 46 tests, no network required
./mvnw package     # produces a runnable shaded jar
```

## Notes on trust

This is statistical evidence, not a proof. It will not catch a failure mode your cases do
not exercise. Feed it real production traces; the verdict is only as good as the cases.
