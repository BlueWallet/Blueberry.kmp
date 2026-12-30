# Perseverus over echalote: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Send the Perseverus SDK's HTTP requests through echalote with one Tor circuit per SDK circuit tag, and prove it on desktop with a live, token-free `analyzeInputs` run.

**Architecture:** `EchaloteTransport` (`:perseverus` commonMain) implements the SDK's blocking `PerseverusTransport.send` with `runBlocking` over `Echalote.fetch(isolation = circuit)`, and closes idle tags with `Echalote.closeIsolation`. `ensureProvingKey` (`:perseverus` jvmMain) copies the bundled `pk.bin` out to a file. A `PERSEVERUS_LIVE=1`-gated jvmTest runs checkTransport, connect and analyzeInputs against real Tor.

**Tech Stack:** Kotlin Multiplatform (android + jvm), kotlinx-coroutines, echalote (vendored composite build), UniFFI bindings over JNA.

Spec: `docs/superpowers/specs/2026-12-12-perseverus-echalote-transport-design.md`

## Global Constraints

- Branch `feat/perseverus-sdk`, worktree `/workspace/blueberry-perseverus`. No commits, no pushes (user rule); "commit" steps below are replaced by leaving the tree uncommitted.
- Endpoint `https://api.btcmedusa.com`. No `buyTokens`, no payment, no redeem. `expectedServerPubkey = null`.
- Default timeout 120 000 ms when `timeoutMs == 0`. Idle tag close after 60 000 ms.
- `pk.bin` SHA-256 `2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483`, 4,394,320 bytes.
- Light tests only. No mocked Tor used to prove Tor behaviour; Tor is proven only by the live test.
- No UI, no iOS, no Limrun.

## File Structure

- Modify: `vendor/echalote.kmp` gitlink 6b830fd → 51b796c.
- Modify: `perseverus/build.gradle.kts` (echalote + coroutines in commonMain, kotlin-test-junit in jvmTest).
- Create: `perseverus/src/commonMain/kotlin/io/bluewallet/perseverus/EchaloteTransport.kt`.
- Create: `perseverus/src/jvmMain/kotlin/io/bluewallet/perseverus/ProvingKey.kt`.
- Create: `perseverus/src/jvmMain/resources/circuit-v11/pk.bin` (copied from the SDK submodule); `perseverus/SHA256SUMS` gains its line (the regen script already hashes everything under `src/jvmMain/resources`).
- Create: `perseverus/src/jvmTest/kotlin/io/bluewallet/perseverus/EchaloteTransportTest.kt`, `ProvingKeyTest.kt`, `PerseverusLiveTest.kt`.

---

### Task 1: Echalote bump and module dependencies

**Files:** `vendor/echalote.kmp`, `perseverus/build.gradle.kts`

- [ ] Step 1: `git -C vendor/echalote.kmp checkout 51b796c` (detached), then `git add` is NOT run; `git status` shows `M vendor/echalote.kmp`.
- [ ] Step 2: In `perseverus/build.gradle.kts` `sourceSets` add:

```kotlin
        commonMain.dependencies {
            implementation(libs.echalote)
            implementation(libs.kotlinx.coroutines.core)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.testJunit)
        }
```

- [ ] Step 3: `./gradlew :perseverus:compileKotlinJvm` → BUILD SUCCESSFUL.

### Task 2: EchaloteTransport

**Files:** Create `perseverus/src/commonMain/kotlin/io/bluewallet/perseverus/EchaloteTransport.kt`; Test `perseverus/src/jvmTest/kotlin/io/bluewallet/perseverus/EchaloteTransportTest.kt`

**Interfaces — Produces:**
- `class EchaloteTransport(defaultTimeoutMs: Long = 120_000, idleCloseMs: Long = 60_000, nowMs: () -> Long, fetch: suspend (TransportRequest, Abort) -> StreamResponse = ::echaloteFetch, closeIsolation: suspend (String) -> Unit = { Echalote.closeIsolation(it) }) : PerseverusTransport, AutoCloseable`
- `internal suspend fun echaloteFetch(request: TransportRequest, abort: Abort): StreamResponse`

- [ ] Step 1: Write the failing tests (fake `fetch`/`closeIsolation` lambdas test only the mapping and bookkeeping, never Tor):

```kotlin
class EchaloteTransportTest {
    private fun request(circuit: String = "q", timeoutMs: ULong = 0u) =
        TransportRequest("GET", "https://api.btcmedusa.com/v1/meta", listOf(Header("Accept", "application/json")), ByteArray(0), circuit, timeoutMs)

    @Test fun returns_any_status_with_body_and_drops_framing_headers() {
        val t = EchaloteTransport(fetch = { _, _ ->
            StreamResponse(403, "Forbidden", mapOf("content-length" to "9", "Content-Encoding" to "gzip", "Transfer-Encoding" to "chunked", "X-Id" to "1"), "{\"e\":1}".encodeToByteArray())
        }, closeIsolation = {})
        val res = t.send(request())
        assertEquals(403.toUShort(), res.status)
        assertEquals(listOf(Header("X-Id", "1")), res.headers)
        assertEquals("{\"e\":1}", res.body.decodeToString())
    }

    @Test fun passes_request_headers_as_a_map() {
        assertEquals(mapOf("A" to "2", "B" to "3"), requestHeaders(listOf(Header("A", "1"), Header("B", "3"), Header("A", "2"))))
    }

    @Test fun no_response_is_a_transport_failure() {
        val t = EchaloteTransport(fetch = { _, _ -> error("circuit failed") }, closeIsolation = {})
        val e = assertFailsWith<TransportException.Failed> { t.send(request()) }
        assertEquals("circuit failed", e.reason)
    }

    @Test fun times_out_with_the_request_timeout_or_the_default() {
        val hang: suspend (TransportRequest, Abort) -> StreamResponse = { _, _ -> awaitCancellation() }
        val t = EchaloteTransport(defaultTimeoutMs = 50, fetch = hang, closeIsolation = {})
        assertEquals("timed out after 30 ms", assertFailsWith<TransportException.Failed> { t.send(request(timeoutMs = 30u)) }.reason)
        assertEquals("timed out after 50 ms", assertFailsWith<TransportException.Failed> { t.send(request()) }.reason)
    }

    @Test fun closes_tags_idle_longer_than_the_limit_and_the_rest_on_close() {
        var now = 0L
        val closed = mutableListOf<String>()
        val ok = StreamResponse(200, "OK", emptyMap(), ByteArray(0))
        val t = EchaloteTransport(idleCloseMs = 60_000, nowMs = { now }, fetch = { _, _ -> ok }, closeIsolation = { closed += it })
        t.send(request("a"))
        t.send(request("b"))
        now = 60_000
        t.send(request("b"))
        assertEquals(emptyList(), closed)
        now = 60_001
        t.send(request("c"))
        assertEquals(listOf("a"), closed)
        t.close()
        assertEquals(setOf("a", "b", "c"), closed.toSet())
    }
}
```

- [ ] Step 2: `./gradlew :perseverus:jvmTest --tests '*EchaloteTransportTest*'` → FAIL (unresolved `EchaloteTransport`).
- [ ] Step 3: Implement:

```kotlin
package io.bluewallet.perseverus

/** Sends the Perseverus SDK's requests over echalote: one Tor circuit per SDK circuit tag. */
class EchaloteTransport(
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val idleCloseMs: Long = IDLE_CLOSE_MS,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val fetch: suspend (TransportRequest, Abort) -> StreamResponse = ::echaloteFetch,
    private val closeIsolation: suspend (String) -> Unit = { Echalote.closeIsolation(it) },
) : PerseverusTransport, AutoCloseable {
    private class Tag(var inFlight: Int = 0, var lastDoneMs: Long = 0)
    private val lock = Mutex()
    private val tags = HashMap<String, Tag>()
    private val closing = HashMap<String, CompletableDeferred<Unit>>()

    // The SDK calls send on its own blocking threads, so runBlocking is the bridge.
    override fun send(request: TransportRequest): TransportResponse =
        runBlocking {
            begin(request.circuit)
            try { exchange(request) } finally { end(request.circuit) }
        }

    /** Closes every tag's Tor connection. Call it after the SDK call returned. */
    override fun close() = runBlocking { closeTags { true } }

    private suspend fun exchange(request: TransportRequest): TransportResponse {
        val timeout = request.timeoutMs.toLong().takeIf { it > 0 } ?: defaultTimeoutMs
        val abort = Abort()
        val res = try {
            coroutineScope {
                val timer = launch { delay(timeout); abort.abort() }
                try { withTimeout(timeout) { fetch(request, abort) } } finally { timer.cancel() }
            }
        } catch (e: Exception) {
            throw TransportException.Failed(if (abort.aborted || e is TimeoutCancellationException) "timed out after $timeout ms" else e.message ?: e.toString())
        }
        return TransportResponse(res.status.toUShort(), responseHeaders(res.headers), res.body)
    }

    private suspend fun begin(tag: String) {
        while (true) {
            val pending = lock.withLock { closing[tag] ?: null.also { tags.getOrPut(tag, ::Tag).inFlight++ } } ?: return
            pending.await()
        }
    }

    private suspend fun end(tag: String) {
        val now = nowMs()
        lock.withLock { tags[tag]?.let { it.inFlight--; it.lastDoneMs = now } }
        closeTags { it.inFlight == 0 && now - it.lastDoneMs > idleCloseMs }
    }

    private suspend fun closeTags(which: (Tag) -> Boolean) {
        val picked = lock.withLock {
            tags.filterValues(which).keys.associateWith { CompletableDeferred<Unit>() }
                .also { m -> m.forEach { (tag, d) -> tags.remove(tag); closing[tag] = d } }
        }
        for ((tag, done) in picked) {
            try { runCatching { closeIsolation(tag) } } finally {
                lock.withLock { closing.remove(tag) }
                done.complete(Unit)
            }
        }
    }
}

internal suspend fun echaloteFetch(request: TransportRequest, abort: Abort): StreamResponse =
    Echalote.fetch(request.url, abort, request.method, requestHeaders(request.headers), request.body, isolation = request.circuit)

internal fun requestHeaders(headers: List<Header>): Map<String, String> = headers.associate { it.name to it.value }

// echalote decodes chunked and gzip/deflate bodies but keeps these headers as received.
private val FRAMING_HEADERS = listOf("Content-Length", "Content-Encoding", "Transfer-Encoding")

internal fun responseHeaders(headers: Map<String, String>): List<Header> =
    headers.filterKeys { k -> FRAMING_HEADERS.none { it.equals(k, ignoreCase = true) } }.map { Header(it.key, it.value) }

private const val DEFAULT_TIMEOUT_MS = 120_000L
private const val IDLE_CLOSE_MS = 60_000L
```

- [ ] Step 4: Re-run the test → PASS.

### Task 3: pk.bin bundling and copy-out

**Files:** Create `perseverus/src/jvmMain/resources/circuit-v11/pk.bin`, `perseverus/src/jvmMain/kotlin/io/bluewallet/perseverus/ProvingKey.kt`; Modify `perseverus/SHA256SUMS`; Test `perseverus/src/jvmTest/kotlin/io/bluewallet/perseverus/ProvingKeyTest.kt`

**Produces:** `fun ensureProvingKey(dir: String): String`, `const val PROVING_KEY_SHA256`.

- [ ] Step 1: Failing tests:

```kotlin
class ProvingKeyTest {
    @Test fun copies_the_bundled_key_and_replaces_a_damaged_copy() {
        val dir = Files.createTempDirectory("pk").toFile()
        try {
            val path = ensureProvingKey(dir.path)
            assertEquals(File(dir, "pk.bin").path, path)
            assertEquals(PROVING_KEY_SHA256, sha256Hex(File(path).readBytes()))
            File(path).writeBytes(byteArrayOf(1, 2, 3))
            ensureProvingKey(dir.path)
            assertEquals(PROVING_KEY_SHA256, sha256Hex(File(path).readBytes()))
        } finally { dir.deleteRecursively() }
    }
}
```

- [ ] Step 2: Run → FAIL (unresolved).
- [ ] Step 3: `cp vendor/perseverus-sdk/assets/circuit-v11/pk.bin perseverus/src/jvmMain/resources/circuit-v11/pk.bin`, add its `sha256sum` line to `perseverus/SHA256SUMS` in sorted order, and implement:

```kotlin
package io.bluewallet.perseverus

/** SHA-256 of the bundled Groth16 proving key (circuit v11). */
const val PROVING_KEY_SHA256 = "2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483"

/** Writes the bundled pk.bin to [dir]/pk.bin unless an intact copy is there, and returns its path. */
fun ensureProvingKey(dir: String): String {
    val target = File(dir, "pk.bin")
    if (target.isFile && sha256Hex(target.readBytes()) == PROVING_KEY_SHA256) return target.path
    val bytes = checkNotNull(EchaloteTransport::class.java.getResourceAsStream("/circuit-v11/pk.bin")) { "pk.bin is not bundled" }.use { it.readBytes() }
    check(sha256Hex(bytes) == PROVING_KEY_SHA256) { "bundled pk.bin checksum mismatch" }
    target.parentFile.mkdirs()
    val tmp = File(dir, "pk.bin.tmp")
    tmp.writeBytes(bytes)
    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    return target.path
}

internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
```

- [ ] Step 4: Run → PASS. `(cd perseverus && sha256sum -c SHA256SUMS)` → all OK.

### Task 4: Live test (real Tor, gated)

**Files:** Create `perseverus/src/jvmTest/kotlin/io/bluewallet/perseverus/PerseverusLiveTest.kt`

**Consumes:** `EchaloteTransport`, `echaloteFetch`, `ensureProvingKey`.

- [ ] Step 1: Write the test. It is skipped (`Assume.assumeTrue`) unless `PERSEVERUS_LIVE=1`; it reads `PERSEVERUS_COIN=txid:vout:height[:sats]` and `PERSEVERUS_TIP`. It wraps `echaloteFetch` to print one line per request (method, path, circuit, status, ms) and prints `perseverus-live: <step> <ms> ms` for: checkTransport (Tor start-up included; one retry on INCONCLUSIVE; must be PASS, prints distinct/shared/refused/changed), connect, serverPubkey, currentMonth, tokenBalance (must be 0), analyzeInputs (must throw `PerseverusException.InsufficientTokens`), close, total. Temp dirs are deleted at the end.
- [ ] Step 2: `./gradlew :perseverus:jvmTest` without the env var → the live test is reported skipped, others pass.

### Task 5: Verification and live run

- [ ] `./gradlew :perseverus:jvmTest :shared:jvmTest ktlintCheck detekt :androidApp:assembleDebug` → BUILD SUCCESSFUL.
- [ ] Pick the coin (2026 mainnet, few outputs, height inside `/v1/meta` `filters.covered_ranges`), the tip from the explorer.
- [ ] `PERSEVERUS_LIVE=1 PERSEVERUS_COIN=... PERSEVERUS_TIP=... ./gradlew :perseverus:jvmTest --tests '*PerseverusLiveTest*' --rerun`; copy the test's stdout (from `perseverus/build/test-results/jvmTest/*.xml`) to `/workspace/perseverus-live-evidence/`.
