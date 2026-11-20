# EduRepo performance check — 20/11/2026

## Measurement setup

Java 25, Spring Boot 4.1.2, local MySQL 8.0.46 with 294 documents (293 published) and 565 reviews. A separate app instance ran on port 8081 with the `dev` profile, sample seeding and indexing worker disabled. The existing instance on port 8080 was left alone. Each public route had two warmups followed by 20 sequential HTTP samples through one `HttpClient`. The same script and database were used before and after changes. Detail requests incremented their view counter, so the database was not a frozen snapshot.

The reported p95 uses a conservative upper-rank estimate. At 20 samples it equals the slowest sample, so treat p95 differences as directional rather than a stable tail-latency estimate.

| Public operation | Before p50/p95 ms | After p50/p95 ms |
| --- | ---: | ---: |
| Home `/` | 171 / 310 | 116 / 173 |
| Repository | 55 / 80 | 52 / 65 |
| Search `keyword=java` | 61 / 87 | 59 / 72 |
| Document detail | 58 / 65 | 59 / 91 |
| Suggestions API | 24 / 28 | 14 / 16 |
| Login page | 9 / 14 | 8 / 12 |

Raw results: [baseline](performance-baseline.json) and [after](performance-after.json). Run `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/performance-smoke.ps1` from the project root to repeat.

The authenticated chat status request took 1,986 ms p50 and 2,043 ms p95 across 10 samples before changing the workspace call. It ran `corpusSummary()`, which walks every published document and checks its access, checksum/index and processing state. The workspace now calls the lightweight `client-status` endpoint; this took 32 ms p50 and 100 ms p95 across 10 samples. The full status endpoint remains available for operational checks. Loading 10 chat sessions took 27 ms p50 before this change; loading 2 messages took 30 ms p50. The chat smoke test used a database catalog question, so it did not call OpenAI or RAG retrieval.

MySQL `EXPLAIN ANALYZE` on the published newest page scanned 294 documents and took about 0.95 ms. The full suggestions search with `%java%` across metadata and joined names took about 7.8 ms. Those timings and the small current table do not justify a new index. No Flyway migration was added. The leading wildcard search still requires a scan with the current matching semantics.

The old stylesheet entry requested 27 local CSS imports (about 431 KB total raw). The generated bundle preserves import order in one local request and is 74,898 bytes over HTTP gzip. The compressed home HTML is about 14,710 bytes. Production already sets a one-hour static cache; stylesheet links now carry version `3.0`. `node scripts/build-css.mjs` regenerates the bundle, and `node scripts/build-css.mjs --check` detects drift.

Browser access was unavailable in this environment and headless Chrome did not start, so LCP, INP and CLS were not captured. The live OpenAI response time, RAG retrieval timing, source-position interaction, and production network latency were not benchmarked. Existing `AssistantMonitoringService` records separate OpenAI and retrieval timers; this run did not generate a comparable RAG question before and after. The detail p95 increase is retained in the table and should be rechecked with a stable snapshot and more samples before attributing it to a code change.
