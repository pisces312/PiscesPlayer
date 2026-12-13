package com.pisces312.piscesplayer.inference

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.IntentCompat
import com.pisces312.piscesplayer.data.score.downloadScoreModelArchive
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import timber.log.Timber

internal enum class EngineInstallMode { INSTALL, UPDATE, REINSTALL }

internal data class EngineRelease(val version: String, val url: String, val bytes: Long, val sha256: String)

internal sealed interface EngineInstallState {
    data object Idle : EngineInstallState
    data object Checking : EngineInstallState
    data class Available(val release: EngineRelease) : EngineInstallState
    data class Downloading(val progress: Float?) : EngineInstallState
    data object InstallPermission : EngineInstallState
    data object Installing : EngineInstallState
    data class Confirm(val intent: Intent) : EngineInstallState
    data object UpToDate : EngineInstallState
    data object Failed : EngineInstallState
}

@Singleton
internal class InferenceInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
    baseClient: OkHttpClient,
) {
    private val client = baseClient.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pm = context.packageManager
    val packageName = if (context.packageName.endsWith(".debug")) "$ENGINE_PACKAGE.debug" else ENGINE_PACKAGE
    private val mutableVersion = MutableStateFlow(installed()?.versionName)
    val installedVersion = mutableVersion.asStateFlow()
    private val mutableState = MutableStateFlow<EngineInstallState>(EngineInstallState.Idle)
    val state = mutableState.asStateFlow()
    private var waiting: CompletableDeferred<Boolean>? = null
    private var mode = EngineInstallMode.INSTALL
    private var operation: Job? = null
    private var pendingApk: File? = null
    private var pendingSession: Int? = null

    fun installed(): PackageInfo? = runCatching {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(packageName, PackageManager.GET_META_DATA)
            .takeIf { isCompatible(it) && pm.checkSignatures(context.packageName, packageName) == PackageManager.SIGNATURE_MATCH }
    }.getOrNull()

    fun refreshInstalled() {
        mutableVersion.value = installed()?.versionName
    }

    suspend fun awaitEngine(): Boolean = withContext(Dispatchers.Main.immediate) {
        if (installed() != null) return@withContext true
        val result = waiting ?: CompletableDeferred<Boolean>().also {
            waiting = it
            if (state.value == EngineInstallState.Idle) request(EngineInstallMode.INSTALL)
        }
        result.await()
    }

    fun request(nextMode: EngineInstallMode) {
        if (operation?.isActive == true || pendingSession != null) return
        mode = nextMode
        mutableState.value = EngineInstallState.Checking
        operation = scope.launch {
            try {
                val current = installed()?.versionName
                val release = withContext(Dispatchers.IO) {
                    findRelease(current.takeIf { mode == EngineInstallMode.REINSTALL })
                }
                mutableState.value = if (mode == EngineInstallMode.UPDATE && current != null &&
                    compareEngineVersions(release.version, current) <= 0
                ) EngineInstallState.UpToDate else EngineInstallState.Available(release)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fail(failure)
            }
        }
    }

    fun retry() = request(mode)

    fun download(release: EngineRelease) = prepareApk {
        downloadScoreModelArchive(client, it, release.url, release.bytes, release.sha256) { progress ->
            mutableState.value = EngineInstallState.Downloading(progress)
        }
    }

    fun importApk(uri: Uri) = prepareApk { target ->
        val job = currentCoroutineContext()
        val limit = 64L * 1024 * 1024
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var size = 0L
                while (true) {
                    job.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    size += count
                    require(size <= limit) { "Engine APK exceeds size limit" }
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    private fun prepareApk(fill: suspend (File) -> Unit) {
        if (operation?.isActive == true || pendingSession != null) return
        mutableState.value = EngineInstallState.Downloading(null)
        operation = scope.launch {
            var staging: File? = null
            try {
                val apk = withContext(Dispatchers.IO) {
                    val file = File.createTempFile("inference-engine-", ".apk", context.cacheDir)
                    staging = file
                    fill(file)
                    verify(file)
                    file
                }
                pendingApk?.delete()
                pendingApk = apk
                install(apk)
            } catch (cancelled: CancellationException) {
                staging?.delete()
                throw cancelled
            } catch (failure: Exception) {
                staging?.delete()
                fail(failure)
            }
        }
    }

    fun resumeInstall() {
        val apk = pendingApk ?: return
        if (operation?.isActive == true || pendingSession != null) return
        operation = scope.launch {
            try {
                install(apk)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fail(failure)
            }
        }
    }

    fun confirmationOpened() {
        mutableState.value = EngineInstallState.Installing
    }

    fun abandonInstall() {
        pendingSession?.let { runCatching { pm.packageInstaller.abandonSession(it) } }
        pendingSession = null
        pendingApk?.delete()
        pendingApk = null
        mutableState.value = EngineInstallState.Failed
    }

    private suspend fun install(apk: File) {
        if (!pm.canRequestPackageInstalls()) {
            mutableState.value = EngineInstallState.InstallPermission
            return
        }
        mutableState.value = EngineInstallState.Installing
        val installer = pm.packageInstaller
        val sessionId = withContext(Dispatchers.IO) {
            installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(packageName)
                setSize(apk.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            })
        }
        pendingSession = sessionId
        try {
            withContext(Dispatchers.IO) {
                installer.openSession(sessionId).use { session ->
                    apk.inputStream().use { input ->
                        session.openWrite("base.apk", 0, apk.length()).use { output ->
                            input.copyTo(output)
                            session.fsync(output)
                        }
                    }
                    val callback = PendingIntent.getBroadcast(context, sessionId,
                        Intent(context, InferenceInstallReceiver::class.java).setAction(ENGINE_INSTALL_ACTION),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                    session.commit(callback.intentSender)
                }
            }
        } catch (failure: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            pendingSession = null
            throw failure
        }
    }

    fun receiveStatus(intent: Intent) {
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (session != pendingSession) {
            refreshInstalled()
            return
        }
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            if (confirmation != null) {
                mutableState.value = EngineInstallState.Confirm(confirmation)
                return
            }
        }
        pendingSession = null
        pendingApk?.delete()
        pendingApk = null
        refreshInstalled()
        if (status == PackageInstaller.STATUS_SUCCESS && installedVersion.value != null) {
            mutableState.value = EngineInstallState.Idle
            waiting?.complete(true)
            waiting = null
        } else {
            fail(IOException(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Installation failed"))
        }
    }

    fun dismiss() {
        if (pendingSession != null) return
        operation?.cancel()
        pendingApk?.delete()
        pendingApk = null
        waiting?.complete(false)
        waiting = null
        mutableState.value = EngineInstallState.Idle
    }

    private fun fail(failure: Exception) {
        Timber.w(failure, "Inference engine installation failed")
        mutableState.value = EngineInstallState.Failed
    }

    @Suppress("DEPRECATION")
    private fun verify(apk: File) {
        val info = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_META_DATA)
            ?: throw IOException("Invalid inference APK")
        check(isCompatible(info)) { "Incompatible inference APK" }
        val ownSigners = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo?.apkContentsSigners?.toSet().orEmpty()
        check(ownSigners.isNotEmpty() && ownSigners == info.signingInfo?.apkContentsSigners?.toSet()) {
            "Inference APK signature differs from PiscesPlayer"
        }
        check(info.longVersionCode >= (installed()?.longVersionCode ?: 0L)) { "Inference engine downgrade" }
    }

    private fun isCompatible(info: PackageInfo): Boolean =
        info.packageName == packageName &&
            info.applicationInfo?.metaData?.getInt(ENGINE_PROTOCOL_KEY) == ENGINE_PROTOCOL

    private fun findRelease(requiredVersion: String?): EngineRelease {
        check(packageName == ENGINE_PACKAGE) { "Use a matching debug engine APK with debug builds" }
        val url = "https://api.github.com/repos/$ENGINE_RELEASE_REPOSITORY/releases?per_page=100"
        val request = Request.Builder().url(url).build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub HTTP ${response.code}")
            selectEngineRelease(JSONArray(requireNotNull(response.body).string()), Build.SUPPORTED_ABIS.toList(), requiredVersion)
                ?: throw IOException("No inference release for this device")
        }
    }
}

internal fun selectEngineRelease(releases: JSONArray, abis: List<String>, requiredVersion: String? = null): EngineRelease? {
    val versions = (0 until releases.length()).mapNotNull { index ->
        val release = releases.optJSONObject(index) ?: return@mapNotNull null
        if (release.optBoolean("draft")) return@mapNotNull null
        val tag = release.optString("tag_name")
        if (!tag.startsWith(ENGINE_RELEASE_PREFIX)) return@mapNotNull null
        val version = tag.removePrefix(ENGINE_RELEASE_PREFIX)
        if (!ENGINE_VERSION.matches(version) || requiredVersion != null && version != requiredVersion) return@mapNotNull null
        if (release.optBoolean("prerelease") && requiredVersion == null) return@mapNotNull null
        val assets = release.optJSONArray("assets") ?: return@mapNotNull null
        val ordered = (0 until assets.length()).mapNotNull(assets::optJSONObject)
        for (abi in abis) {
            val name = "piscesplayer-inference-$abi-$version.apk"
            val asset = ordered.firstOrNull { it.optString("name") == name } ?: continue
            val url = "https://github.com/$ENGINE_RELEASE_REPOSITORY/releases/download/$tag/$name"
            val bytes = asset.optLong("size")
            val digest = asset.optString("digest").removePrefix("sha256:")
            if (bytes in 1..64L * 1024 * 1024 && SHA256.matches(digest)) {
                return@mapNotNull EngineRelease(version, url, bytes, digest)
            }
        }
        null
    }
    return versions.maxWithOrNull { first, second -> compareEngineVersions(first.version, second.version) }
}

private const val ENGINE_RELEASE_REPOSITORY = "pisces312/sound-toolkit"
private val ENGINE_VERSION = Regex("[0-9]{1,4}\\.[0-9]{1,4}\\.[0-9]{1,4}-r[0-9]{1,4}")
private val SHA256 = Regex("[a-f0-9]{64}")
private fun compareEngineVersions(a: String, b: String): Int {
    fun parts(value: String) = if (ENGINE_VERSION.matches(value)) value.split(".", "-r").map(String::toInt)
        else listOf(0, 0, 0, 0)
    val left = parts(a)
    val right = parts(b)
    for (i in left.indices) if (left[i] != right[i]) return left[i].compareTo(right[i])
    return 0
}

internal const val ENGINE_INSTALL_ACTION = "com.pisces312.piscesplayer.action.ENGINE_INSTALL"

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface InferenceEntryPoint {
    fun inferenceClient(): InferenceClient
    fun inferenceInstaller(): InferenceInstaller
}

internal fun inferenceEntryPoint(context: Context): InferenceEntryPoint =
    EntryPointAccessors.fromApplication(context, InferenceEntryPoint::class.java)

class InferenceInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ENGINE_INSTALL_ACTION) inferenceEntryPoint(context).inferenceInstaller().receiveStatus(intent)
    }
}
