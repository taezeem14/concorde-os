package com.concorde.os.host.data

import com.concorde.os.host.domain.WayondroidEngineClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class GuestAppCategory(val label: String) {
    LAUNCHER("Launcher"),
    ICONS("Icon Pack"),
    STORE("App Store"),
}

enum class GuestAppSourceType {
    GITHUB_LATEST_RELEASE,
    FDROID_API,
}

data class CuratedGuestApp(
    val id: String,
    val name: String,
    val packageName: String,
    val category: GuestAppCategory,
    val summary: String,
    val license: String,
    val sourceType: GuestAppSourceType,
    val endpoint: String,
    val isLauncher: Boolean = false,
)

sealed interface GuestAppInstallState {
    data object Idle : GuestAppInstallState
    data class Working(val label: String, val stage: String, val progress: Float?) : GuestAppInstallState
    data class Done(val message: String) : GuestAppInstallState
    data class Error(val reason: String) : GuestAppInstallState
}

/**
 * Installs real, open-source third-party launchers, icon packs, app stores, or any user-supplied
 * local `.apk` directly into a running Wayondroid guest container via `pm install`, and applies
 * real OxygenOS-style guest Android settings (0.75× animations, OLED dark mode, gesture nav).
 */
class GuestAppInstaller(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    val catalog: List<CuratedGuestApp> = listOf(
        CuratedGuestApp(
            id = "lawnchair",
            name = "Lawnchair",
            packageName = "app.lawnchair",
            category = GuestAppCategory.LAUNCHER,
            summary = "Smooth, modern flagship launcher with icon packs, blur dock, and gesture navigation.",
            license = "Apache-2.0",
            sourceType = GuestAppSourceType.GITHUB_LATEST_RELEASE,
            endpoint = "https://api.github.com/repos/LawnchairLauncher/lawnchair/releases/latest",
            isLauncher = true,
        ),
        CuratedGuestApp(
            id = "kvaesitso",
            name = "Kvaesitso",
            packageName = "de.mm20.launcher2.release",
            category = GuestAppCategory.LAUNCHER,
            summary = "Ultra-fast search-first Android launcher with Material You cards and icon themes.",
            license = "GPL-3.0",
            sourceType = GuestAppSourceType.GITHUB_LATEST_RELEASE,
            endpoint = "https://api.github.com/repos/MM2-0/Kvaesitso/releases/latest",
            isLauncher = true,
        ),
        CuratedGuestApp(
            id = "lawnicons",
            name = "Lawnicons",
            packageName = "app.lawnchair.lawnicons",
            category = GuestAppCategory.ICONS,
            summary = "3,000+ clean adaptive monochrome & Oxygen-style themed icons for Lawnchair/Kvaesitso.",
            license = "Apache-2.0",
            sourceType = GuestAppSourceType.GITHUB_LATEST_RELEASE,
            endpoint = "https://api.github.com/repos/LawnchairLauncher/lawnicons/releases/latest",
        ),
        CuratedGuestApp(
            id = "droidify",
            name = "Droid-ify",
            packageName = "com.looker.droidify",
            category = GuestAppCategory.STORE,
            summary = "Fast Material You F-Droid client for open-source settings tools, browsers & utilities.",
            license = "GPL-3.0",
            sourceType = GuestAppSourceType.GITHUB_LATEST_RELEASE,
            endpoint = "https://api.github.com/repos/Droid-ify/client/releases/latest",
        ),
        CuratedGuestApp(
            id = "aurora-store",
            name = "Aurora Store",
            packageName = "com.aurora.store",
            category = GuestAppCategory.STORE,
            summary = "Anonymous Google Play Store client — install any Android app without heavy GApps.",
            license = "GPL-3.0",
            sourceType = GuestAppSourceType.FDROID_API,
            endpoint = "https://f-droid.org/api/v1/packages/com.aurora.store",
        ),
    )

    suspend fun installCuratedApp(
        app: CuratedGuestApp,
        vmId: String,
        vmDir: File,
        wayondroidClient: WayondroidEngineClient,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        onProgress("Resolving latest ${app.name} release…", 0.10f)
        val apkUrl = resolveDownloadUrl(app)
        val guestTmpDir = File(vmDir, "rootless/data/local/tmp").apply { mkdirs() }
        val stagedApk = File(guestTmpDir, "${app.id}-${System.currentTimeMillis()}.apk")
        try {
            downloadApk(apkUrl, stagedApk, app.name, onProgress)
            stagedApk.setReadable(true, false)
            onProgress("Installing ${app.name} inside guest Android…", 0.78f)
            val result = installStagedApk(vmId, stagedApk.name, wayondroidClient)
            if (app.isLauncher) {
                onProgress("Setting ${app.name} as default Home launcher…", 0.92f)
                setDefaultLauncherBestEffort(vmId, app.packageName, wayondroidClient)
            }
            onProgress("${app.name} installed", 1.0f)
            result
        } finally {
            stagedApk.delete()
        }
    }

    suspend fun installLocalApk(
        displayName: String,
        inputStreamProvider: () -> InputStream,
        vmId: String,
        vmDir: File,
        wayondroidClient: WayondroidEngineClient,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val guestTmpDir = File(vmDir, "rootless/data/local/tmp").apply { mkdirs() }
        val safeName = "sideload-${System.currentTimeMillis()}.apk"
        val stagedApk = File(guestTmpDir, safeName)
        try {
            onProgress("Copying $displayName into guest…", 0.30f)
            inputStreamProvider().use { input ->
                FileOutputStream(stagedApk).use { fos ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        fos.write(buf, 0, n)
                    }
                    fos.fd.sync()
                }
            }
            stagedApk.setReadable(true, false)
            onProgress("Running pm install -r $displayName…", 0.75f)
            val res = installStagedApk(vmId, safeName, wayondroidClient)
            onProgress("Installed $displayName", 1.0f)
            res
        } finally {
            stagedApk.delete()
        }
    }

    /**
     * Applies real OxygenOS-inspired UX tweaks directly to the running guest Android OS:
     * - Snappy 0.75× window / transition / animator scales
     * - Pure OLED Dark Theme (`cmd uimode night yes`)
     * - Edge-to-edge Gesture Navigation (`com.android.internal.systemui.navbar.gestural`)
     * - Clean Quick Settings tile layout & auto-rotate enabled
     */
    suspend fun applyOxygenOsFeelPreset(
        vmId: String,
        wayondroidClient: WayondroidEngineClient,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        onProgress("Applying OxygenOS feel settings inside guest…", 0.35f)
        val script = """
            settings put global window_animation_scale 0.75
            settings put global transition_animation_scale 0.75
            settings put global animator_duration_scale 0.75
            settings put system font_scale 1.0
            settings put system accelerometer_rotation 1
            cmd uimode night yes || true
            cmd overlay enable com.android.internal.systemui.navbar.gestural || true
            settings put secure sysui_qs_tiles "wifi,bt,dnd,flashlight,rotation,battery,dark,airplane" || true
            echo "OXYGEN_PRESET_OK"
        """.trimIndent()
        val reply = wayondroidClient.request("exec", vmId, "30000", "sh", "-c", script, timeoutMs = 35_000L)
        if (!reply.ok || !reply.payload.contains("OXYGEN_PRESET_OK")) {
            throw IllegalStateException(
                "Could not apply guest preset (make sure the Android container has finished booting): ${reply.payload.take(200)}",
            )
        }
        onProgress("OxygenOS feel applied (0.75× animations, OLED dark, gestures)", 1.0f)
        "Applied OxygenOS feel: 0.75× snappy animations, OLED dark mode & gesture nav"
    }

    private suspend fun installStagedApk(
        vmId: String,
        fileName: String,
        wayondroidClient: WayondroidEngineClient,
    ): String {
        val guestPath = "/data/local/tmp/$fileName"
        val reply = wayondroidClient.request(
            "exec",
            vmId,
            "90000",
            "pm",
            "install",
            "-r",
            "-g",
            guestPath,
            timeoutMs = 95_000L,
        )
        if (!reply.ok) {
            throw IllegalStateException("Guest pm install failed: ${reply.payload.take(240)}")
        }
        val out = reply.payload
        if (!out.contains("Success", ignoreCase = true) && !out.startsWith("exit=0\n")) {
            throw IllegalStateException("Guest pm install did not succeed: ${out.take(240)}")
        }
        return "Installed successfully inside guest Android"
    }

    private suspend fun setDefaultLauncherBestEffort(
        vmId: String,
        packagePrefix: String,
        wayondroidClient: WayondroidEngineClient,
    ) {
        val script = """
            comp=${'$'}(cmd package query-activities --brief --components -a android.intent.action.MAIN -c android.intent.category.HOME | grep "$packagePrefix" | head -n 1)
            if [ -n "${'$'}comp" ]; then
                cmd package set-home-activity "${'$'}comp" || true
                am start -a android.intent.action.MAIN -c android.intent.category.HOME || true
            fi
        """.trimIndent()
        runCatching {
            wayondroidClient.request("exec", vmId, "15000", "sh", "-c", script, timeoutMs = 18_000L)
        }
    }

    private fun resolveDownloadUrl(app: CuratedGuestApp): String {
        val req = Request.Builder()
            .url(app.endpoint)
            .header("User-Agent", "ConcordeOS/16.4")
            .header("Accept", "application/json")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Failed to query ${app.name} release (HTTP ${resp.code})")
            }
            val body = resp.body?.string().orEmpty()
            val root = json.parseToJsonElement(body).jsonObject
            return when (app.sourceType) {
                GuestAppSourceType.GITHUB_LATEST_RELEASE -> {
                    val assets = root["assets"]?.jsonArray.orEmpty()
                    val apkAssets = assets.mapNotNull { el ->
                        val obj = el.jsonObject
                        val name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                        val url = obj["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
                        if (name.lowercase(Locale.US).endsWith(".apk") && url.startsWith("https://")) name to url else null
                    }
                    // Prefer arm64/universal release APKs, avoiding debug/wear/tv variants.
                    val preferred = apkAssets.firstOrNull { (n, _) ->
                        val l = n.lowercase(Locale.US)
                        ("arm64" in l || "universal" in l) && "debug" !in l
                    } ?: apkAssets.firstOrNull { (n, _) ->
                        val l = n.lowercase(Locale.US)
                        "debug" !in l && "x86" !in l && "armeabi" !in l
                    } ?: apkAssets.firstOrNull()
                        ?: throw IllegalStateException("No APK asset published in latest ${app.name} GitHub release")
                    preferred.second
                }
                GuestAppSourceType.FDROID_API -> {
                    val versionCode = root["suggestedVersionCode"]?.jsonPrimitive?.content
                        ?: root["packages"]?.jsonArray?.firstOrNull()?.jsonObject?.get("versionCode")?.jsonPrimitive?.content
                        ?: throw IllegalStateException("Could not determine F-Droid version for ${app.name}")
                    "https://f-droid.org/repo/${app.packageName}_$versionCode.apk"
                }
            }
        }
    }

    private suspend fun downloadApk(
        url: String,
        dst: File,
        label: String,
        onProgress: (stage: String, progress: Float?) -> Unit,
    ) {
        require(url.startsWith("https://")) { "Refusing non-HTTPS APK URL" }
        val req = Request.Builder().url(url).header("User-Agent", "ConcordeOS/16.4").build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("APK download failed for $label (HTTP ${resp.code})")
            }
            val total = resp.body?.contentLength() ?: -1L
            val stream = resp.body?.byteStream() ?: throw IllegalStateException("Empty APK body")
            stream.use { input ->
                FileOutputStream(dst).use { fos ->
                    val buf = ByteArray(128 * 1024)
                    var done = 0L
                    var lastTick = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        fos.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastTick >= 200L) {
                            lastTick = now
                            val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.5f
                            onProgress("Downloading $label (${done / 1024} KB)…", 0.15f + frac * 0.58f)
                        }
                    }
                    fos.fd.sync()
                }
            }
        }
    }
}
