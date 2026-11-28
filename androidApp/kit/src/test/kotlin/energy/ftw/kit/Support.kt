package energy.ftw.kit

import energy.ftw.kit.checks.ApprovalVectors
import energy.ftw.kit.checks.IdentityVectors
import energy.ftw.kit.identity.PasskeyAuthenticator
import energy.ftw.kit.identity.PasskeyCancelled
import energy.ftw.kit.identity.PasskeyOutcome
import energy.ftw.kit.store.MemoryStore
import energy.ftw.kit.store.SecureStore
import energy.ftw.kit.store.SecureStoreUnavailable
import energy.ftw.wire.crypto.Primitives
import energy.ftw.wire.support.bytesFromHex
import java.io.File
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * The shared vector files, read in place under appleApp/. Gradle passes the
 * repository's root as `ftw.repoRoot`; nothing is copied into androidApp/.
 */
object VectorFiles {
    private val resources: File by lazy {
        val root = checkNotNull(System.getProperty("ftw.repoRoot")) { "run the tests through Gradle, which sets ftw.repoRoot" }
        File(root, "appleApp/FTWKit/Tests/FTWKitTests/Resources")
    }

    fun text(name: String): String = File(resources, name).readText()

    val identity: IdentityVectors by lazy { IdentityVectors.parse(text(IdentityVectors.FILE)) }

    val approval: ApprovalVectors by lazy { ApprovalVectors.parse(text(ApprovalVectors.FILE)) }
}

/**
 * Runs a suspending block to its end on this thread. The fakes here never
 * suspend, so the block finishes before this returns; one that did suspend
 * fails the test. `:kit` takes no coroutine library for this.
 */
fun <T> runNow(block: suspend () -> T): T {
    var result: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
    return checkNotNull(result) { "the block suspended" }.getOrThrow()
}

/** The twin of Fakes.swift's FakePasskeys. */
class FakePasskeys(
    var prf: ByteArray? = bytesFromHex("a0a1a2a3a4a5a6a7a8a9aaabacadaeafb0b1b2b3b4b5b6b7b8b9babbbcbdbebf"),
    var credentialID: String = "Y3JlZC0x",
) : PasskeyAuthenticator {
    override var isAvailable = true
    var cancel = false
    var fail = false
    var prfOnlyOnAssert = false
    var registrations = 0
        private set
    val assertions = mutableListOf<List<String>>()

    /** When set, a registration waits here, as a passkey sheet waits on a person. */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun register(label: String, userHandle: ByteArray, excludeCredentialIDs: List<String>): PasskeyOutcome {
        registrations += 1
        gate?.await()
        if (cancel) throw PasskeyCancelled()
        if (fail) throw Primitives.CryptoException("platform failed")
        if (prfOnlyOnAssert) return PasskeyOutcome(credentialID, null, prfEnabled = prf != null)
        return PasskeyOutcome(credentialID, prf)
    }

    override suspend fun assert(credentialIDs: List<String>): PasskeyOutcome {
        assertions.add(credentialIDs)
        if (cancel) throw PasskeyCancelled()
        if (fail) throw Primitives.CryptoException("platform failed")
        return PasskeyOutcome(credentialID, prf)
    }
}

/**
 * The twin of ReviewFixTests.swift's LockedStore: a store that cannot
 * answer, as the Keychain before the first unlock. Every read throws, and
 * every write is counted.
 */
class LockedStore : SecureStore {
    val writes = mutableListOf<String>()

    override fun get(key: String): ByteArray? = null

    override fun read(key: String): ByteArray? = throw SecureStoreUnavailable(-25308)

    override fun put(key: String, value: ByteArray) {
        writes.add(key)
    }

    override fun remove(key: String) {}
}

/**
 * The twin of StoreFailureTests.swift's FlakyStore: a store that holds its
 * values but can stop answering and stop keeping, as a Keystore-backed
 * store does while its key is invalidated or not yet unlocked. While
 * [unreadable], or for a key in [unreadableKeys], [get] gives null and
 * [read] throws, yet a write still lands, as one under a fresh key would.
 * A key [refuses] names is never kept: [write] throws, and [put] drops it
 * without a word. Every write is counted in [writes].
 */
class FlakyStore : SecureStore {
    private val held = MemoryStore()
    var unreadable = false
    var unreadableKeys: Set<String> = emptySet()
    var refuses: (String) -> Boolean = { false }
    val writes = mutableListOf<String>()

    private fun answers(key: String) = !unreadable && key !in unreadableKeys

    override fun get(key: String): ByteArray? = if (answers(key)) held.get(key) else null

    override fun read(key: String): ByteArray? = if (answers(key)) held.get(key) else throw SecureStoreUnavailable(-25308)

    override fun put(key: String, value: ByteArray) {
        writes += key
        if (!refuses(key)) held.put(key, value)
    }

    override fun write(key: String, value: ByteArray) {
        writes += key
        if (refuses(key)) throw SecureStoreUnavailable(-34018)
        held.put(key, value)
    }

    override fun remove(key: String) {
        held.remove(key)
    }
}
