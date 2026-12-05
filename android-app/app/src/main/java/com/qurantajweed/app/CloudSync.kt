package com.qurantajweed.app

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.DocumentSnapshot
import kotlinx.coroutines.withTimeout
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class CloudStatus { SIGNED_OUT, SIGNING_IN, SYNCING, SYNCED, ERROR }

data class CloudState(
    val status: CloudStatus = CloudStatus.SIGNED_OUT,
    val name: String = "",
    val email: String = "",
    val photoUrl: String? = null,
    val lastSyncAtMs: Long? = null,
    /** Changes on this device that have not reached the cloud yet. */
    val pending: Int = 0,
    /** Automatic sync (true) or only when the user taps "Sync now" (false). */
    val autoSync: Boolean = true,
    /** "offline", "permission-denied", or a short code; null when fine or cancelled. */
    val error: String? = null
) {
    val isSignedIn: Boolean get() = email.isNotEmpty()
}

/**
 * Cloud sync of the reading history (last-read position + bookmarks) through the user's Google account.
 *
 * The backup XML (same format as the file backup) is stored in one Firestore document per user, `users/{uid}`, that only
 * that user can read or write (see firestore.rules in the web repo). The newest change to each bookmark / the last-read
 * position wins when two devices differ. Sign-in uses Credential Manager ("Sign in with Google") + Firebase Auth.
 */
class CloudSync(private val appContext: Context, private val repo: QuranRepository) {
    companion object {
        private const val TAG = "CloudSync"
        /** Local changes are sent at most this long after the first unsent change (reading keeps changing the position, so it is a fixed interval, not a quiet period). */
        private const val PUSH_DELAY_MS = 30_000L
        /** While the app is open, the other device's changes are pulled this often. */
        private const val PULL_INTERVAL_MS = 60_000L
        /** Foreground re-syncs closer together than this are skipped. */
        private const val MIN_SYNC_GAP_MS = 20_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val syncMutex = Mutex()
    private var pushJob: Job? = null
    private var pullJob: Job? = null
    private var lastSyncStartMs = 0L
    private var started = false

    private val _state = MutableStateFlow(CloudState())
    val state: StateFlow<CloudState> = _state.asStateFlow()

    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()
    private val db: FirebaseFirestore get() = FirebaseFirestore.getInstance()

    /** Call once from onCreate: restores the sign-in (if any) and syncs at once. */
    fun start() {
        if (started) return
        started = true
        _state.update { it.copy(pending = repo.getPendingCount(), autoSync = repo.isAutoSyncEnabled()) }
        repo.addLocalChangeListener { schedulePush() }
        repo.addPendingListener { _state.update { it.copy(pending = repo.getPendingCount()) } }
        val user = try { auth.currentUser } catch (t: Throwable) { Log.e(TAG, "Firebase unavailable", t); null }
        if (user != null) {
            applyUser(user)
            if (repo.isAutoSyncEnabled()) syncNow(force = true)
        }
    }

    /** The user chose automatic sync on or off. Turning it on syncs at once. */
    fun setAutoSync(enabled: Boolean) {
        repo.setAutoSyncEnabled(enabled)
        _state.update { it.copy(autoSync = enabled) }
        if (enabled) { if (_state.value.isSignedIn) syncNow(force = true) } else pushJob?.cancel()
    }

    /** Re-sync when the app comes back to the foreground (skipped if one just ran). */
    fun onForeground() {
        if (!_state.value.isSignedIn || !repo.isAutoSyncEnabled()) return
        syncNow(force = false)
        pullJob?.cancel()
        pullJob = scope.launch {
            while (true) {
                delay(PULL_INTERVAL_MS)
                if (_state.value.isSignedIn && repo.isAutoSyncEnabled()) syncNow(force = false)
            }
        }
    }

    /** The app is going to the background: send pending changes now. */
    fun onBackground() {
        if (!_state.value.isSignedIn || !repo.isAutoSyncEnabled()) return
        pullJob?.cancel()
        if (repo.getPendingCount() > 0) syncNow(force = true)
    }

    private fun applyUser(user: FirebaseUser?, status: CloudStatus? = null) {
        _state.update {
            if (user == null) {
                CloudState(pending = repo.getPendingCount(), autoSync = repo.isAutoSyncEnabled())
            } else {
                it.copy(
                    name = user.displayName.orEmpty(),
                    email = user.email.orEmpty(),
                    photoUrl = user.photoUrl?.toString(),
                    status = status ?: if (it.status == CloudStatus.SIGNED_OUT || it.status == CloudStatus.SIGNING_IN) CloudStatus.SYNCED else it.status
                )
            }
        }
    }

    private fun schedulePush() {
        if (!_state.value.isSignedIn || !repo.isAutoSyncEnabled()) return
        if (pushJob?.isActive == true) return // already scheduled: the interval is fixed, not restarted by every change
        pushJob = scope.launch {
            delay(PUSH_DELAY_MS)
            syncNow(force = true)
        }
    }

    /**
     * Delta sync: pulls only what changed in the cloud since the last sync, merges it, then pushes only what changed here.
     * Calls never overlap; a manual "Sync now" always runs.
     */
    fun syncNow(force: Boolean = true, manual: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSyncStartMs < MIN_SYNC_GAP_MS) return
        pushJob?.cancel()
        scope.launch {
            syncMutex.withLock {
                val user = auth.currentUser ?: return@withLock
                lastSyncStartMs = System.currentTimeMillis()
                _state.update { it.copy(status = CloudStatus.SYNCING, error = null) }
                try {
                    withTimeout(60_000L) { runDeltaSync(user.uid) }
                    _state.update { it.copy(status = CloudStatus.SYNCED, lastSyncAtMs = System.currentTimeMillis(), error = null, pending = repo.getPendingCount()) }
                } catch (t: Throwable) {
                    Log.w(TAG, "Sync failed", t)
                    // Only a sync the user asked for shows a (friendly) message; automatic retries fail silently.
                    _state.update { it.copy(status = CloudStatus.ERROR, error = if (manual) describe(t) else null, pending = repo.getPendingCount()) }
                }
            }
        }
    }

    private suspend fun runDeltaSync(uid: String) {
        val userDoc = db.collection("users").document(uid)
        // One-time: bring in what the old single-document backup holds, then send everything once as separate records.
        if (!repo.isLegacyMigrated(uid)) {
            val snap = userDoc.get(Source.SERVER).awaitTask()
            if (snap.exists()) repo.mergeCloudXml(snap.getString("xml"))
            repo.setLegacyMigrated(uid)
        }
        if (!repo.isDeltaInitialized()) {
            repo.markEverythingDirty()
            repo.setDeltaInitialized()
        }
        // Pull: only records the cloud changed after the last sync.
        val cursor = repo.getSyncCursor()
        val ts = Timestamp(cursor / 1_000_000_000L, (cursor % 1_000_000_000L).toInt())
        var newest = cursor
        fun track(d: DocumentSnapshot) {
            val t = d.getTimestamp("updatedAt") ?: return
            val ns = t.seconds * 1_000_000_000L + t.nanoseconds
            if (ns > newest) newest = ns
        }
        fun query(name: String) = userDoc.collection(name).whereGreaterThan("updatedAt", ts).orderBy("updatedAt", Query.Direction.ASCENDING)
        val sessions = ArrayList<ReadingSession>()
        for (d in query("sessions").get(Source.SERVER).awaitTask().documents) {
            track(d)
            val surah = d.getLong("surah")?.toInt() ?: continue
            sessions.add(ReadingSession(d.id, surah, d.getLong("from")?.toInt() ?: continue, d.getLong("to")?.toInt() ?: continue,
                d.getLong("startMs") ?: continue, d.getLong("endMs") ?: continue, d.getBoolean("deleted") ?: false, d.getString("src").orEmpty()))
        }
        val bookmarks = ArrayList<BookmarkSync>()
        for (d in query("bookmarks").get(Source.SERVER).awaitTask().documents) {
            track(d)
            bookmarks.add(BookmarkSync(d.getLong("surah")?.toInt() ?: continue, d.getLong("verse")?.toInt() ?: continue,
                d.getLong("ts") ?: continue, d.getBoolean("deleted") ?: false, d.getString("src").orEmpty()))
        }
        val devices = ArrayList<DevicePos>()
        for (d in query("devices").get(Source.SERVER).awaitTask().documents) {
            track(d)
            devices.add(DevicePos(d.id, d.getLong("surah")?.toInt() ?: continue, d.getLong("verse")?.toInt() ?: continue, d.getLong("ts") ?: continue))
        }
        repo.applyPulled(sessions, bookmarks, devices)
        // Push: only what changed on this device.
        val pending = repo.getPendingChanges()
        if (pending.count > 0) {
            val ops = ArrayList<Pair<com.google.firebase.firestore.DocumentReference, Map<String, Any>>>()
            for (s in pending.sessions) ops.add(userDoc.collection("sessions").document(s.id) to mapOf(
                "surah" to s.surah, "from" to s.from, "to" to s.to, "startMs" to s.startMs, "endMs" to s.endMs,
                "src" to s.src, "deleted" to s.deleted, "updatedAt" to FieldValue.serverTimestamp()))
            for (b in pending.bookmarks) ops.add(userDoc.collection("bookmarks").document(b.id) to mapOf(
                "surah" to b.surah, "verse" to b.verse, "ts" to b.ts, "src" to b.src, "deleted" to b.deleted,
                "updatedAt" to FieldValue.serverTimestamp()))
            pending.device?.let { d -> ops.add(userDoc.collection("devices").document(QuranRepository.SOURCE) to mapOf(
                "surah" to d.surah, "verse" to d.verse, "ts" to d.ts, "updatedAt" to FieldValue.serverTimestamp())) }
            for (chunk in ops.chunked(400)) {
                val batch = db.batch()
                chunk.forEach { (ref, data) -> batch.set(ref, data) }
                batch.commit().awaitTask()
            }
            repo.markPushed(pending)
        }
        if (newest > cursor) repo.setSyncCursor(newest)
    }

    /** "Sign in with Google": account picker (or add-account) from Credential Manager, then Firebase Auth. */
    fun signIn(activity: Activity) {
        if (_state.value.status == CloudStatus.SIGNING_IN) return
        _state.update { it.copy(status = CloudStatus.SIGNING_IN, error = null) }
        scope.launch {
            try {
                val webClientId = appContext.getString(R.string.default_web_client_id)
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(GetSignInWithGoogleOption.Builder(webClientId).build())
                    .build()
                val result = CredentialManager.create(activity).getCredential(activity, request)
                val credential = result.credential
                if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    throw IllegalStateException("unexpected-credential")
                }
                val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                val authResult = auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).awaitTask()
                applyUser(authResult.user, CloudStatus.SYNCING)
                syncNow(force = true, manual = true)
            } catch (c: GetCredentialCancellationException) {
                _state.update { it.copy(status = CloudStatus.SIGNED_OUT, error = null) }
            } catch (t: Throwable) {
                Log.w(TAG, "Sign-in failed", t)
                _state.update { it.copy(status = CloudStatus.SIGNED_OUT, error = describe(t)) }
            }
        }
    }

    fun signOut() {
        pushJob?.cancel()
        try { auth.signOut() } catch (_: Throwable) {}
        scope.launch {
            try {
                CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
            } catch (_: Throwable) {}
        }
        _state.value = CloudState(pending = repo.getPendingCount(), autoSync = repo.isAutoSyncEnabled())
    }

    /** True only when the device really has no usable network (so "offline" is never shown while connected). */
    private fun hasNetwork(): Boolean = try {
        val cm = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Throwable) { true }

    private fun describe(t: Throwable): String = when {
        t is FirebaseFirestoreException && t.code == FirebaseFirestoreException.Code.PERMISSION_DENIED -> "permission-denied"
        t is androidx.credentials.exceptions.NoCredentialException -> "no-google-account"
        t is GetCredentialException -> t.type.substringAfterLast('.').ifEmpty { "sign-in-failed" }
        !hasNetwork() && (t is FirebaseFirestoreException || t is com.google.firebase.FirebaseNetworkException ||
            t is kotlinx.coroutines.TimeoutCancellationException) -> "offline"
        // Connected but the server could not be reached: show the real reason instead of a misleading "offline".
        t is FirebaseFirestoreException -> t.code.name + (t.message?.let { ": " + it.take(80) } ?: "")
        t is kotlinx.coroutines.TimeoutCancellationException -> "timeout"
        t is com.google.firebase.FirebaseNetworkException -> "network: " + (t.message?.take(80) ?: "")
        t is FirebaseException -> t.message?.take(80) ?: "firebase"
        else -> t.javaClass.simpleName
    }
}

/** Waits for a Play-services Task without extra dependencies. */
private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
